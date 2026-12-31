package br.com.discstrike.player.infrastructure;

import br.com.discstrike.player.application.PlayerNotFoundException;
import br.com.discstrike.player.application.PlayerService;
import br.com.discstrike.player.domain.DisplayName;
import br.com.discstrike.player.domain.InvalidDisplayNameException;
import br.com.discstrike.player.domain.Player;
import br.com.discstrike.shared.ApiProblem;
import br.com.discstrike.shared.CurrentPlayerId;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/players")
class PlayerController {

    private final PlayerService players;

    PlayerController(PlayerService players) {
        this.players = players;
    }

    /** Public data only: the identity at the provider never leaves the server. */
    record PlayerProfile(UUID id, String displayName) {

        static PlayerProfile of(Player player) {
            return new PlayerProfile(player.id(), player.displayName().value());
        }
    }

    record UpdateProfileRequest(String displayName) {}

    @GetMapping("/me")
    PlayerProfile me(@CurrentPlayerId UUID playerId) {
        return PlayerProfile.of(players.get(playerId));
    }

    @PatchMapping("/me")
    PlayerProfile updateMe(@CurrentPlayerId UUID playerId, @RequestBody UpdateProfileRequest request) {
        return PlayerProfile.of(players.rename(playerId, new DisplayName(request.displayName())));
    }

    @GetMapping("/{playerId}")
    PlayerProfile profile(@PathVariable UUID playerId) {
        return PlayerProfile.of(players.get(playerId));
    }

    @ExceptionHandler(PlayerNotFoundException.class)
    ProblemDetail notFound() {
        return ApiProblem.of(HttpStatus.NOT_FOUND, "PLAYER_NOT_FOUND", "Jogador não encontrado",
                "Este jogador não existe.");
    }

    @ExceptionHandler(InvalidDisplayNameException.class)
    ProblemDetail invalidName() {
        return ApiProblem.of(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Nome inválido",
                "Use de 1 a 32 caracteres: letras, números, espaços, ponto, hífen, apóstrofo ou sublinhado. "
                        + "Comece com uma letra ou um número.");
    }
}
