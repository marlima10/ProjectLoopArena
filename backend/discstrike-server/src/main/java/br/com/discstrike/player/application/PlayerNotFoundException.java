package br.com.discstrike.player.application;

public class PlayerNotFoundException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public PlayerNotFoundException() {
        super("Player not found");
    }
}
