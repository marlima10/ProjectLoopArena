package br.com.discstrike.match.application;

import br.com.discstrike.engine.model.Team;

/** Draws the team that starts the first round. */
@FunctionalInterface
public interface StarterDraw {

    Team draw();
}
