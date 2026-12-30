package ma.emsi.triq.core;

import org.opencv.core.Mat;
import org.opencv.core.Point;
import org.opencv.core.Scalar;
import org.opencv.imgproc.Imgproc;

import java.util.List;

/** Common API of the classical detector and the YOLO detector, so the GUI, CLI and evaluation can use either. */
public interface Detector {

    /** Short name shown in the GUI and in reports. */
    String name();

    /** Minimum confidence that works well for this detector. The two scores are not on the same scale. */
    double suggestedConfidence();

    /** @return detections sorted by confidence, highest first */
    List<Detection> detect(Mat bgr);

    /** Draws boxes + labels on a copy of the image. */
    default Mat annotate(Mat bgr, List<Detection> detections) {
        Mat out = bgr.clone();
        for (Detection d : detections) {
            Scalar color = d.severity().color();
            Imgproc.rectangle(out, d.box().tl(), d.box().br(), color, 2);
            String label = String.format("%s %.0f%%", d.severity(), d.confidence() * 100);
            Point org = new Point(d.box().x, Math.max(15, d.box().y - 6));
            Imgproc.putText(out, label, org, Imgproc.FONT_HERSHEY_SIMPLEX, 0.5, color, 2);
        }
        Imgproc.putText(out, "Potholes: " + detections.size(), new Point(10, 25),
                Imgproc.FONT_HERSHEY_SIMPLEX, 0.8, new Scalar(255, 255, 255), 2);
        return out;
    }
}
