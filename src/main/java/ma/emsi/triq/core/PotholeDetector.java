package ma.emsi.triq.core;

import org.opencv.core.Core;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.MatOfInt;
import org.opencv.core.MatOfPoint;
import org.opencv.core.MatOfPoint2f;
import org.opencv.core.Point;
import org.opencv.core.Rect;
import org.opencv.core.Scalar;
import org.opencv.core.Size;
import org.opencv.imgproc.CLAHE;
import org.opencv.imgproc.Imgproc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Classical computer-vision pothole detector (no training data needed).
 *
 * <p>Pipeline:
 * <ol>
 *   <li>Crop the road region (bottom part of the frame)</li>
 *   <li>Grayscale + CLAHE (local contrast) + Gaussian blur</li>
 *   <li>Adaptive threshold: keep regions darker than their surroundings, at two scales</li>
 *   <li>Morphological open/close to clean the mask</li>
 *   <li>Contours, then filter by area, solidity and aspect ratio</li>
 *   <li>Score each candidate (lighter road on every side + contrast + shape) and assign severity</li>
 * </ol>
 *
 * <p>This is the baseline. {@link YoloPotholeDetector} is the deep-learning version behind the same API.
 */
public class PotholeDetector implements Detector {

    /** Grey levels by which the road must be lighter than the pothole. */
    private static final double MIN_CONTRAST = 10;

    private final DetectorConfig cfg;

    public PotholeDetector(DetectorConfig cfg) {
        this.cfg = cfg;
    }

    public DetectorConfig config() {
        return cfg;
    }

    @Override
    public String name() {
        return "Classical";
    }

    @Override
    public double suggestedConfidence() {
        return 0.5;
    }

    @Override
    public List<Detection> detect(Mat bgr) {
        int roadTop = (int) (bgr.rows() * cfg.roadTopRatio);
        Rect roadRect = new Rect(0, roadTop, bgr.cols(), bgr.rows() - roadTop);
        Mat road = new Mat(bgr, roadRect);
        Mat gray = preprocess(road);
        Mat plain = new Mat(); // without contrast enhancement, to measure real brightness differences
        Imgproc.cvtColor(road, plain, Imgproc.COLOR_BGR2GRAY);
        Imgproc.GaussianBlur(plain, plain, new Size(5, 5), 0);

        // Small neighbourhood for distant potholes, large one for close potholes that fill a small window.
        List<Detection> candidates = new ArrayList<>();
        for (int block : new int[]{cfg.adaptiveBlock, Math.max(cfg.adaptiveBlock, gray.rows() / 2)}) {
            collect(segmentDarkRegions(gray, block), plain, roadTop, candidates);
        }

        candidates.sort(Comparator.comparingDouble(Detection::confidence).reversed());
        List<Detection> result = new ArrayList<>();
        for (Detection d : candidates) {
            if (result.stream().noneMatch(kept -> samePothole(kept.box(), d.box()))) result.add(d);
        }
        return result;
    }

    /** Turns the dark regions of one mask into detections. */
    private void collect(Mat mask, Mat gray, int roadTop, List<Detection> out) {
        List<MatOfPoint> contours = new ArrayList<>();
        Imgproc.findContours(mask, contours, new Mat(), Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE);

        double roadArea = (double) gray.rows() * gray.cols();
        for (MatOfPoint c : contours) {
            double area = Imgproc.contourArea(c);
            double ratio = area / roadArea;
            Rect box = Imgproc.boundingRect(c);

            // Distant potholes look smaller, so the size limit shrinks towards the top of the road.
            double nearness = (box.y + box.height) / (double) gray.rows();
            double minRatio = cfg.minAreaRatio * Math.max(0.1, nearness * nearness);
            if (ratio < minRatio || ratio > cfg.maxAreaRatio) continue;

            // Rotated rectangle: a thin diagonal line (road edge) has a square upright box but is still elongated.
            Size rotated = Imgproc.minAreaRect(new MatOfPoint2f(c.toArray())).size;
            double aspect = Math.max(rotated.width, rotated.height) / Math.max(1, Math.min(rotated.width, rotated.height));
            if (aspect > cfg.maxAspectRatio) continue;

            double solidity = solidity(c, area);
            if (solidity < cfg.minSolidity) continue;

            double confidence = score(gray, c, box, solidity, aspect);
            if (confidence < cfg.minConfidence) continue;

            Rect imageBox = new Rect(box.x, box.y + roadTop, box.width, box.height);
            out.add(new Detection(imageBox, area, ratio, confidence, Severity.fromAreaRatio(ratio)));
        }
    }

    /** True when the boxes overlap by more than half of the smaller one. */
    private static boolean samePothole(Rect a, Rect b) {
        int w = Math.min(a.x + a.width, b.x + b.width) - Math.max(a.x, b.x);
        int h = Math.min(a.y + a.height, b.y + b.height) - Math.max(a.y, b.y);
        return w > 0 && h > 0 && (double) w * h > 0.5 * Math.min(a.area(), b.area());
    }

    /** Adds the line where the analysed road region starts. */
    @Override
    public Mat annotate(Mat bgr, List<Detection> detections) {
        Mat out = Detector.super.annotate(bgr, detections);
        int roadTop = (int) (bgr.rows() * cfg.roadTopRatio);
        Imgproc.line(out, new Point(0, roadTop), new Point(out.cols(), roadTop), new Scalar(255, 200, 0), 1);
        return out;
    }

    // ---------------------------------------------------------------- pipeline steps

    Mat preprocess(Mat road) {
        Mat gray = new Mat();
        Imgproc.cvtColor(road, gray, Imgproc.COLOR_BGR2GRAY);

        CLAHE clahe = Imgproc.createCLAHE(cfg.claheClip, new Size(8, 8));
        Mat enhanced = new Mat();
        clahe.apply(gray, enhanced);

        int k = odd(cfg.blurKernel);
        Imgproc.GaussianBlur(enhanced, enhanced, new Size(k, k), 0);
        return enhanced;
    }

    Mat segmentDarkRegions(Mat gray, int block) {
        Mat mask = new Mat();
        Imgproc.adaptiveThreshold(gray, mask, 255, Imgproc.ADAPTIVE_THRESH_MEAN_C,
                Imgproc.THRESH_BINARY_INV, odd(block), cfg.adaptiveC);

        Mat kernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE,
                new Size(cfg.morphKernel, cfg.morphKernel));
        Imgproc.morphologyEx(mask, mask, Imgproc.MORPH_OPEN, kernel);
        Imgproc.morphologyEx(mask, mask, Imgproc.MORPH_CLOSE, kernel);
        return mask;
    }

    private static double solidity(MatOfPoint contour, double area) {
        MatOfInt hullIdx = new MatOfInt();
        Imgproc.convexHull(contour, hullIdx);
        Point[] pts = contour.toArray();
        int[] idx = hullIdx.toArray();
        Point[] hullPts = new Point[idx.length];
        for (int i = 0; i < idx.length; i++) hullPts[i] = pts[idx[i]];
        double hullArea = Imgproc.contourArea(new MatOfPoint(hullPts));
        return hullArea > 0 ? area / hullArea : 0;
    }

    /**
     * Heuristic confidence: a pothole is a dark patch with lighter road all around it.
     * Road edges, shadows and lane markings are only lighter on one or two sides.
     */
    private static double score(Mat gray, MatOfPoint contour, Rect box, double solidity, double aspect) {
        int gap = 3, ring = Math.max(6, Math.min(box.width, box.height) / 3);
        int pad = gap + ring;
        int x1 = Math.max(0, box.x - pad), y1 = Math.max(0, box.y - pad);
        int x2 = Math.min(gray.cols(), box.x + box.width + pad), y2 = Math.min(gray.rows(), box.y + box.height + pad);
        Rect area = new Rect(x1, y1, x2 - x1, y2 - y1);
        Mat patch = new Mat(gray, area);

        Mat inside = Mat.zeros(area.size(), CvType.CV_8U);
        Imgproc.drawContours(inside, List.of(contour), 0, new Scalar(255), -1, Imgproc.LINE_8, new Mat(), 0,
                new Point(-x1, -y1));
        double meanInside = Core.mean(patch, inside).val[0];

        // Ring around the patch, with a small gap to skip the blurred edge.
        Mat inner = new Mat(), outer = new Mat();
        Imgproc.dilate(inside, inner, ellipse(gap));
        Imgproc.dilate(inside, outer, ellipse(pad));
        Core.subtract(outer, inner, outer);
        double ringPixels = Core.countNonZero(outer);
        if (ringPixels == 0) return 0;
        double contrast = Core.mean(patch, outer).val[0] - meanInside;

        Mat lighter = new Mat();
        Core.compare(patch, new Scalar(meanInside + MIN_CONTRAST), lighter, Core.CMP_GT);
        Core.bitwise_and(lighter, outer, lighter);
        double surrounded = Core.countNonZero(lighter) / ringPixels;

        double enclosed = clamp((surrounded - 0.6) / 0.35);              // 60% lighter => 0, 95% => 1
        double darkness = clamp((contrast - MIN_CONTRAST) / 30);
        double shape = clamp(solidity) * clamp(2.5 / aspect);
        return enclosed * (0.6 * darkness + 0.4 * shape);
    }

    private static Mat ellipse(int radius) {
        return Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, new Size(2 * radius + 1, 2 * radius + 1));
    }

    private static double clamp(double v) {
        return Math.max(0, Math.min(1, v));
    }

    private static int odd(int k) {
        return k % 2 == 0 ? k + 1 : k;
    }
}
