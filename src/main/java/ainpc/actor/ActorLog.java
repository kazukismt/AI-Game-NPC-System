package ainpc.actor;

import java.util.ArrayDeque;
import java.util.List;

/** Sequence numbers break ties when timestamps match. */
public final class ActorLog {
    public record Entry(long sequence, long time, String from, String to, String message) {
    }

    public record View(String instance, int members, List<Entry> entries) {
    }

    private final ArrayDeque<Entry> entries = new ArrayDeque<>();
    private long sequence;

    /** Multiple actors share this deque. */
    public synchronized void record(String from, String to, String message) {
        if (entries.size() >= 120)
            entries.removeFirst();
        entries.addLast(new Entry(++sequence, System.currentTimeMillis(), from, to, message));
    }

    /** Copy under the lock so the UI can serialize the result later. */
    public synchronized View view(String instance, int members) {
        return new View(instance, members, List.copyOf(entries));
    }
}
