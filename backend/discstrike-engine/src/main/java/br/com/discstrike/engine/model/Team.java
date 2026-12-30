package br.com.discstrike.engine.model;

public enum Team {
    RED,
    BLUE;

    public Team opponent() {
        return this == RED ? BLUE : RED;
    }

    /** Side of this team in a round where red plays on {@code redSide}. */
    public Side side(Side redSide) {
        return this == RED ? redSide : redSide.opposite();
    }
}
