package ainpc.message;

import akka.actor.typed.ActorRef;
import ainpc.model.GameEvent;
import ainpc.model.NPCState;
import ainpc.model.NPCDecision;

/** Commands sent through the cluster singleton proxy. */
public interface GameCommand {
    record ReadLog(ActorRef<ainpc.actor.ActorLog.View> replyTo) implements GameCommand {
    }

    record Status(ActorRef<String> replyTo) implements GameCommand {
    }

    record Snapshot(String npcId, ActorRef<NPCState> replyTo) implements GameCommand {
    }

    record Interact(String npcId, GameEvent event, ActorRef<NPCDecision> replyTo)
            implements GameCommand {
    }
}
