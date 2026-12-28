package ainpc.service;

import ainpc.model.NPCDecision;
import ainpc.model.NPCState;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;

import java.util.Locale;
import java.util.regex.Pattern;

import static ainpc.model.NPCDecision.Action.*;

public final class VillageTools {
    private static final Pattern ORDER = Pattern.compile(
            "(?:please )?(?:buy|purchase|\u8d2d\u4e70|\u4e70)\\s*([0-9]{1,6})\\s*(bread|potions?|\u9762\u5305|\u836f\u6c34)[.!\u3002]?");
    private final String role;
    private final NPCState state;
    private final String input;
    private NPCDecision result;

    public VillageTools(String role, NPCState state, String input) {
        this.role = role;
        this.state = state;
        this.input = input.strip().toLowerCase(Locale.ROOT);
    }

    public String intent() {
        if (input.matches(
                "inventory|stock|\u5e93\u5b58|\u67e5\u8be2\u5e93\u5b58|.*(?:in stock|for sale|your inventory|\u6709\u4ec0\u4e48\u8d27).*")) {
            return "inventory";
        }
        if (input.matches("(?:please )?(?:buy|purchase)\\b.*|(?:\u8d2d\u4e70|\u4e70).*"))
            return "trade";
        if (input
                .matches("investigate merchant|\u8c03\u67e5\u5546\u4eba|investigation status|\u8c03\u67e5\u8fdb\u5ea6"))
            return "investigate";
        return "";
    }

    public NPCDecision result() {
        return result == null ? reject("No tool was called. Please try again.") : result;
    }

    private NPCDecision reject(String reason) {
        return new NPCDecision(TALK, reason);
    }

    // Only the first callback can set the result.
    private String record(String name, NPCDecision decision) {
        if (result == null) {
            result = name.equals(intent()) ? decision : reject("Unexpected tool.");
            LoggerFactory.getLogger(VillageTools.class).info("Tool {} for {} returned {}", name, role, result.action());
        }
        return result.dialogue();
    }

    @Tool(description = "Read the merchant's stock, prices, player bag and gold.", returnDirect = true)
    public String inventory() {
        return record("inventory", role.equals("merchant")
                ? new NPCDecision(INVENTORY, state.shop().summary())
                : reject("Ask the merchant for inventory."));
    }

    @Tool(description = "Buy exactly the requested quantity. Item must be bread or potion.", returnDirect = true)
    public String trade(String item, int quantity) {
        // Check the model’s item and quantity against the actual order.
        var order = ORDER.matcher(input);
        if (!role.equals("merchant"))
            return record("trade", reject("Only the merchant can trade."));
        if (!order.matches())
            return record("trade", reject("Use buy 2 bread or buy 1 potion."));
        String expected = order.group(2).matches("bread|\u9762\u5305") ? "bread" : "potion";
        if (!expected.equals(item) || quantity != Integer.parseInt(order.group(1))) {
            return record("trade", reject("Order details did not match."));
        }
        try {
            // Preview the receipt here. The merchant actor commits the trade.
            var next = state.shop().buy(item, quantity);
            return record("trade", new NPCDecision(TRADE, "Bought " + quantity + " " + item + ". "
                    + next.summary(), item + ":" + quantity));
        } catch (IllegalArgumentException error) {
            return record("trade", reject(error.getMessage()));
        }
    }

    @Tool(description = "Ask the villager to report the merchant to the guard, or read investigation status.", returnDirect = true)
    public String investigate() {
        if (input.equals("investigation status") || input.equals("\u8c03\u67e5\u8fdb\u5ea6")
                || !state.investigation().equals("None")) {
            return record("investigate", new NPCDecision(INVESTIGATION_STATUS, state.investigation()));
        }
        return record("investigate", role.equals("villager")
                ? new NPCDecision(REPORT_INCIDENT, "I'll notify the guard.", "guard")
                : reject("Ask the villager to report the merchant."));
    }

    public NPCDecision local() {
        switch (intent()) {
            case "inventory" -> inventory();
            case "investigate" -> investigate();
            case "trade" -> {
                var order = ORDER.matcher(input);
                if (!order.matches())
                    return reject("Use buy 2 bread or buy 1 potion.");
                trade(order.group(2).matches("bread|\u9762\u5305") ? "bread" : "potion",
                        Integer.parseInt(order.group(1)));
            }
            default -> throw new IllegalStateException("Unknown tool");
        }
        return result();
    }
}
