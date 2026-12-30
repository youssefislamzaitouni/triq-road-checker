package ma.emsi.triq.core;

/**
 * Tunable parameters of the classical-CV pipeline.
 * Change these (or expose them with sliders in the UI) to adapt to your own road photos.
 */
public class DetectorConfig {

    /** Only the bottom part of the image is analysed (where the road usually is). 0.4 = skip top 40%. */
    public double roadTopRatio = 0.4;

    /** Gaussian blur kernel size (odd number). */
    public int blurKernel = 7;

    /** CLAHE contrast enhancement clip limit. */
    public double claheClip = 2.0;

    /** Adaptive threshold block size (odd) and constant C: dark regions vs local neighbourhood. */
    public int adaptiveBlock = 51;
    public double adaptiveC = 12;

    /** Morphology kernel size used to close holes and remove noise. */
    public int morphKernel = 5;

    /** Min / max contour area as a fraction of the road region. */
    public double minAreaRatio = 0.002;
    public double maxAreaRatio = 0.25;

    /** Shape filters: potholes are blob-like, not long thin lines (cracks, lane markings, shadows of poles). */
    public double minSolidity = 0.55;
    public double maxAspectRatio = 4.0;

    /** Candidates below this confidence are dropped. */
    public double minConfidence = 0.5;

    public static DetectorConfig defaults() {
        return new DetectorConfig();
    }
}
