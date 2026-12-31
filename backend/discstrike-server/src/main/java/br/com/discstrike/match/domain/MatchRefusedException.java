package br.com.discstrike.match.domain;

public class MatchRefusedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final MatchRefusal refusal;
    private final long currentStateVersion;

    public MatchRefusedException(MatchRefusal refusal, long currentStateVersion) {
        super("Match in version " + currentStateVersion + " refused the command: " + refusal);
        this.refusal = refusal;
        this.currentStateVersion = currentStateVersion;
    }

    public MatchRefusal refusal() {
        return refusal;
    }

    public long currentStateVersion() {
        return currentStateVersion;
    }
}
