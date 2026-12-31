package br.com.discstrike.auth.infrastructure;

import br.com.discstrike.player.application.PlayerService;
import br.com.discstrike.player.domain.Player;
import br.com.discstrike.shared.CurrentPlayerId;
import java.util.List;
import java.util.UUID;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
class AuthController {

    private final PlayerService players;

    AuthController(PlayerService players) {
        this.players = players;
    }

    record CurrentUser(UUID playerId, String displayName, List<String> roles) {}

    record CsrfResponse(String headerName, String token) {}

    @GetMapping("/me")
    CurrentUser me(@CurrentPlayerId UUID playerId) {
        Player player = players.get(playerId);
        return new CurrentUser(player.id(), player.displayName().value(), List.of("PLAYER"));
    }

    @GetMapping("/csrf")
    CsrfResponse csrf(CsrfToken token) {
        return new CsrfResponse(token.getHeaderName(), token.getToken());
    }
}
