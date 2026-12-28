package ainpc.model;

/** For reports, target is the guard. For trades, it holds item:quantity. */
public record NPCDecision(Action action, String dialogue, String target) {
    public NPCDecision(Action action, String dialogue) {
        this(action, dialogue, "none");
    }

    public enum Action {
        TALK, SHARE_CLUE, REPORT_INCIDENT, HELP, INSULT, INVENTORY, TRADE, INVESTIGATION_STATUS
    }
}
