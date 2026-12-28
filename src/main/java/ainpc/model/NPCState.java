package ainpc.model;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

public record NPCState(boolean clueShared, int trust, String mood, List<Turn> history, String investigation,
        Shop shop, String playerName) {
    private static final Pattern INTRODUCTION = Pattern.compile(
            "(?iu)^(?:(?:hi|hello|hey|\u4f60\u597d|remember|\u8bb0\u4f4f)[^.!?\u3002\uff01\uff1f:\uff1a,\uff0c]{0,20}[,\uff0c:\uff1a]\\s*)?"
                    + "(?:my name is\\s+|my name['’]s\\s+|call me\\s+|\u6211\u53eb\\s*|\u6211\u7684\u540d\u5b57\u662f\\s*|\u8bf7\u53eb\u6211\\s*)"
                    + "([\\p{L}\\p{M}][\\p{L}\\p{M}'’-]{0,30}(?: +[\\p{L}\\p{M}'’-]{1,30}){0,3}?)"
                    + "(?=$|[,.!\uff0c\u3002\uff01]| +and +| +from +)");

    private static String introducedName(String text, String previous) {
        var match = INTRODUCTION.matcher(text.strip());
        if (!match.find())
            return previous;
        String name = match.group(1);
        if (name.matches("(?iu)not(?: .*|hing)|what|unknown|\u4ec0\u4e48.*|\u5565.*"))
            return previous;
        return name;
    }

    public NPCState {
        // Older snapshots may lack the player name. The last introduction wins.
        if (playerName == null) {
            playerName = "";
            for (Turn turn : history)
                playerName = introducedName(turn.player(), playerName);
        }
        if (shop == null)
            shop = Shop.initial();
    }

    public NPCState withShop(Shop next) {
        return new NPCState(clueShared, trust, mood, history, investigation, next, playerName);
    }

    public record Turn(String player, String npc) {
    }

    public static NPCState initial() {
        return new NPCState(false, 50, "Neutral", List.of(), "None", Shop.initial(), "");
    }

    public NPCState after(GameEvent event, NPCDecision decision) {
        var turns = new ArrayList<>(history);
        turns.add(new Turn(event.playerInput(), decision.dialogue()));
        int delta = switch (decision.action()) {
            case HELP -> 10;
            case INSULT -> -10;
            default -> 0;
        };
        String nextMood = switch (decision.action()) {
            case HELP -> "Grateful";
            case INSULT -> "Upset";
            default -> mood;
        };
        return new NPCState(clueShared || decision.action() == NPCDecision.Action.SHARE_CLUE,
                Math.clamp(trust + delta, 0, 100), nextMood, List.copyOf(turns), investigation, shop,
                introducedName(event.playerInput(), playerName));
    }

    public NPCState investigationUpdate(String progress, String newMood) {
        return new NPCState(clueShared, trust, newMood, history, progress, shop, playerName);
    }

    /** Limit prompt context without trimming the saved history. */
    public List<Turn> recentTurns() {
        return history.subList(Math.max(0, history.size() - 5), history.size());
    }

    public String summary() {
        return "Trust=" + trust + " Mood=" + mood + " Turns=" + recentTurns().size()
                + " Investigation=" + investigation;
    }
}
