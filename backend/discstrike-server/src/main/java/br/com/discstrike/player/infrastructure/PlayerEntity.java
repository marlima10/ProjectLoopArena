package br.com.discstrike.player.infrastructure;

import br.com.discstrike.player.domain.DisplayName;
import br.com.discstrike.player.domain.Player;
import br.com.discstrike.player.domain.PlayerStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Read model of the table; writes go through the queries of {@link PlayerJpaRepository}. */
@Entity
@Table(name = "player")
class PlayerEntity {

    @Id
    private UUID id;
    @Column(name = "oidc_issuer", nullable = false)
    private String oidcIssuer;
    @Column(name = "oidc_subject", nullable = false)
    private String oidcSubject;
    @Column(name = "display_name", nullable = false, length = DisplayName.MAX_LENGTH)
    private String displayName;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PlayerStatus status;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PlayerEntity() {
        // Required by JPA.
    }

    Player toDomain() {
        return new Player(id, new DisplayName(displayName), status);
    }
}
