package ainpc.actor;

import akka.actor.typed.ActorRef;
import akka.actor.typed.Behavior;
import akka.actor.typed.javadsl.ActorContext;
import akka.actor.typed.javadsl.Behaviors;
import akka.persistence.typed.PersistenceId;
import akka.persistence.typed.javadsl.*;
import ainpc.message.NPCCommand;
import ainpc.model.GameEvent;
import ainpc.model.NPCDecision;
import ainpc.model.NPCProfile;
import ainpc.model.NPCState;

public final class NPCActor extends EventSourcedBehavior<NPCCommand, NPCActor.Change, NPCState> {
    /** Keep live actor references out of the journal. */
    public interface Change {
    }

    public record TradeCompleted(ainpc.model.Shop shop) implements Change {
    }

    public record TurnCompleted(GameEvent event, NPCDecision decision) implements Change {
    }

    public record InvestigationChanged(String progress, String mood) implements Change {
    }

    private final ActorContext<NPCCommand> context;
    private final ActorLog log;
    private final NPCProfile profile;
    private final ActorRef<LLMWorkerActor.Command> worker;
    private final ActorRef<NPCCommand> partner;
    // Only one turn per NPC can be waiting for a reply.
    private NPCCommand.Interact pending;
    private NPCDecision report;
    private int queued;

    private NPCActor(ActorContext<NPCCommand> context, NPCProfile profile,
            ActorRef<LLMWorkerActor.Command> worker, ActorRef<NPCCommand> partner, ActorLog log) {
        // The role must stay stable across restarts.
        super(PersistenceId.ofUniqueId("ravenwood-" + profile.role()));
        this.context = context;
        this.profile = profile;
        this.worker = worker;
        this.partner = partner;
        this.log = log;
    }

    public static Behavior<NPCCommand> create(NPCProfile profile, ActorRef<LLMWorkerActor.Command> worker,
            ActorRef<NPCCommand> partner, ActorLog log) {
        return Behaviors.setup(context -> new NPCActor(context, profile, worker, partner, log));
    }

    @Override
    public NPCState emptyState() {
        return NPCState.initial();
    }

    @Override
    public RetentionCriteria retentionCriteria() {
        // A trade counts as two events toward the snapshot interval.
        return RetentionCriteria.snapshotEvery(50, 2).withDeleteEventsOnSnapshot();
    }

    @Override
    public EventHandler<NPCState, Change> eventHandler() {
        // Recovery runs these handlers too. Keep side effects in command handlers.
        return newEventHandlerBuilder().forAnyState()
                .onEvent(TradeCompleted.class, (state, trade) -> state.withShop(trade.shop()))
                .onEvent(TurnCompleted.class, (state, turn) -> state.after(turn.event(), turn.decision()))
                .onEvent(InvestigationChanged.class,
                        (state, change) -> state.investigationUpdate(change.progress(), change.mood()))
                .build();
    }

    @Override
    public CommandHandler<NPCCommand, Change, NPCState> commandHandler() {
        return newCommandHandlerBuilder().forAnyState()
                .onCommand(NPCCommand.Snapshot.class, (state, request) -> Effect().reply(request.replyTo(), state))
                .onCommand(NPCCommand.Interact.class, this::interact)
                .onCommand(NPCCommand.Resolved.class, this::resolved)
                .onCommand(NPCCommand.ReportIncident.class, this::investigate)
                .onCommand(NPCCommand.Investigate.class, this::provideEvidence)
                .onCommand(NPCCommand.Evidence.class, this::closeCase)
                .onCommand(NPCCommand.InvestigationResult.class, this::notifyPlayer)
                .build();
    }

    /** Stash player input only, so the worker can still deliver its reply. */
    private Effect<Change, NPCState> interact(NPCState state, NPCCommand.Interact request) {
        if (pending != null) {
            if (queued >= 32) {
                return Effect().reply(request.replyTo(),
                        new NPCDecision(NPCDecision.Action.TALK, "I'm busy. Please try again."));
            }
            queued++;
            return Effect().stash();
        }
        if (request.event().playerInput().equalsIgnoreCase("state")) {
            return Effect().reply(request.replyTo(), new NPCDecision(NPCDecision.Action.TALK,
                    profile.name() + " " + state.summary() + " " + state.recentTurns()));
        }
        pending = request;
        log.record(profile.role(), "LLMWorker", "Decide");
        worker.tell(new LLMWorkerActor.Decide(profile, state, request.event(), context.getSelf()));
        return Effect().none();
    }

    private Effect<Change, NPCState> resolved(NPCState state, NPCCommand.Resolved result) {
        if (pending == null)
            return Effect().unhandled();
        log.record("LLMWorker", profile.role(), "Resolved · " + result.decision().action());
        if (result.decision().action() == NPCDecision.Action.TRADE) {
            if (!profile.role().equals("merchant"))
                return Effect().unhandled();
            // The trade tool encodes the order as item:quantity.
            String[] order = result.decision().target().split(":");
            var next = state.shop().buy(order[0], Integer.parseInt(order[1]));
            return finish(result.decision(), Effect().persist(java.util.List.of(
                    new TradeCompleted(next), new TurnCompleted(pending.event(), result.decision()))));
        }
        if (result.decision().action() == NPCDecision.Action.REPORT_INCIDENT) {
            // Keep the turn open until the guard reports back.
            report = result.decision();
            context.getLog().info("Villager -> Guard: ReportIncident");
            log.record("villager", "guard", "ReportIncident");
            partner.tell(new NPCCommand.ReportIncident(context.getSelf()));
            return Effect().none();
        }
        return finish(result.decision(), Effect().persist(new TurnCompleted(pending.event(), result.decision())));
    }

    /** Each NPC commits its own part of the investigation. */
    private Effect<Change, NPCState> investigate(NPCCommand.ReportIncident message) {
        if (!profile.role().equals("guard"))
            return Effect().unhandled();
        return Effect().persist(new InvestigationChanged("Investigating merchant", "Alert")).thenRun(() -> {
            context.getLog().info("Guard -> Merchant: Investigate");
            log.record("guard", "merchant", "Investigate");
            partner.tell(new NPCCommand.Investigate(context.getSelf(), message.villager()));
        });
    }

    private Effect<Change, NPCState> provideEvidence(NPCCommand.Investigate message) {
        if (!profile.role().equals("merchant"))
            return Effect().unhandled();
        String evidence = "The merchant supplied a receipt for the goods.";
        return Effect().persist(new InvestigationChanged(evidence, "Nervous")).thenRun(() -> {
            context.getLog().info("Merchant -> Guard: Evidence");
            log.record("merchant", "guard", "Evidence");
            message.guard().tell(new NPCCommand.Evidence(evidence, message.villager()));
        });
    }

    private Effect<Change, NPCState> closeCase(NPCCommand.Evidence message) {
        if (!profile.role().equals("guard"))
            return Effect().unhandled();
        String result = "Case closed. " + message.finding();
        return Effect().persist(new InvestigationChanged(result, "Calm")).thenRun(() -> {
            context.getLog().info("Guard -> Villager: InvestigationResult");
            log.record("guard", "villager", "InvestigationResult");
            message.villager().tell(new NPCCommand.InvestigationResult(result));
        });
    }

    private Effect<Change, NPCState> notifyPlayer(NPCCommand.InvestigationResult message) {
        if (report == null)
            return Effect().unhandled();
        var reply = new NPCDecision(report.action(), report.dialogue() + " " + message.finding(), report.target());
        return finish(reply, Effect().persist(java.util.List.of(
                new InvestigationChanged(message.finding(), "Relieved"), new TurnCompleted(pending.event(), reply))));
    }

    /**
     * Use the committed sequence number as the memory key. The worker sends the reply.
     */
    private Effect<Change, NPCState> finish(NPCDecision decision, EffectBuilder<Change, NPCState> write) {
        return write.thenRun(() -> {
            String input = pending.event().playerInput();
            log.record(profile.role(), "LLMWorker", "Archive");
            worker.tell(new LLMWorkerActor.Archive(profile.role(), input, decision,
                    lastSequenceNumber(context), pending.replyTo()));
            pending = null;
            report = null;
            queued = 0;
        }).thenUnstashAll();
    }
}
