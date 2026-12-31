package br.com.discstrike.match.domain;

import br.com.discstrike.engine.model.Side;
import br.com.discstrike.engine.model.Team;
import java.time.Instant;
import java.util.UUID;

/** Durable events of docs/WEBSOCKET.md. */
public sealed interface MatchEvent {

    record MatchStarted(Match initial) implements MatchEvent {}

    record RoundStarted(int number, Side redSide, Team starterTeam) implements MatchEvent {}

    record TurnStarted(Team team, UUID playerId, Instant deadlineAt, int shotLimitPerTeam) implements MatchEvent {}

    record ShotStarted(UUID shotId, Team team, int attempt) implements MatchEvent {}
}
