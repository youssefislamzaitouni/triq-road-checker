package ma.emsi.triq.core;

import org.opencv.core.Scalar;

/** Rough severity based on how much of the road area the pothole covers. */
public enum Severity {
    LOW(new Scalar(0, 255, 255)),     // yellow (BGR)
    MEDIUM(new Scalar(0, 140, 255)),  // orange
    HIGH(new Scalar(0, 0, 255));      // red

    private final Scalar color;

    Severity(Scalar color) {
        this.color = color;
    }

    public Scalar color() {
        return color;
    }

    /** @param areaRatio pothole area divided by road-region area */
    public static Severity fromAreaRatio(double areaRatio) {
        if (areaRatio >= 0.03) return HIGH;
        if (areaRatio >= 0.01) return MEDIUM;
        return LOW;
    }
}
