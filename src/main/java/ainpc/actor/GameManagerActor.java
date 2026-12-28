package ainpc.actor;

import java.util.Map;
import java.util.UUID;
import java.util.stream.StreamSupport;

import akka.actor.typed.ActorRef;
import akka.actor.typed.Behavior;
import akka.actor.typed.DispatcherSelector;
import akka.actor.typed.javadsl.Behaviors;
import akka.cluster.MemberStatus;
import akka.cluster.typed.Cluster;
import ainpc.message.GameCommand;
import ainpc.message.NPCCommand;
import ainpc.model.NPCDecision;
import ainpc.model.NPCProfile;
import ainpc.service.LLMService;

public final class GameManagerActor {
    private GameManagerActor() {
    }

    public static Behavior<GameCommand> create(LLMService llm, ainpc.service.LongTermMemory memory) {
        return Behaviors.setup(context -> {
            var log = new ActorLog();
            // One worker per NPC keeps slow model calls from blocking other characters.
            var dispatcher = DispatcherSelector.blocking();
            var guardWorker = context.spawn(LLMWorkerActor.create(llm, memory), "guard-llm", dispatcher);
            var merchantWorker = context.spawn(LLMWorkerActor.create(llm, memory), "merchant-llm", dispatcher);
            var guard = new NPCProfile("Mira", "guard", "Look beneath the old bridge for a silver key.");
            var villagerWorker = context.spawn(LLMWorkerActor.create(llm, memory), "villager-llm", dispatcher);
            var villager = new NPCProfile("Elara", "villager", "I saw a lantern near the mill after midnight.");
            var merchant = new NPCProfile("Rowan", "merchant", "The silver key opens the mill's side door.");
            // Spawn Rowan first because Mira needs his address and Elara needs hers.
            var merchantRef = context.spawn(NPCActor.create(merchant, merchantWorker, null, log), "merchant");
            var guardRef = context.spawn(NPCActor.create(guard, guardWorker, merchantRef, log), "guard");
            var villagerRef = context.spawn(NPCActor.create(villager, villagerWorker, guardRef, log), "villager");
            Map<String, ActorRef<NPCCommand>> npcs = Map.of(
                    "guard", guardRef, "merchant", merchantRef, "villager", villagerRef);
            // Both nodes should report the same ID for this singleton.
            String instance = UUID.randomUUID().toString();
            var cluster = Cluster.get(context.getSystem());
            log.record("Cluster", "GameManager", "Singleton started");
            npcs.keySet().stream().sorted().forEach(role -> log.record("GameManager", role, "Spawn"));
            return Behaviors.receive(GameCommand.class)
                    .onMessage(GameCommand.ReadLog.class, request -> {
                        int members = (int) StreamSupport.stream(cluster.state().getMembers().spliterator(), false)
                                .filter(member -> member.status().equals(MemberStatus.up())).count();
                        request.replyTo().tell(log.view(instance, members));
                        return Behaviors.same();
                    })
                    .onMessage(GameCommand.Status.class, request -> {
                        long upMembers = StreamSupport.stream(
                                cluster.state().getMembers().spliterator(), false)
                                .filter(member -> member.status().equals(MemberStatus.up()))
                                .count();
                        request.replyTo().tell("GameManager " + instance + " at "
                                + cluster.selfMember().address() + " | Up members: " + upMembers);
                        return Behaviors.same();
                    })
                    .onMessage(GameCommand.Snapshot.class, request -> {
                        var npc = npcs.get(request.npcId());
                        if (npc != null)
                            npc.tell(new NPCCommand.Snapshot(request.replyTo()));
                        return Behaviors.same();
                    })
                    .onMessage(GameCommand.Interact.class, request -> {
                        var npc = npcs.get(request.npcId());
                        if (npc == null) {
                            request.replyTo().tell(new NPCDecision(NPCDecision.Action.TALK,
                                    "Unknown NPC. Choose guard, merchant, or villager."));
                        } else {
                            log.record("GameManager", request.npcId(), "Interact");
                            npc.tell(new NPCCommand.Interact(request.event(), request.replyTo()));
                        }
                        return Behaviors.same();
                    })
                    .build();
        });
    }
}
