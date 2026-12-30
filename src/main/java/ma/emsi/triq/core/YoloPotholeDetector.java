package ma.emsi.triq.core;

import org.opencv.core.Core;
import org.opencv.core.Mat;
import org.opencv.core.MatOfFloat;
import org.opencv.core.MatOfInt;
import org.opencv.core.MatOfRect2d;
import org.opencv.core.Rect;
import org.opencv.core.Rect2d;
import org.opencv.core.Scalar;
import org.opencv.core.Size;
import org.opencv.dnn.Dnn;
import org.opencv.dnn.Net;
import org.opencv.imgproc.Imgproc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Deep-learning detector: a YOLOv8 model exported to ONNX, run with OpenCV DNN.
 *
 * <p>Steps: letterbox (resize without distortion + grey padding), forward pass, decode boxes,
 * non-maximum suppression, map boxes back to the original image.
 *
 * <p>Every class of the model counts as a pothole, so train it on a pothole-only dataset.
 */
public class YoloPotholeDetector implements Detector {

    /** A bounding box is larger than the hole inside it. An ellipse fills pi/4 of its box. */
    private static final double BOX_FILL = Math.PI / 4;
    private static final double NMS_IOU = 0.45;

    private final Net net;
    private final DetectorConfig cfg;
    private final int inputSize;
    private final String name;

    public YoloPotholeDetector(Path onnx, DetectorConfig cfg) {
        this(onnx, cfg, 640);
    }

    /** @param inputSize the imgsz used when exporting the model */
    public YoloPotholeDetector(Path onnx, DetectorConfig cfg, int inputSize) {
        if (!Files.isRegularFile(onnx)) throw new IllegalArgumentException("Model not found: " + onnx);
        this.net = Dnn.readNetFromONNX(onnx.toString());
        this.cfg = cfg;
        this.inputSize = inputSize;
        this.name = "YOLO (" + onnx.getFileName() + ")";
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public double suggestedConfidence() {
        return 0.3;
    }

    /** Synchronized because an OpenCV Net must not be used by two threads at once (GUI + video). */
    @Override
    public synchronized List<Detection> detect(Mat bgr) {
        double scale = Math.min((double) inputSize / bgr.cols(), (double) inputSize / bgr.rows());
        int w = (int) Math.round(bgr.cols() * scale), h = (int) Math.round(bgr.rows() * scale);
        int padX = (inputSize - w) / 2, padY = (inputSize - h) / 2;

        Mat input = new Mat();
        Imgproc.resize(bgr, input, new Size(w, h));
        Core.copyMakeBorder(input, input, padY, inputSize - h - padY, padX, inputSize - w - padX,
                Core.BORDER_CONSTANT, new Scalar(114, 114, 114));

        net.setInput(Dnn.blobFromImage(input, 1 / 255.0, new Size(inputSize, inputSize), new Scalar(0), true, false));
        Mat out = net.forward(); // 1 x (4 + classes) x boxes
        if (out.dims() != 3) throw new IllegalStateException("Unexpected model output, expected a YOLOv8 detection model");

        int attrs = out.size(1), boxes = out.size(2);
        float[] data = new float[attrs * boxes];
        out.reshape(1, attrs).get(0, 0, data);

        List<Rect2d> rects = new ArrayList<>();
        List<Float> scores = new ArrayList<>();
        for (int i = 0; i < boxes; i++) {
            float best = 0;
            for (int c = 4; c < attrs; c++) best = Math.max(best, data[c * boxes + i]);
            if (best < cfg.minConfidence || best <= 0) continue;

            double cx = (data[i] - padX) / scale, cy = (data[boxes + i] - padY) / scale;
            double bw = data[2 * boxes + i] / scale, bh = data[3 * boxes + i] / scale;
            rects.add(new Rect2d(cx - bw / 2, cy - bh / 2, bw, bh));
            scores.add(best);
        }
        if (rects.isEmpty()) return List.of();

        MatOfRect2d rectMat = new MatOfRect2d();
        rectMat.fromList(rects);
        MatOfFloat scoreMat = new MatOfFloat();
        scoreMat.fromList(scores);
        MatOfInt keep = new MatOfInt();
        Dnn.NMSBoxes(rectMat, scoreMat, 0f, (float) NMS_IOU, keep);

        // Same reference area as the classical detector, so severities are comparable.
        double roadArea = bgr.cols() * (bgr.rows() * (1 - cfg.roadTopRatio));
        List<Detection> result = new ArrayList<>();
        for (int i : keep.toArray()) {
            Rect box = clip(rects.get(i), bgr.cols(), bgr.rows());
            if (box.width <= 0 || box.height <= 0) continue;
            double area = box.area() * BOX_FILL;
            double ratio = area / roadArea;
            result.add(new Detection(box, area, ratio, scores.get(i), Severity.fromAreaRatio(ratio)));
        }
        result.sort(Comparator.comparingDouble(Detection::confidence).reversed());
        return result;
    }

    private static Rect clip(Rect2d r, int cols, int rows) {
        int x1 = (int) Math.round(Math.max(0, r.x)), y1 = (int) Math.round(Math.max(0, r.y));
        int x2 = (int) Math.round(Math.min(cols, r.x + r.width)), y2 = (int) Math.round(Math.min(rows, r.y + r.height));
        return new Rect(x1, y1, Math.max(0, x2 - x1), Math.max(0, y2 - y1));
    }
}
