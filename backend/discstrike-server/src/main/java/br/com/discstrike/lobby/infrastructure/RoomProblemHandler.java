package br.com.discstrike.lobby.infrastructure;

import br.com.discstrike.lobby.application.PlayerInAnotherRoomException;
import br.com.discstrike.lobby.domain.RoomRefusedException;
import br.com.discstrike.shared.ApiProblem;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Also answers for other modules that act on a room, such as the start of a match. */
@RestControllerAdvice
class RoomProblemHandler {

    @ExceptionHandler
    ProblemDetail refused(RoomRefusedException exception) {
        ProblemDetail problem = switch (exception.refusal()) {
            case NOT_FOUND -> ApiProblem.of(HttpStatus.NOT_FOUND, "ROOM_NOT_FOUND", "Sala não encontrada",
                    "Esta sala não existe ou o convite não é válido.");
            case NOT_A_MEMBER -> ApiProblem.of(HttpStatus.FORBIDDEN, "NOT_A_ROOM_MEMBER", "Acesso negado",
                    "Entre na sala para fazer isso.");
            case NOT_THE_OWNER -> ApiProblem.of(HttpStatus.FORBIDDEN, "NOT_ROOM_OWNER", "Acesso negado",
                    "Só quem comanda a sala pode fazer isso.");
            case FULL -> ApiProblem.of(HttpStatus.CONFLICT, "ROOM_FULL", "Sala cheia",
                    "Esta sala já tem dois jogadores.");
            case IN_MATCH -> ApiProblem.of(HttpStatus.CONFLICT, "ROOM_IN_MATCH", "Partida em andamento",
                    "Não é possível fazer isso durante a partida.");
            case NOT_PRIVATE -> ApiProblem.of(HttpStatus.CONFLICT, "ROOM_NOT_PRIVATE", "Sala pública",
                    "Salas públicas não usam convite.");
            case PLAYERS_NOT_READY -> ApiProblem.of(HttpStatus.CONFLICT, "PLAYERS_NOT_READY", "Jogadores não prontos",
                    "A partida começa quando os dois jogadores estiverem prontos.");
            case PLAYER_IN_ANOTHER_ROOM -> ApiProblem.of(HttpStatus.CONFLICT, "ALREADY_IN_ROOM",
                    "Você já está em uma sala", "Saia da sala atual antes de entrar em outra.");
            case INVALID_NAME -> ApiProblem.of(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Nome inválido",
                    "Use de 1 a 60 caracteres: letras, números, espaços e pontuação.");
        };
        if (exception instanceof PlayerInAnotherRoomException current) {
            problem.setProperty("roomId", current.roomId());
        }
        return problem;
    }
}
