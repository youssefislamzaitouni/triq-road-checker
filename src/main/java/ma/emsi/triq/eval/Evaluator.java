package ma.emsi.triq.eval;

import ma.emsi.triq.core.Detection;
import ma.emsi.triq.core.Detector;
import org.opencv.core.Mat;
import org.opencv.core.Rect;
import org.opencv.imgcodecs.Imgcodecs;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * Measures a detector on a labelled YOLO dataset split (a folder with {@code images/} and {@code labels/}).
 * A detection is correct when its IoU with a not yet matched label is at least 0.5.
 */
public final class Evaluator {

    private static final double IOU = 0.5;

    /**
     * @param ap50 average precision at IoU 0.5. Detections under the detector's minConfidence are never
     *             seen here, so use a low minConfidence when you want the full curve.
     */
    public record Result(String detector, int images, int labels, int tp, int fp, double ap50, double msPerImage) {
        public double precision() { return tp + fp == 0 ? 0 : (double) tp / (tp + fp); }
        public double recall() { return labels == 0 ? 0 : (double) tp / labels; }
        public double f1() {
            double p = precision(), r = recall();
            return p + r == 0 ? 0 : 2 * p * r / (p + r);
        }
    }

    private record Scored(double confidence, boolean correct) {
    }

    private Evaluator() {
    }

    /** @param reportConfidence threshold used for precision and recall (AP uses every detection) */
    public static Result evaluate(Detector detector, Path split, double reportConfidence) throws IOException {
        List<Path> images;
        try (Stream<Path> s = Files.list(split.resolve("images"))) {
            images = s.filter(p -> p.toString().toLowerCase().matches(".*\\.(jpg|jpeg|png|bmp)")).sorted().toList();
        }
        List<Scored> all = new ArrayList<>();
        int labels = 0, read = 0;
        long nanos = 0;
        for (Path p : images) {
            Mat img = Imgcodecs.imread(p.toString());
            if (img.empty()) {
                System.err.println("Skipped unreadable image: " + p);
                continue;
            }
            read++;
            List<Rect> truth = readLabels(split.resolve("labels"), p, img.cols(), img.rows());
            labels += truth.size();
            long t0 = System.nanoTime();
            List<Detection> found = detector.detect(img);
            nanos += System.nanoTime() - t0;
            match(found, truth, all);
        }
        all.sort(Comparator.comparingDouble(Scored::confidence).reversed());
        int tp = 0, fp = 0;
        for (Scored s : all) {
            if (s.confidence() < reportConfidence) break;
            if (s.correct()) tp++; else fp++;
        }
        return new Result(detector.name(), read, labels, tp, fp, averagePrecision(all, labels),
                read == 0 ? 0 : nanos / 1e6 / read);
    }

    /** Greedy matching, best confidence first: each label can be used once. */
    private static void match(List<Detection> found, List<Rect> truth, List<Scored> out) {
        boolean[] used = new boolean[truth.size()];
        for (Detection d : found) {
            int best = -1;
            double bestIou = IOU;
            for (int i = 0; i < truth.size(); i++) {
                double iou = iou(d.box(), truth.get(i));
                if (!used[i] && iou >= bestIou) {
                    best = i;
                    bestIou = iou;
                }
            }
            if (best >= 0) used[best] = true;
            out.add(new Scored(d.confidence(), best >= 0));
        }
    }

    /** Area under the precision-recall curve, with precision made non-increasing. */
    private static double averagePrecision(List<Scored> sorted, int labels) {
        if (labels == 0) return 0;
        double[] precision = new double[sorted.size()];
        int tp = 0;
        for (int i = 0; i < precision.length; i++) {
            if (sorted.get(i).correct()) tp++;
            precision[i] = (double) tp / (i + 1);
        }
        double ap = 0, best = 0;
        for (int i = precision.length - 1; i >= 0; i--) {
            best = Math.max(best, precision[i]);
            if (sorted.get(i).correct()) ap += best / labels;
        }
        return ap;
    }

    static double iou(Rect a, Rect b) {
        int w = Math.min(a.x + a.width, b.x + b.width) - Math.max(a.x, b.x);
        int h = Math.min(a.y + a.height, b.y + b.height) - Math.max(a.y, b.y);
        if (w <= 0 || h <= 0) return 0;
        double inter = (double) w * h;
        return inter / (a.area() + b.area() - inter);
    }

    /** Reads "class cx cy w h" (normalised), or segmentation polygons "class x1 y1 x2 y2 ...". */
    private static List<Rect> readLabels(Path dir, Path image, int cols, int rows) throws IOException {
        String file = image.getFileName().toString();
        Path txt = dir.resolve(file.substring(0, file.lastIndexOf('.')) + ".txt");
        List<Rect> boxes = new ArrayList<>();
        if (!Files.exists(txt)) return boxes; // image without potholes
        for (String line : Files.readAllLines(txt)) {
            String[] t = line.trim().split("\\s+");
            if (t.length < 5) continue;
            double x1 = 1, y1 = 1, x2 = 0, y2 = 0;
            if (t.length == 5) {
                double cx = Double.parseDouble(t[1]), cy = Double.parseDouble(t[2]);
                double w = Double.parseDouble(t[3]), h = Double.parseDouble(t[4]);
                x1 = cx - w / 2; y1 = cy - h / 2; x2 = cx + w / 2; y2 = cy + h / 2;
            } else {
                for (int i = 1; i + 1 < t.length; i += 2) {
                    double x = Double.parseDouble(t[i]), y = Double.parseDouble(t[i + 1]);
                    x1 = Math.min(x1, x); x2 = Math.max(x2, x);
                    y1 = Math.min(y1, y); y2 = Math.max(y2, y);
                }
            }
            boxes.add(new Rect((int) Math.round(x1 * cols), (int) Math.round(y1 * rows),
                    (int) Math.round((x2 - x1) * cols), (int) Math.round((y2 - y1) * rows)));
        }
        return boxes;
    }
}
