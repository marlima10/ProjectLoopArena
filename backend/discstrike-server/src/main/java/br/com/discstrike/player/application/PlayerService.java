package br.com.discstrike.player.application;

import br.com.discstrike.player.domain.DisplayName;
import br.com.discstrike.player.domain.ExternalIdentity;
import br.com.discstrike.player.domain.Player;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PlayerService {

    private static final DisplayName DEFAULT_NAME = new DisplayName("Jogador");

    private final PlayerRepository players;

    public PlayerService(PlayerRepository players) {
        this.players = players;
    }

    /**
     * Finds the player of an authenticated identity, creating it on the first login.
     *
     * @param suggestedName used only on creation, and only if it is a valid public name; may be null
     */
    @Transactional
    public Player signIn(ExternalIdentity identity, String suggestedName) {
        DisplayName name = DisplayName.isValid(suggestedName) ? new DisplayName(suggestedName) : DEFAULT_NAME;
        players.addIfAbsent(UUID.randomUUID(), identity, name);
        return players.findByIdentity(identity).orElseThrow(PlayerNotFoundException::new);
    }

    @Transactional(readOnly = true)
    public Player get(UUID id) {
        return players.findById(id).orElseThrow(PlayerNotFoundException::new);
    }

    @Transactional
    public Player rename(UUID id, DisplayName displayName) {
        players.rename(id, displayName);
        return get(id);
    }
}
