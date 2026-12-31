package br.com.discstrike.player.domain;

public class InvalidDisplayNameException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public InvalidDisplayNameException() {
        super("Invalid display name");
    }
}
