package br.com.discstrike.player.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.com.discstrike.player.domain.DisplayName;
import br.com.discstrike.player.domain.ExternalIdentity;
import br.com.discstrike.player.domain.Player;
import br.com.discstrike.shared.ServerIntegrationTest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

@ServerIntegrationTest
class PlayerServiceIT {

    private final ExternalIdentity identity = new ExternalIdentity("issuer", UUID.randomUUID().toString());

    @Autowired
    private PlayerService players;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void createsThePlayerOnceAndKeepsTheChosenName() {
        Player created = players.signIn(identity, "jogador1");
        players.rename(created.id(), new DisplayName("Ana"));

        Player returning = players.signIn(identity, "jogador1");

        assertThat(created.displayName().value()).isEqualTo("jogador1");
        assertThat(returning.id()).isEqualTo(created.id());
        assertThat(returning.displayName().value()).isEqualTo("Ana");
        assertThat(jdbc.queryForObject("select updated_at > created_at from player where id = ?", Boolean.class,
                created.id())).isTrue();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "ana@example.com")
    void doesNotPublishAnUnsuitableUsername(String username) {
        assertThat(players.signIn(identity, username).displayName().value()).isEqualTo("Jogador");
    }

    @Test
    void theSameSubjectAtAnotherIssuerIsAnotherPlayer() {
        Player other = players.signIn(new ExternalIdentity("other", identity.subject()), "Ana");

        assertThat(players.signIn(identity, "Ana").id()).isNotEqualTo(other.id());
    }

    @Test
    void simultaneousFirstLoginsShareOnePlayer() throws Exception {
        int logins = 8;
        CountDownLatch ready = new CountDownLatch(logins);
        Set<UUID> ids = new HashSet<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(logins)) {
            List<Future<UUID>> results = new ArrayList<>();
            for (int i = 0; i < logins; i++) {
                results.add(executor.submit(() -> {
                    ready.countDown();
                    ready.await();
                    return players.signIn(identity, "Ana").id();
                }));
            }
            for (Future<UUID> result : results) {
                ids.add(result.get());
            }
        }

        assertThat(ids).hasSize(1);
    }

    @Test
    void reportsAnUnknownPlayer() {
        UUID unknown = UUID.randomUUID();
        DisplayName name = new DisplayName("Ana");

        assertThatThrownBy(() -> players.get(unknown)).isInstanceOf(PlayerNotFoundException.class);
        assertThatThrownBy(() -> players.rename(unknown, name)).isInstanceOf(PlayerNotFoundException.class);
    }
}
