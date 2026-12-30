package ma.emsi.triq.core;

import ma.emsi.triq.util.SampleImageGenerator;
import nu.pattern.OpenCV;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.Scalar;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PotholeDetectorTest {

    @BeforeAll
    static void loadOpenCv() {
        OpenCV.loadLocally();
    }

    @Test
    void detectsSyntheticPotholes() {
        Mat img = SampleImageGenerator.generate(960, 640, 3, 42);
        List<Detection> dets = new PotholeDetector(DetectorConfig.defaults()).detect(img);
        assertFalse(dets.isEmpty(), "should find at least one pothole");
        assertTrue(dets.size() <= 6, "should not explode into many false positives, got " + dets.size());
    }

    @Test
    void cleanRoadHasNoPotholes() {
        Mat img = SampleImageGenerator.generate(960, 640, 0, 7);
        List<Detection> dets = new PotholeDetector(DetectorConfig.defaults()).detect(img);
        assertTrue(dets.size() <= 1, "clean road should give (almost) no detections, got " + dets.size());
    }

    @Test
    void uniformImageHasNoPotholes() {
        Mat img = new Mat(480, 640, CvType.CV_8UC3, new Scalar(100, 100, 100));
        assertTrue(new PotholeDetector(DetectorConfig.defaults()).detect(img).isEmpty());
    }

    @Test
    void severityThresholds() {
        assertEquals(Severity.LOW, Severity.fromAreaRatio(0.005));
        assertEquals(Severity.MEDIUM, Severity.fromAreaRatio(0.02));
        assertEquals(Severity.HIGH, Severity.fromAreaRatio(0.05));
    }
}
