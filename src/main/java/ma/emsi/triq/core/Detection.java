package ma.emsi.triq.core;

import org.opencv.core.Rect;

/**
 * One detected pothole candidate.
 *
 * @param box        bounding box in image coordinates
 * @param area       contour area in pixels
 * @param areaRatio  area relative to the analysed road region
 * @param confidence heuristic score in [0,1] (darkness contrast + shape)
 * @param severity   LOW / MEDIUM / HIGH
 */
public record Detection(Rect box, double area, double areaRatio, double confidence, Severity severity) {

    @Override
    public String toString() {
        return String.format("Pothole[x=%d, y=%d, w=%d, h=%d, area=%.0fpx, conf=%.2f, %s]",
                box.x, box.y, box.width, box.height, area, confidence, severity);
    }
}
