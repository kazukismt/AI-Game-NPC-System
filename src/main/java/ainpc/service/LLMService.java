package ainpc.service;

import ainpc.model.*;
import java.util.Locale;
import java.util.concurrent.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class LLMService {
    private static final Logger LOGGER = LoggerFactory.getLogger(LLMService.class);
    private final int timeoutSeconds;
    private final LongTermMemory memory;
    private final ChatClient chatClient;
    private final PromptService prompts;
    private final ActionValidator validator;

    public LLMService(ObjectProvider<ChatModel> models, PromptService prompts,
            ActionValidator validator, LongTermMemory memory, @Value("${npc.llm.timeout-seconds}") int timeoutSeconds) {
        if (timeoutSeconds < 1 || timeoutSeconds > 50) {
            throw new IllegalArgumentException("NPC_LLM_TIMEOUT_SECONDS must be between 1 and 50");
        }
        this.timeoutSeconds = timeoutSeconds;
        ChatModel model = models.getIfAvailable();
        this.chatClient = model == null ? null : ChatClient.create(model);
        this.prompts = prompts;
        this.validator = validator;
        this.memory = memory;
    }

    public NPCDecision decide(NPCProfile profile, NPCState state, GameEvent event) {
        // Use the saved name even when the introduction has left the prompt.
        String question = event.playerInput().strip().toLowerCase(Locale.ROOT);
        if (question.matches("(?:do you (?:still )?(?:remember|know) my name|what(?: is| was|['’]s) my name|"
                + "can you (?:recall|tell me) my name|(?:\u4f60)?(?:\u8fd8)?(?:\u8bb0\u5f97|\u77e5\u9053)\u6211\u7684\u540d\u5b57\u5417?|(?:\u4f60\u8fd8\u8bb0\u5f97)?\u6211\u53eb\u4ec0\u4e48(?:\u540d\u5b57)?\u5417?)[?\uff1f.!\u3002\uff01]*")) {
            boolean chinese = question.matches(".*[\\p{IsHan}].*");
            String name = state.playerName();
            if (name.isBlank()) {
                return new NPCDecision(NPCDecision.Action.TALK,
                        chinese ? "\u8bf7\u544a\u8bc9\u6211\u4f60\u7684\u540d\u5b57\u3002" : "What should I call you?");
            }
            return new NPCDecision(NPCDecision.Action.TALK,
                    chinese ? "\u6211\u8bb0\u5f97\uff0c\u4f60\u53eb" + name + "\u3002"
                            : "Of course. Your name is " + name + ".");
        }
        // Each tool instance holds the result of a single request.
        var tools = new VillageTools(profile.role(), state, event.playerInput());
        if (!tools.intent().isEmpty()) {
            if (chatClient == null)
                return tools.local();
            var toolCall = new FutureTask<>(() -> {
                chatClient.prompt()
                        .system("Call the " + tools.intent() + " tool exactly once. Use the exact order. "
                                + "Translate \u9762\u5305 to bread and \u836f\u6c34 to potion. Do not invent quantities.")
                        .user(event.playerInput()).tools(tools).call().content();
                // Trust the callback result, not the generated receipt.
                return tools.result();
            });
            Thread.startVirtualThread(toolCall);
            try {
                return toolCall.get(timeoutSeconds, TimeUnit.SECONDS);
            } catch (InterruptedException | ExecutionException | TimeoutException failure) {
                // Never retry a failed purchase locally.
                toolCall.cancel(true);
                if (failure instanceof InterruptedException)
                    Thread.currentThread().interrupt();
                LOGGER.warn("Tool call failed: {}", failure.getClass().getSimpleName());
                return new NPCDecision(NPCDecision.Action.TALK, "Tool unavailable. No action taken.");
            }
        }
        var allowed = validator.allowedAction(profile, state, event);
        if (chatClient != null) {
            // Retrieval has its own timeout.
            var memories = memory.recall(profile.role(), event.playerInput());
            var call = new FutureTask<>(() -> chatClient.prompt()
                    .system(prompts.systemPrompt(profile, state, allowed))
                    .user(prompts.playerInput(event, memories))
                    .call().entity(NPCDecision.class));
            Thread.startVirtualThread(call);
            try {
                NPCDecision decision = call.get(timeoutSeconds, TimeUnit.SECONDS);
                if (validator.isValid(decision, allowed)) {
                    LOGGER.info("Validated model action {} for {}", decision.action(), profile.name());
                    return decision;
                }
                LOGGER.warn("Invalid model decision for {}", profile.name());
                return new NPCDecision(NPCDecision.Action.TALK, "I cannot do that. Please try again.");
            } catch (TimeoutException exception) {
                call.cancel(true);
                LOGGER.warn("Model timeout for {} after {}s, using scripted reply", profile.name(), timeoutSeconds);
            } catch (InterruptedException exception) {
                call.cancel(true);
                Thread.currentThread().interrupt();
            } catch (ExecutionException exception) {
                LOGGER.warn("Model request failed for {} ({})", profile.name(),
                        exception.getCause().getClass().getSimpleName());
            }
        }
        // Offline play and model failures share the same scripted replies.
        return switch (allowed) {
            case HELP -> new NPCDecision(allowed, "Thank you for helping me, traveler.");
            case INSULT -> new NPCDecision(allowed, "That was uncalled for.");
            case REPORT_INCIDENT -> new NPCDecision(allowed, "I'll tell Mira about the merchant.", "guard");
            case SHARE_CLUE -> new NPCDecision(allowed, profile.knowledge());
            case TRADE, INVENTORY, INVESTIGATION_STATUS -> throw new IllegalStateException("Expected tool call");
            case TALK -> new NPCDecision(allowed, scriptedDialogue(profile, state, event));
        };
    }

    private String scriptedDialogue(NPCProfile profile, NPCState state, GameEvent event) {
        String input = event.playerInput().toLowerCase(Locale.ROOT);
        if (state.clueShared() && (input.contains("clue") || input.contains("\u7ebf\u7d22"))) {
            return "I have already shared my clue.";
        }
        if (input.startsWith("remember:") || input.startsWith("\u8bb0\u4f4f\uff1a")) {
            return "Thank you for telling me.";
        }
        if (input.contains("remember") || input.contains("\u8bb0\u5f97")) {
            return state.history().isEmpty() ? "We have just met."
                    : "You last said: " + state.history().getLast().player();
        }
        if (!state.investigation().equals("None") && input.contains("merchant")) {
            return state.investigation();
        }
        return "I am " + profile.name() + ", the village " + profile.role() + ". What brings you here?";
    }
}
