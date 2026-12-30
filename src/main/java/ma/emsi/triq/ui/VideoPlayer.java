package ma.emsi.triq.ui;

import ma.emsi.triq.core.Detection;
import ma.emsi.triq.core.Detector;
import ma.emsi.triq.core.PotholeTracker;
import org.opencv.core.Mat;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;
import org.opencv.videoio.VideoCapture;
import org.opencv.videoio.Videoio;

import java.util.List;
import java.util.function.Supplier;

/** Plays one video file or the webcam on its own thread, at the real speed of the video. */
final class VideoPlayer {

    /** One analysed frame. {@code position} and {@code length} are in seconds, length 0 = live. */
    record Frame(Mat image, List<Detection> detections, List<Integer> ids, List<Detection> unique,
                 double position, double length, long detectMs) {
    }

    interface Listener {
        void onFrame(Frame frame);

        /** The video reached its end. */
        void onEnd();

        void onError(String message);
    }

    private final String path;
    private final Supplier<Detector> detector;
    private final Listener listener;
    private final Object lock = new Object();
    private boolean paused, stopped, refresh;
    private double seekTo = -1;

    /** @param path video file, or null for the default webcam */
    VideoPlayer(String path, Supplier<Detector> detector, Listener listener) {
        this.path = path;
        this.detector = detector;
        this.listener = listener;
    }

    void start() {
        Thread t = new Thread(this::run, "video-player");
        t.setDaemon(true);
        t.start();
    }

    void stop() {
        synchronized (lock) {
            stopped = true;
            lock.notifyAll();
        }
    }

    void setPaused(boolean value) {
        synchronized (lock) {
            paused = value;
            lock.notifyAll();
        }
    }

    boolean isPaused() {
        synchronized (lock) {
            return paused;
        }
    }

    boolean isStopped() {
        synchronized (lock) {
            return stopped;
        }
    }

    /** Jumps to a time in seconds. Counting restarts from there, so nothing is counted twice. */
    void seek(double seconds) {
        synchronized (lock) {
            seekTo = seconds;
            lock.notifyAll();
        }
    }

    /** Analyses the current frame again, after a setting changed while paused. */
    void refresh() {
        synchronized (lock) {
            refresh = true;
            lock.notifyAll();
        }
    }

    private void run() {
        VideoCapture cap = path == null ? new VideoCapture(0) : new VideoCapture(path);
        try {
            if (!cap.isOpened()) {
                listener.onError(path == null
                        ? "The webcam could not be opened. Check that no other app is using it."
                        : "This video could not be opened. Try an MP4 file.");
                return;
            }
            play(cap);
        } catch (Exception e) {
            listener.onError("Video stopped: " + e.getMessage());
        } finally {
            cap.release();
            stop();
        }
    }

    private void play(VideoCapture cap) throws InterruptedException {
        boolean live = path == null;
        double fps = cap.get(Videoio.CAP_PROP_FPS);
        if (!(fps > 1 && fps < 240)) fps = 25;
        double length = live ? 0 : Math.max(0, cap.get(Videoio.CAP_PROP_FRAME_COUNT) / fps);

        PotholeTracker tracker = new PotholeTracker();
        Mat raw = new Mat(), current = null;
        long index = 0;                    // frames read so far
        long clock = System.nanoTime();    // moment at which frame "clockIndex" was due
        long clockIndex = 0;

        while (true) {
            boolean again, moved = false;
            synchronized (lock) {
                boolean waited = false;
                while (paused && !stopped && !refresh && seekTo < 0 && current != null) {
                    waited = true;
                    lock.wait();
                }
                if (stopped) return;
                again = refresh && current != null;
                refresh = false;
                if (seekTo >= 0 && !live) {
                    index = Math.round(seekTo * fps);
                    cap.set(Videoio.CAP_PROP_POS_FRAMES, index);
                    tracker = new PotholeTracker();
                    moved = true;
                    again = false;
                }
                seekTo = -1;
                if (waited || moved) {
                    clock = System.nanoTime();
                    clockIndex = index;
                }
            }

            if (!again) {
                // Too slow for this video? Skip frames instead of playing in slow motion.
                if (!live && !moved) {
                    long due = clockIndex + (long) ((System.nanoTime() - clock) / 1e9 * fps);
                    for (int skipped = 0; index < due && skipped < 10 && cap.grab(); skipped++) index++;
                }
                if (!cap.read(raw)) {
                    if (live) throw new IllegalStateException("no more pictures from the webcam");
                    synchronized (lock) {
                        paused = true;
                    }
                    listener.onEnd();
                    if (current == null) return;
                    continue;
                }
                index++;
                current = resize(raw);
            }

            Detector d = detector.get();
            long t0 = System.nanoTime();
            List<Detection> found = d.detect(current);
            long ms = (System.nanoTime() - t0) / 1_000_000;
            List<Integer> ids = again ? List.of() : tracker.update(found);
            List<Detection> unique = tracker.confirmed().stream().map(PotholeTracker.Track::best).toList();
            listener.onFrame(new Frame(current, found, ids, unique, index / fps, length, ms));

            if (!live && !again) {
                long wait = clock + (long) ((index - clockIndex) * 1e9 / fps) - System.nanoTime();
                if (wait > 0) {
                    synchronized (lock) {
                        if (!stopped && seekTo < 0 && !paused) lock.wait(wait / 1_000_000, (int) (wait % 1_000_000));
                    }
                }
            }
        }
    }

    private static Mat resize(Mat frame) {
        if (frame.cols() <= 960) return frame.clone();
        double s = 960.0 / frame.cols();
        Mat out = new Mat();
        Imgproc.resize(frame, out, new Size(960, Math.round(frame.rows() * s)), 0, 0, Imgproc.INTER_AREA);
        return out;
    }
}
