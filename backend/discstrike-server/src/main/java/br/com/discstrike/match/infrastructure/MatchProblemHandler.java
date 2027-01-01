package br.com.discstrike.match.infrastructure;

import br.com.discstrike.match.application.EventHistoryExpiredException;
import br.com.discstrike.match.application.MatchNotFoundException;
import br.com.discstrike.match.application.MatchQueryService;
import br.com.discstrike.match.application.ShotNotFoundException;
import br.com.discstrike.match.application.StaleMatchStateException;
import br.com.discstrike.match.application.UnreadableMatchException;
import br.com.discstrike.match.domain.MatchRefusedException;
import br.com.discstrike.shared.ApiProblem;
import br.com.discstrike.shared.CurrentPlayerId;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class MatchProblemHandler {

    private static final Logger LOG = LoggerFactory.getLogger(MatchProblemHandler.class);

    private final MatchQueryService queries;

    MatchProblemHandler(MatchQueryService queries) {
        this.queries = queries;
    }

    /** Commands read the match before knowing who asks, so its existence is only revealed to its players here. */
    @ExceptionHandler
    ProblemDetail unreadable(UnreadableMatchException exception, @CurrentPlayerId UUID playerId) {
        if (!queries.isParticipant(exception.matchId(), playerId)) {
            return matchNotFound();
        }
        LOG.error("A player asked for a match that needs manual recovery", exception);
        return ApiProblem.of(HttpStatus.SERVICE_UNAVAILABLE, "MATCH_RECOVERING", "Partida em recuperação",
                "O servidor ainda não consegue abrir esta partida. Tente novamente mais tarde.");
    }

    @ExceptionHandler(ShotNotFoundException.class)
    ProblemDetail shotNotFound() {
        return ApiProblem.of(HttpStatus.NOT_FOUND, "SHOT_NOT_FOUND", "Lançamento não encontrado",
                "Este lançamento não existe nesta partida.");
    }

    @ExceptionHandler(EventHistoryExpiredException.class)
    ProblemDetail eventHistoryExpired() {
        return ApiProblem.of(HttpStatus.GONE, "EVENT_HISTORY_EXPIRED", "Histórico indisponível",
                "Parte dos eventos pedidos não está mais guardada. Busque o estado atual da partida.");
    }

    @ExceptionHandler(MatchNotFoundException.class)
    ProblemDetail matchNotFound() {
        return ApiProblem.of(HttpStatus.NOT_FOUND, "MATCH_NOT_FOUND", "Partida não encontrada",
                "Esta partida não existe ou você não participa dela.");
    }

    /** Another process changed the match during the request, so the current version is not known here. */
    @ExceptionHandler
    ProblemDetail stale(StaleMatchStateException exception) {
        return staleMatchState();
    }

    @ExceptionHandler
    ProblemDetail refused(MatchRefusedException exception) {
        ProblemDetail problem = switch (exception.refusal()) {
            case COMMAND_ID_CONFLICT -> ApiProblem.of(HttpStatus.CONFLICT, "COMMAND_ID_CONFLICT",
                    "Comando já usado", "Este comando já foi aceito com outros dados. Use um novo identificador.");
            case WRONG_TURN -> ApiProblem.of(HttpStatus.CONFLICT, "WRONG_TURN", "Não é a sua vez",
                    "Aguarde a jogada do adversário.");
            case MATCH_NOT_AIMING -> ApiProblem.of(HttpStatus.CONFLICT, "MATCH_NOT_AIMING",
                    "Lançamento indisponível", "A partida não está esperando um lançamento agora.");
            case MATCH_NOT_IN_INTERVAL -> ApiProblem.of(HttpStatus.CONFLICT, "MATCH_NOT_IN_INTERVAL",
                    "Fora do intervalo", "A partida não está no intervalo entre rodadas.");
            case STALE_MATCH_STATE -> staleMatchState();
            case DEADLINE_EXPIRED -> ApiProblem.of(HttpStatus.CONFLICT, "DEADLINE_EXPIRED", "Tempo esgotado",
                    "O prazo para esta ação terminou.");
            case INVALID_PARAMETER -> ApiProblem.of(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER",
                    "Lançamento inválido", "Confira ângulo, força e giro e use até 3 casas decimais.");
            case INVALID_POSITION -> ApiProblem.of(HttpStatus.BAD_REQUEST, "INVALID_POSITION", "Posição inválida",
                    "O disco precisa ficar inteiro na sua faixa de lançamento.");
            case DISC_OVERLAP -> ApiProblem.of(HttpStatus.CONFLICT, "DISC_OVERLAP", "Posição ocupada",
                    "Afaste o disco dos que já estão na mesa.");
        };
        problem.setProperty("currentStateVersion", exception.currentStateVersion());
        return problem;
    }

    private static ProblemDetail staleMatchState() {
        return ApiProblem.of(HttpStatus.CONFLICT, "STALE_MATCH_STATE", "Estado da partida desatualizado",
                "Atualize a partida e tente novamente.");
    }
}
