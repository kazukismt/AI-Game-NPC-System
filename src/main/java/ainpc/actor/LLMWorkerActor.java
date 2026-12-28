package ainpc.actor;

import akka.actor.typed.ActorRef;
import akka.actor.typed.Behavior;
import akka.actor.typed.javadsl.Behaviors;
import ainpc.message.NPCCommand;
import ainpc.model.GameEvent;
import ainpc.model.NPCDecision;
import ainpc.model.NPCProfile;
import ainpc.model.NPCState;
import ainpc.service.LLMService;

public final class LLMWorkerActor {
    private LLMWorkerActor() {
    }

    public interface Command {
    }

    public record Archive(String role, String input, NPCDecision decision, long sequence,
            ActorRef<NPCDecision> replyTo) implements Command {
    }

    public record Decide(NPCProfile profile, NPCState state, GameEvent event,
            ActorRef<NPCCommand> npc) implements Command {
    }

    public static Behavior<Command> create(LLMService llm, ainpc.service.LongTermMemory memory) {
        return Behaviors.receive(Command.class)
                .onMessage(Archive.class, archive -> {
                    // Index before replying so the next turn can find this one.
                    memory.save(archive.role(), archive.input(), archive.decision(), archive.sequence());
                    archive.replyTo().tell(archive.decision());
                    return Behaviors.same();
                })
                .onMessage(Decide.class, request -> {
                    NPCDecision decision = llm.decide(request.profile(), request.state(), request.event());
                    request.npc().tell(new NPCCommand.Resolved(decision));
                    return Behaviors.same();
                }).build();
    }
}
