package br.com.discstrike.lobby.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.InstanceOfAssertFactories.type;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class RoomTest {

    private static final UUID OWNER = new UUID(0, 1);
    private static final UUID GUEST = new UUID(0, 2);
    private static final UUID STRANGER = new UUID(0, 3);
    private static final Instant NOW = Instant.parse("2026-12-31T12:00:00Z");
    private static final Instant EXPIRATION = NOW.plusSeconds(60);
    private static final Optional<String> NO_CODE = Optional.empty();
    private static final Optional<String> CODE = Optional.of("hash");

    private final Room open = Room.open(new UUID(0, 10), new RoomName("Sala"), RoomVisibility.PUBLIC, OWNER, NOW);
    private final Room locked = Room.open(new UUID(0, 11), new RoomName("Sala"), RoomVisibility.PRIVATE, OWNER, NOW)
            .withInvite(OWNER, new Invite("hash", EXPIRATION));

    @Test
    void theCreatorOwnsTheRoomAndIsNotReady() {
        assertThat(open.ownerId()).isEqualTo(OWNER);
        assertThat(open.members()).containsExactly(new RoomMember(OWNER, 1, false, NOW));
    }

    @Test
    void aPublicRoomHasTwoDifferentPlayers() {
        Room full = open.join(GUEST, NO_CODE, NOW);

        assertThat(full.members()).extracting(RoomMember::playerId).containsExactly(OWNER, GUEST);
        assertThat(full.join(GUEST, NO_CODE, NOW)).isSameAs(full);
        assertRefused(() -> full.join(STRANGER, NO_CODE, NOW), RoomRefusal.FULL);
    }

    @Test
    void aPrivateRoomNeedsAValidInvite() {
        assertThat(locked.join(GUEST, CODE, EXPIRATION.minusNanos(1)).hasMember(GUEST)).isTrue();
        assertRefused(() -> locked.join(GUEST, NO_CODE, NOW), RoomRefusal.NOT_FOUND);
        assertRefused(() -> locked.join(GUEST, Optional.of("other"), NOW), RoomRefusal.NOT_FOUND);
        assertRefused(() -> locked.join(GUEST, CODE, EXPIRATION), RoomRefusal.NOT_FOUND);
    }

    @Test
    void onlyAValidInviteRevealsThatAPrivateRoomIsFull() {
        Room full = locked.join(GUEST, CODE, NOW);

        assertRefused(() -> full.join(STRANGER, CODE, NOW), RoomRefusal.FULL);
        assertRefused(() -> full.join(STRANGER, NO_CODE, NOW), RoomRefusal.NOT_FOUND);
        assertRefused(() -> full.requireVisibleTo(STRANGER), RoomRefusal.NOT_FOUND);
    }

    @Test
    void renewingTheInviteCancelsThePreviousOne() {
        Room renewed = locked.withInvite(OWNER, new Invite("new", EXPIRATION));

        assertRefused(() -> renewed.join(GUEST, CODE, NOW), RoomRefusal.NOT_FOUND);
        assertThat(renewed.join(GUEST, Optional.of("new"), NOW).hasMember(GUEST)).isTrue();
    }

    @Test
    void onlyTheOwnerOfAPrivateRoomInvites() {
        Invite invite = new Invite("new", EXPIRATION);

        assertRefused(() -> locked.join(GUEST, CODE, NOW).withInvite(GUEST, invite), RoomRefusal.NOT_THE_OWNER);
        assertRefused(() -> locked.withInvite(STRANGER, invite), RoomRefusal.NOT_FOUND);
        assertRefused(() -> open.withInvite(OWNER, invite), RoomRefusal.NOT_PRIVATE);
    }

    @Test
    void eachPlayerChangesOnlyTheirOwnReadiness() {
        Room full = open.join(GUEST, NO_CODE, NOW);

        assertThat(full.withReady(GUEST, true).members()).extracting(RoomMember::ready).containsExactly(false, true);
        assertThat(full.withReady(GUEST, true).withReady(GUEST, false)).isEqualTo(full);
        assertRefused(() -> full.withReady(STRANGER, true), RoomRefusal.NOT_A_MEMBER);
        assertRefused(() -> locked.withReady(STRANGER, true), RoomRefusal.NOT_FOUND);
    }

    @Test
    void whenTheOwnerLeavesTheOtherPlayerTakesOver() {
        Room left = locked.join(GUEST, CODE, NOW).withReady(GUEST, true).leave(OWNER);

        assertThat(left.ownerId()).isEqualTo(GUEST);
        assertThat(left.members()).containsExactly(new RoomMember(GUEST, 2, false, NOW));
        assertRefused(() -> left.join(OWNER, CODE, NOW), RoomRefusal.NOT_FOUND);
    }

    @Test
    void theFreedSeatIsReused() {
        Room rejoined = open.join(GUEST, NO_CODE, NOW).leave(OWNER).join(STRANGER, NO_CODE, NOW);

        assertThat(rejoined.members()).extracting(RoomMember::playerId, RoomMember::seat)
                .containsExactly(tuple(STRANGER, 1),
                        tuple(GUEST, 2));
    }

    @Test
    void whenTheGuestLeavesTheInviteStillWorks() {
        Room left = locked.join(GUEST, CODE, NOW).withReady(OWNER, true).leave(GUEST);

        assertThat(left).isEqualTo(locked);
        assertThat(left.join(STRANGER, CODE, NOW).hasMember(STRANGER)).isTrue();
    }

    @Test
    void anEmptyRoomClosesForGood() {
        Room closed = locked.leave(OWNER);

        assertThat(closed.status()).isEqualTo(RoomStatus.CLOSED);
        assertThat(closed.invite()).isEmpty();
        assertRefused(() -> closed.join(OWNER, CODE, NOW), RoomRefusal.NOT_FOUND);
        assertRefused(() -> closed.requireVisibleTo(OWNER), RoomRefusal.NOT_FOUND);
    }

    @Test
    void theOwnerStartsTheMatchWhenBothAreReady() {
        Room ready = open.join(GUEST, NO_CODE, NOW).withReady(OWNER, true).withReady(GUEST, true);

        assertThat(ready.startMatch(OWNER)).isEqualTo(with(ready, RoomStatus.IN_MATCH));
        assertRefused(() -> ready.startMatch(GUEST), RoomRefusal.NOT_THE_OWNER);
        assertRefused(() -> ready.startMatch(STRANGER), RoomRefusal.NOT_A_MEMBER);
        assertRefused(() -> ready.startMatch(OWNER).startMatch(OWNER), RoomRefusal.IN_MATCH);
    }

    @Test
    void theMatchWaitsForTwoReadyPlayers() {
        Room full = open.join(GUEST, NO_CODE, NOW);

        assertRefused(() -> open.withReady(OWNER, true).startMatch(OWNER), RoomRefusal.PLAYERS_NOT_READY);
        assertRefused(() -> full.withReady(OWNER, true).startMatch(OWNER), RoomRefusal.PLAYERS_NOT_READY);
        assertRefused(() -> full.withReady(GUEST, true).startMatch(OWNER), RoomRefusal.PLAYERS_NOT_READY);
    }

    @Test
    void nothingChangesDuringAMatch() {
        Room playing = with(locked.join(GUEST, CODE, NOW), RoomStatus.IN_MATCH);

        assertThat(playing.join(GUEST, NO_CODE, NOW)).isSameAs(playing);
        assertRefused(() -> playing.leave(GUEST), RoomRefusal.IN_MATCH);
        assertRefused(() -> playing.withReady(GUEST, true), RoomRefusal.IN_MATCH);
        assertRefused(() -> playing.withInvite(OWNER, new Invite("new", EXPIRATION)), RoomRefusal.IN_MATCH);
    }

    @Test
    void neverHoldsMoreThanTwoMembers() {
        List<RoomMember> three = List.of(new RoomMember(OWNER, 1, false, NOW), new RoomMember(GUEST, 2, false, NOW),
                new RoomMember(STRANGER, 3, false, NOW));

        assertThatThrownBy(() -> new Room(open.id(), open.name(), open.visibility(), open.status(), OWNER, three,
                Optional.empty(), NOW, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Sala do Marcelo", "1 x 1", "Só amigos! (até 22h)"})
    void acceptsRoomNames(String name) {
        assertThat(new RoomName(" " + name + " ").value()).isEqualTo(name);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "  ", "a\nb", "a\u202Eb", "<b>sala</b>",
        "1234567890123456789012345678901234567890123456789012345678901"})
    void refusesRoomNames(String name) {
        assertRefused(() -> new RoomName(name), RoomRefusal.INVALID_NAME);
    }

    private static Room with(Room room, RoomStatus status) {
        return new Room(room.id(), room.name(), room.visibility(), status, room.ownerId(), room.members(),
                room.invite(), room.createdAt(), room.version());
    }

    @Test
    void theEndOfAMatchReopensTheRoomWithTheSamePlayersOwnerAndInvite() {
        Room ready = locked.join(GUEST, CODE, NOW).withReady(OWNER, true).withReady(GUEST, true);

        Room reopened = ready.startMatch(OWNER).finishMatch();

        assertThat(reopened.status()).isEqualTo(RoomStatus.OPEN);
        assertThat(reopened.members()).containsExactly(
                new RoomMember(OWNER, 1, false, NOW), new RoomMember(GUEST, 2, false, NOW));
        assertThat(reopened.ownerId()).isEqualTo(OWNER);
        assertThat(reopened.invite()).contains(new Invite("hash", EXPIRATION));
        assertRefused(() -> reopened.startMatch(OWNER), RoomRefusal.PLAYERS_NOT_READY);
        assertThat(reopened.leave(GUEST).members()).hasSize(1);
        assertThatThrownBy(reopened::finishMatch).isInstanceOf(IllegalStateException.class);
    }

    private static void assertRefused(ThrowingCallable action, RoomRefusal refusal) {
        assertThatThrownBy(action).asInstanceOf(type(RoomRefusedException.class))
                .extracting(RoomRefusedException::refusal).isEqualTo(refusal);
    }
}
