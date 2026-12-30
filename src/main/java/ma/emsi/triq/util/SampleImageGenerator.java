package ma.emsi.triq.util;

import org.opencv.core.Core;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.MatOfPoint;
import org.opencv.core.Point;
import org.opencv.core.Scalar;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;

import java.util.List;
import java.util.Random;

/**
 * Generates a synthetic road picture with dark elliptical "potholes".
 * Useful for the demo button and unit tests before you have a real dataset.
 */
public final class SampleImageGenerator {

    private SampleImageGenerator() {
    }

    public static Mat generate(int width, int height, int potholes, long seed) {
        Random rnd = new Random(seed);
        Mat img = new Mat(height, width, CvType.CV_8UC3, new Scalar(200, 180, 140)); // sky-ish background

        // Road as a trapezoid (perspective)
        int horizon = (int) (height * 0.4);
        MatOfPoint road = new MatOfPoint(
                new Point(width * 0.4, horizon), new Point(width * 0.6, horizon),
                new Point(width, height), new Point(0, height));
        Imgproc.fillPoly(img, List.of(road), new Scalar(105, 105, 105));

        // Asphalt texture noise
        Mat noise = new Mat(img.size(), img.type());
        Core.randn(noise, 20, 10);           // 8-bit Mat can't hold negatives, so use an offset...
        Core.add(img, noise, img);
        Core.subtract(img, new Scalar(20, 20, 20), img); // ...and remove it again

        // Lane markings (thin, bright, should NOT be detected)
        for (int y = horizon + 20; y < height; y += 60) {
            Imgproc.line(img, new Point(width / 2.0, y), new Point(width / 2.0, y + 30), new Scalar(230, 230, 230), 4);
        }

        // Potholes: dark irregular ellipses in the lower part
        for (int i = 0; i < potholes; i++) {
            int cx = (int) (width * (0.2 + 0.6 * rnd.nextDouble()));
            int cy = (int) (height * (0.6 + 0.3 * rnd.nextDouble()));
            int ax = 30 + rnd.nextInt(40);
            int ay = 15 + rnd.nextInt(20);
            Imgproc.ellipse(img, new Point(cx, cy), new Size(ax, ay), rnd.nextInt(30) - 15, 0, 360,
                    new Scalar(40, 40, 45), -1);
            Imgproc.ellipse(img, new Point(cx + 3, cy + 2), new Size(ax * 0.6, ay * 0.6), 0, 0, 360,
                    new Scalar(25, 25, 30), -1);
        }

        Imgproc.GaussianBlur(img, img, new Size(3, 3), 0);
        return img;
    }
}
