package ainpc.service;

import java.util.Locale;

import ainpc.model.GameEvent;
import ainpc.model.NPCDecision;
import ainpc.model.NPCProfile;
import ainpc.model.NPCState;
import org.springframework.stereotype.Service;

import static ainpc.model.NPCDecision.Action;

@Service
public class ActionValidator {
    /** The first matching rule wins. */
    public Action allowedAction(NPCProfile profile, NPCState state, GameEvent event) {
        String input = event.playerInput().strip().toLowerCase(Locale.ROOT);
        if (input.equals("help") || input.equals("\u5e2e\u52a9") || input.startsWith("i helped you")) {
            return Action.HELP;
        }
        if (input.equals("insult") || input.equals("\u5192\u72af") || input.contains("you are a fool")) {
            return Action.INSULT;
        }
        boolean report = input.equals("report merchant")
                || (input.contains("merchant") && input.contains("stolen"))
                || (input.contains("\u5546\u4eba")
                        && (input.contains("\u8d43\u7269") || input.contains("\u4e3e\u62a5")));
        if (report && profile.role().equals("villager") && state.investigation().equals("None")) {
            return Action.REPORT_INCIDENT;
        }
        if (!state.clueShared() && (input.contains("clue") || input.contains("\u7ebf\u7d22"))) {
            return Action.SHARE_CLUE;
        }
        return Action.TALK;
    }

    /** The model may always fall back to plain dialogue with no target. */
    public boolean isValid(NPCDecision decision, Action allowed) {
        if (decision == null || decision.action() == null || decision.dialogue() == null
                || decision.dialogue().isBlank() || decision.dialogue().length() > 300) {
            return false;
        }
        if (decision.action() == Action.TALK) {
            return "none".equals(decision.target());
        }
        if (decision.action() != allowed)
            return false;
        String requiredTarget = allowed == Action.REPORT_INCIDENT ? "guard" : "none";
        return requiredTarget.equals(decision.target());
    }
}
