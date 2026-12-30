package ma.emsi.triq.eval;

import ma.emsi.triq.core.Detection;
import ma.emsi.triq.core.Detector;
import ma.emsi.triq.core.Severity;
import nu.pattern.OpenCV;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.Rect;
import org.opencv.core.Scalar;
import org.opencv.imgcodecs.Imgcodecs;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EvaluatorTest {

    @BeforeAll
    static void loadOpenCv() {
        OpenCV.loadLocally();
    }

    @Test
    void countsCorrectWrongAndMissed(@TempDir Path split) throws Exception {
        Files.createDirectories(split.resolve("images"));
        Files.createDirectories(split.resolve("labels"));
        Imgcodecs.imwrite(split.resolve("images/a.png").toString(), new Mat(100, 100, CvType.CV_8UC3, new Scalar(0, 0, 0)));
        // two labelled potholes: (10,10,20,20) and (60,60,20,20)
        Files.writeString(split.resolve("labels/a.txt"), "0 0.2 0.2 0.2 0.2\n0 0.7 0.7 0.2 0.2\n");

        Detector fake = new Detector() {
            public String name() { return "fake"; }
            public double suggestedConfidence() { return 0.35; }
            public List<Detection> detect(Mat m) {
                return List.of(det(10, 10, 0.9), det(12, 10, 0.8), det(60, 60, 0.1)); // hit, duplicate, weak hit
            }
        };
        Evaluator.Result r = Evaluator.evaluate(fake, split, 0.35);
        assertEquals(2, r.labels());
        assertEquals(0.5, r.precision(), 1e-9);
        assertEquals(0.5, r.recall(), 1e-9);
        assertEquals((1.0 + 2.0 / 3) / 2, r.ap50(), 1e-9);
    }

    private static Detection det(int x, int y, double confidence) {
        return new Detection(new Rect(x, y, 20, 20), 400, 0.04, confidence, Severity.HIGH);
    }
}
