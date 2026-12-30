package ma.emsi.triq.web;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;

/** Allows a number of actions per person in a period. */
final class RateLimit {

    private final int max;
    private final long period;
    private final Map<Object, ArrayDeque<Long>> times = new HashMap<>();

    RateLimit(int max, Duration period) {
        this.max = max;
        this.period = period.toNanos();
    }

    synchronized boolean full(Object who) {
        long now = System.nanoTime();
        if (times.size() > 10_000) times.values().removeIf(t -> now - t.getLast() > period);
        ArrayDeque<Long> t = times.get(who);
        if (t == null) return false;
        while (!t.isEmpty() && now - t.getFirst() > period) t.removeFirst();
        if (t.isEmpty()) times.remove(who);
        return t.size() >= max;
    }

    /** Counts this action, unless the limit is reached. */
    synchronized boolean allow(Object who) {
        if (full(who)) return false;
        times.computeIfAbsent(who, k -> new ArrayDeque<>()).addLast(System.nanoTime());
        return true;
    }
}
