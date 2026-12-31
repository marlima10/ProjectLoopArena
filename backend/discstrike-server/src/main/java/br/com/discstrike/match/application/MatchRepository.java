package br.com.discstrike.match.application;

import br.com.discstrike.match.domain.MatchTransition;

public interface MatchRepository {

    /** Stores the new match with its players, first round, initial checkpoint and events. */
    void create(MatchTransition started);
}
