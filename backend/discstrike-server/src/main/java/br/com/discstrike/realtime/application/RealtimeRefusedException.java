package br.com.discstrike.realtime.application;

public class RealtimeRefusedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final RealtimeRefusal refusal;

    public RealtimeRefusedException(RealtimeRefusal refusal) {
        super("Realtime request refused: " + refusal);
        this.refusal = refusal;
    }

    public RealtimeRefusal refusal() {
        return refusal;
    }
}
