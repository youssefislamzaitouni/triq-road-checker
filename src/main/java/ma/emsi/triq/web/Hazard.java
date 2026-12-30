package ma.emsi.triq.web;

import java.time.Duration;
import java.time.Instant;

/**
 * Something on the road that a driver wants to know about before leaving.
 *
 * @param level    1 = light, 2 = medium, 3 = serious
 * @param lastSeen when it was reported or last confirmed
 * @param sample   invented for a demonstration, not a real report
 */
public record Hazard(long id, Type type, double lat, double lon, int level, String note, Instant created,
                     Instant lastSeen, int confirmations, int gone, boolean photo, boolean sample) {

    public enum Type {
        // lifetime without a new confirmation, delay in minutes for level 1, 2 and 3
        POTHOLE(Duration.ofDays(120), 0.3, 1, 2),
        ACCIDENT(Duration.ofHours(3), 4, 8, 15),
        ROADWORK(Duration.ofDays(14), 2, 4, 8),
        FLOOD(Duration.ofHours(12), 3, 8, 20),
        OBSTACLE(Duration.ofHours(6), 1, 3, 6);

        /** Older reports are never active, whatever their type. */
        static final Duration LONGEST = Duration.ofDays(120);

        final Duration lifetime;
        private final double[] minutes;

        Type(Duration lifetime, double... minutes) {
            this.lifetime = lifetime;
            this.minutes = minutes;
        }

        /** Rough cost in minutes, used to compare routes. An estimate, not a measured delay. */
        double cost(int level) {
            return minutes[level - 1];
        }
    }

    /** Hidden once it is too old, or once more drivers say it is gone than say it is there. */
    boolean active(Instant now) {
        return lastSeen.plus(type.lifetime).isAfter(now) && gone < 2 + confirmations;
    }

    /** @param mine reported by the person who is looking, @param voted this person already answered */
    String json(boolean mine, boolean voted) {
        return "{\"id\":" + id + ",\"type\":\"" + type + "\",\"lat\":" + lat + ",\"lon\":" + lon
                + ",\"level\":" + level + ",\"note\":" + Json.quote(note) + ",\"created\":" + created.toEpochMilli()
                + ",\"lastSeen\":" + lastSeen.toEpochMilli() + ",\"confirmations\":" + confirmations
                + ",\"photo\":" + photo + ",\"sample\":" + sample + ",\"mine\":" + mine + ",\"voted\":" + voted + "}";
    }
}
