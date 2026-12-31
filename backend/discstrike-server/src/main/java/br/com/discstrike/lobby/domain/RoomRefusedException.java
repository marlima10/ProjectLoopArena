package br.com.discstrike.lobby.domain;

public class RoomRefusedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final RoomRefusal refusal;

    public RoomRefusedException(RoomRefusal refusal) {
        super("Room refused the action: " + refusal);
        this.refusal = refusal;
    }

    public RoomRefusal refusal() {
        return refusal;
    }
}
