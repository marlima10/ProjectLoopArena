package br.com.discstrike.lobby.application;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.discstrike.lobby.domain.Room;
import br.com.discstrike.lobby.domain.RoomMember;
import br.com.discstrike.lobby.domain.RoomName;
import br.com.discstrike.lobby.domain.RoomRefusal;
import br.com.discstrike.lobby.domain.RoomRefusedException;
import br.com.discstrike.lobby.domain.RoomStatus;
import br.com.discstrike.lobby.domain.RoomVisibility;
import br.com.discstrike.player.application.PlayerService;
import br.com.discstrike.player.domain.ExternalIdentity;
import br.com.discstrike.shared.ServerIntegrationTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Real simultaneous transactions; repeated because a race may not show up every time. */
@ServerIntegrationTest
class RoomConcurrencyIT {

    private static final String JOINED = "JOINED";

    @Autowired
    private RoomService rooms;
    @Autowired
    private PlayerService players;
    @Autowired
    private JdbcTemplate jdbc;

    @RepeatedTest(10)
    void onlyOnePlayerTakesTheLastSeat() throws Exception {
        UUID owner = newPlayer();
        UUID room = openRoom(owner);
        List<UUID> rivals = IntStream.range(0, 6).mapToObj(_ -> newPlayer()).toList();

        List<String> results = inParallel(rivals.stream().map(rival -> join(room, rival)).toList());

        assertThat(results).containsOnlyOnce(JOINED).filteredOn(result -> !JOINED.equals(result))
                .containsOnly(RoomRefusal.FULL.name());
        assertThat(rooms.get(room, owner).members()).hasSize(Room.CAPACITY);
    }

    @RepeatedTest(10)
    void aPlayerJoinsOnlyOneRoom() throws Exception {
        UUID player = newPlayer();
        List<UUID> open = IntStream.range(0, 6).mapToObj(_ -> openRoom(newPlayer())).toList();

        List<String> results = inParallel(open.stream().map(room -> join(room, player)).toList());

        assertThat(results).containsOnlyOnce(JOINED).filteredOn(result -> !JOINED.equals(result))
                .containsOnly(RoomRefusal.PLAYER_IN_ANOTHER_ROOM.name());
        assertThat(jdbc.queryForObject("select count(*) from room_member where player_id = ?", Integer.class, player))
                .isEqualTo(1);
    }

    @RepeatedTest(10)
    void simultaneousReadinessIsNotLost() throws Exception {
        UUID owner = newPlayer();
        UUID guest = newPlayer();
        UUID room = openRoom(owner);
        rooms.join(room, guest, Optional.empty());

        inParallel(List.of(() -> rooms.setReady(room, owner, true), () -> rooms.setReady(room, guest, true)));

        assertThat(rooms.get(room, owner).members()).allMatch(RoomMember::ready);
    }

    @RepeatedTest(10)
    void bothPlayersLeavingCloseTheRoom() throws Exception {
        UUID owner = newPlayer();
        UUID guest = newPlayer();
        UUID room = openRoom(owner);
        rooms.join(room, guest, Optional.empty());

        inParallel(List.of(() -> rooms.leave(room, owner), () -> rooms.leave(room, guest)));

        assertThat(jdbc.queryForObject("select status from room where id = ?", String.class, room))
                .isEqualTo(RoomStatus.CLOSED.name());
    }

    private Runnable join(UUID room, UUID player) {
        return () -> rooms.join(room, player, Optional.empty());
    }

    private UUID openRoom(UUID owner) {
        return rooms.create(owner, new RoomName("Sala"), RoomVisibility.PUBLIC).room().id();
    }

    private UUID newPlayer() {
        return players.signIn(new ExternalIdentity("issuer", UUID.randomUUID().toString()), "Ana").id();
    }

    /** Runs all actions at the same instant; each result is JOINED or the refusal. */
    private static List<String> inParallel(List<Runnable> actions) throws Exception {
        CountDownLatch ready = new CountDownLatch(actions.size());
        try (ExecutorService executor = Executors.newFixedThreadPool(actions.size())) {
            List<Future<String>> pending = new ArrayList<>();
            for (Runnable action : actions) {
                pending.add(executor.submit(() -> {
                    ready.countDown();
                    ready.await();
                    try {
                        action.run();
                        return JOINED;
                    } catch (RoomRefusedException exception) {
                        return exception.refusal().name();
                    }
                }));
            }
            List<String> results = new ArrayList<>();
            for (Future<String> result : pending) {
                results.add(result.get());
            }
            return results;
        }
    }
}
