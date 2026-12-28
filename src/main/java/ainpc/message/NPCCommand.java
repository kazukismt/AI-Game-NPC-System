package ainpc.message;

import akka.actor.typed.ActorRef;
import ainpc.model.GameEvent;
import ainpc.model.NPCState;
import ainpc.model.NPCDecision;

public interface NPCCommand {
    record Snapshot(ActorRef<NPCState> replyTo) implements NPCCommand {
    }

    record Interact(GameEvent event, ActorRef<NPCDecision> replyTo) implements NPCCommand {
    }

    record Resolved(NPCDecision decision) implements NPCCommand {
    }

    record ReportIncident(ActorRef<NPCCommand> villager) implements NPCCommand {
    }

    /** Pass the villager address along so the guard can send the finding back. */
    record Investigate(ActorRef<NPCCommand> guard, ActorRef<NPCCommand> villager) implements NPCCommand {
    }

    record Evidence(String finding, ActorRef<NPCCommand> villager) implements NPCCommand {
    }

    record InvestigationResult(String finding) implements NPCCommand {
    }
}
