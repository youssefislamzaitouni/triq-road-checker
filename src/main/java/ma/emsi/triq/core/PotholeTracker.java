package ma.emsi.triq.core;

import org.opencv.core.Rect;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Follows potholes from one video frame to the next, so each one is counted once
 * instead of once per frame.
 */
public class PotholeTracker {

    /** Frames a pothole must be seen in before it counts. Filters one-frame false alarms. */
    private static final int MIN_HITS = 3;
    /** Frames a pothole may disappear before it is forgotten. */
    private static final int MAX_MISSES = 8;

    public static final class Track {
        private int id; // 0 until confirmed
        private Detection last;
        private Detection best;
        private int hits = 1;
        private int misses;

        private Track(Detection d) {
            last = d;
            best = d;
        }

        public int id() { return id; }
        public Detection last() { return last; }
        /** The largest view of this pothole, used for its severity in the report. */
        public Detection best() { return best; }
    }

    private final List<Track> active = new ArrayList<>();
    private final List<Track> confirmed = new ArrayList<>();

    /** @return for each detection, in the same order, the id of its pothole (0 = not confirmed yet) */
    public List<Integer> update(List<Detection> detections) {
        Track[] owner = new Track[detections.size()];
        List<Track> free = new ArrayList<>(active);

        // Closest pairs first, so two neighbouring potholes do not swap.
        record Pair(double distance, int detection, Track track) {
        }
        List<Pair> pairs = new ArrayList<>();
        for (int i = 0; i < detections.size(); i++) {
            for (Track t : free) {
                double dist = distance(detections.get(i).box(), t.last.box());
                if (dist < 1) pairs.add(new Pair(dist, i, t));
            }
        }
        pairs.sort((a, b) -> Double.compare(a.distance(), b.distance()));
        for (Pair p : pairs) {
            if (owner[p.detection()] != null || !free.remove(p.track())) continue;
            owner[p.detection()] = p.track();
            Track t = p.track();
            t.last = detections.get(p.detection());
            if (t.last.area() > t.best.area()) t.best = t.last;
            t.misses = 0;
            t.hits++;
        }

        for (Track t : free) t.misses++;
        active.removeIf(t -> t.misses > MAX_MISSES);

        List<Integer> ids = new ArrayList<>();
        for (int i = 0; i < owner.length; i++) {
            if (owner[i] == null) {
                owner[i] = new Track(detections.get(i));
                active.add(owner[i]);
            }
            if (owner[i].id == 0 && owner[i].hits >= MIN_HITS) {
                confirmed.add(owner[i]);
                owner[i].id = confirmed.size();
            }
            ids.add(owner[i].id);
        }
        return ids;
    }

    /** Every pothole confirmed since the start of the video. */
    public List<Track> confirmed() {
        return Collections.unmodifiableList(confirmed);
    }

    /** Distance between centres, where 1 means "as far as the average box size". */
    private static double distance(Rect a, Rect b) {
        double dx = (a.x + a.width / 2.0) - (b.x + b.width / 2.0);
        double dy = (a.y + a.height / 2.0) - (b.y + b.height / 2.0);
        double size = (a.width + a.height + b.width + b.height) / 4.0;
        return Math.hypot(dx, dy) / Math.max(1, size);
    }
}
