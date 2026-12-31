package br.com.discstrike.match.domain;

import java.util.Objects;

/** Shot and the match now simulating it, to be stored together. */
public record AcceptedLaunch(Shot shot, MatchTransition transition) {

    public AcceptedLaunch {
        Objects.requireNonNull(shot, "shot");
        Objects.requireNonNull(transition, "transition");
    }
}
