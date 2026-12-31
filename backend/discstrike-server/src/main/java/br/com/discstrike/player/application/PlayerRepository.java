package br.com.discstrike.player.application;

import br.com.discstrike.player.domain.DisplayName;
import br.com.discstrike.player.domain.ExternalIdentity;
import br.com.discstrike.player.domain.Player;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface PlayerRepository {

    /** Does nothing when the identity already has a player, even if two logins happen at the same time. */
    void addIfAbsent(UUID id, ExternalIdentity identity, DisplayName displayName);

    Optional<Player> findByIdentity(ExternalIdentity identity);

    Optional<Player> findById(UUID id);

    /** Unknown identifiers are left out. */
    List<Player> findAllById(Set<UUID> ids);

    void rename(UUID id, DisplayName displayName);
}
