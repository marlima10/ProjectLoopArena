package br.com.discstrike.engine.model;

/** End of the table a team launches from. */
public enum Side {
    LEFT,
    RIGHT;

    public Side opposite() {
        return this == LEFT ? RIGHT : LEFT;
    }
}
