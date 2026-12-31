package br.com.discstrike.lobby.infrastructure;

import br.com.discstrike.lobby.application.InviteCode;
import br.com.discstrike.lobby.application.InvitedRoom;
import br.com.discstrike.lobby.application.PlayerInAnotherRoomException;
import br.com.discstrike.lobby.application.RoomPage;
import br.com.discstrike.lobby.application.RoomService;
import br.com.discstrike.lobby.domain.Invite;
import br.com.discstrike.lobby.domain.Room;
import br.com.discstrike.lobby.domain.RoomMember;
import br.com.discstrike.lobby.domain.RoomMode;
import br.com.discstrike.lobby.domain.RoomName;
import br.com.discstrike.lobby.domain.RoomRefusedException;
import br.com.discstrike.lobby.domain.RoomStatus;
import br.com.discstrike.lobby.domain.RoomVisibility;
import br.com.discstrike.player.application.PlayerService;
import br.com.discstrike.shared.ApiProblem;
import br.com.discstrike.shared.CurrentPlayerId;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/rooms")
class RoomController {

    private final RoomService rooms;
    private final PlayerService players;

    RoomController(RoomService rooms, PlayerService players) {
        this.rooms = rooms;
        this.players = players;
    }

    record CreateRoomRequest(String name, @NotNull RoomVisibility visibility, @NotNull RoomMode mode) {}

    record JoinRoomRequest(String inviteCode) {}

    record ReadyRequest(@NotNull Boolean ready) {}

    record RoomSummary(UUID id, String name, RoomMode mode, String ownerName, Instant createdAt) {}

    record RoomList(List<RoomSummary> items, int page, int size, long totalItems) {}

    record Member(UUID playerId, String displayName, int seat, boolean ready) {}

    /** The invite code appears only in the answer that creates it; its expiration, only to the owner. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record RoomDetail(
            UUID id, String name, RoomVisibility visibility, RoomMode mode, RoomStatus status, UUID ownerPlayerId,
            long version, List<Member> members, String inviteCode, Instant inviteExpiresAt) {}

    @GetMapping
    RoomList list(
            @RequestParam(defaultValue = "0") @Min(0) @Max(1000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size) {
        RoomPage found = rooms.findAvailable(page, size);
        Map<UUID, String> names = players.displayNames(
                found.items().stream().map(RoomPage.Item::ownerId).collect(Collectors.toSet()));
        List<RoomSummary> items = found.items().stream()
                .map(room -> new RoomSummary(room.id(), room.name(), RoomMode.SINGLE, names.get(room.ownerId()),
                        room.createdAt()))
                .toList();
        return new RoomList(items, page, size, found.totalItems());
    }

    @PostMapping
    ResponseEntity<RoomDetail> create(@CurrentPlayerId UUID playerId, @Valid @RequestBody CreateRoomRequest request) {
        InvitedRoom created = rooms.create(playerId, new RoomName(request.name()), request.visibility());
        return ResponseEntity.created(URI.create("/api/v1/rooms/" + created.room().id()))
                .body(detail(created, playerId));
    }

    @GetMapping("/{roomId}")
    RoomDetail get(@CurrentPlayerId UUID playerId, @PathVariable UUID roomId) {
        return detail(rooms.get(roomId, playerId), playerId);
    }

    @PostMapping("/{roomId}/join")
    RoomDetail join(
            @CurrentPlayerId UUID playerId, @PathVariable UUID roomId,
            @RequestBody(required = false) JoinRoomRequest request) {
        Optional<InviteCode> code = Optional.ofNullable(request).map(JoinRoomRequest::inviteCode).map(InviteCode::new);
        return detail(rooms.join(roomId, playerId, code), playerId);
    }

    @PutMapping("/{roomId}/ready")
    RoomDetail setReady(
            @CurrentPlayerId UUID playerId, @PathVariable UUID roomId, @Valid @RequestBody ReadyRequest request) {
        return detail(rooms.setReady(roomId, playerId, request.ready()), playerId);
    }

    @PostMapping("/{roomId}/invite")
    RoomDetail renewInvite(@CurrentPlayerId UUID playerId, @PathVariable UUID roomId) {
        return detail(rooms.renewInvite(roomId, playerId), playerId);
    }

    @DeleteMapping("/{roomId}/members/me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void leave(@CurrentPlayerId UUID playerId, @PathVariable UUID roomId) {
        rooms.leave(roomId, playerId);
    }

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

    private RoomDetail detail(InvitedRoom invited, UUID viewer) {
        return detail(invited.room(), viewer, invited.inviteCode().map(InviteCode::value).orElse(null));
    }

    private RoomDetail detail(Room room, UUID viewer) {
        return detail(room, viewer, null);
    }

    private RoomDetail detail(Room room, UUID viewer, String inviteCode) {
        Map<UUID, String> names = players.displayNames(
                room.members().stream().map(RoomMember::playerId).collect(Collectors.toSet()));
        List<Member> members = room.members().stream()
                .map(member -> new Member(member.playerId(), names.get(member.playerId()), member.seat(),
                        member.ready()))
                .toList();
        Instant inviteExpiresAt = room.ownerId().equals(viewer)
                ? room.invite().map(Invite::expiresAt).orElse(null) : null;
        return new RoomDetail(room.id(), room.name().value(), room.visibility(), RoomMode.SINGLE, room.status(),
                room.ownerId(), room.version(), members, inviteCode, inviteExpiresAt);
    }
}
