package ma.emsi.triq.core;

import org.junit.jupiter.api.Test;
import org.opencv.core.Rect;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PotholeTrackerTest {

    @Test
    void countsMovingPotholesOnce() {
        PotholeTracker tracker = new PotholeTracker();
        for (int f = 0; f < 20; f++) {
            if (f == 10) tracker.update(List.of()); // missed for one frame
            else tracker.update(List.of(det(100, 50 + 8 * f, 40), det(300, 40 + 8 * f, 40)));
        }
        assertEquals(2, tracker.confirmed().size());
    }

    @Test
    void ignoresOneFrameFalseAlarms() {
        PotholeTracker tracker = new PotholeTracker();
        for (int f = 0; f < 10; f++) tracker.update(f == 4 ? List.of(det(200, 200, 40)) : List.of());
        assertEquals(0, tracker.confirmed().size());
    }

    @Test
    void keepsTheLargestView() {
        PotholeTracker tracker = new PotholeTracker();
        for (int size : new int[]{20, 30, 40, 35}) tracker.update(List.of(det(100, 100, size)));
        assertEquals(40 * 40, tracker.confirmed().get(0).best().area());
    }

    private static Detection det(int x, int y, int size) {
        return new Detection(new Rect(x, y, size, size), size * size, 0.02, 0.8, Severity.MEDIUM);
    }
}
