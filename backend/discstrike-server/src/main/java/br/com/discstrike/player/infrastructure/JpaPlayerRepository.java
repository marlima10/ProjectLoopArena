package br.com.discstrike.player.infrastructure;

import br.com.discstrike.player.application.PlayerRepository;
import br.com.discstrike.player.domain.DisplayName;
import br.com.discstrike.player.domain.ExternalIdentity;
import br.com.discstrike.player.domain.Player;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
class JpaPlayerRepository implements PlayerRepository {

    private final PlayerJpaRepository players;

    JpaPlayerRepository(PlayerJpaRepository players) {
        this.players = players;
    }

    @Override
    public void addIfAbsent(UUID id, ExternalIdentity identity, DisplayName displayName) {
        players.insertIfAbsent(id, identity.issuer(), identity.subject(), displayName.value());
    }

    @Override
    public Optional<Player> findByIdentity(ExternalIdentity identity) {
        return players.findByOidcIssuerAndOidcSubject(identity.issuer(), identity.subject())
                .map(PlayerEntity::toDomain);
    }

    @Override
    public Optional<Player> findById(UUID id) {
        return players.findById(id).map(PlayerEntity::toDomain);
    }

    @Override
    public List<Player> findAllById(Set<UUID> ids) {
        return players.findByIdIn(ids).stream().map(PlayerEntity::toDomain).toList();
    }

    @Override
    public void rename(UUID id, DisplayName displayName) {
        players.updateDisplayName(id, displayName.value());
    }
}
