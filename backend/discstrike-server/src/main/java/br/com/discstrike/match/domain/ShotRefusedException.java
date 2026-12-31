package br.com.discstrike.match.domain;

public class ShotRefusedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final ShotRefusal refusal;
    private final long currentStateVersion;

    public ShotRefusedException(ShotRefusal refusal, long currentStateVersion) {
        super("Match in version " + currentStateVersion + " refused the launch: " + refusal);
        this.refusal = refusal;
        this.currentStateVersion = currentStateVersion;
    }

    public ShotRefusal refusal() {
        return refusal;
    }

    public long currentStateVersion() {
        return currentStateVersion;
    }
}
