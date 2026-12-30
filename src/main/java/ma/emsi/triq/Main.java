package ma.emsi.triq;

import ma.emsi.triq.core.Detection;
import ma.emsi.triq.core.Detector;
import ma.emsi.triq.core.DetectorConfig;
import ma.emsi.triq.core.PotholeDetector;
import ma.emsi.triq.core.YoloPotholeDetector;
import ma.emsi.triq.eval.Evaluator;
import ma.emsi.triq.io.ReportExporter;
import ma.emsi.triq.ui.MainWindow;
import ma.emsi.triq.web.Database;
import ma.emsi.triq.web.WebServer;
import nu.pattern.OpenCV;
import org.opencv.core.Mat;
import org.opencv.imgcodecs.Imgcodecs;

import javax.swing.SwingUtilities;
import java.awt.Desktop;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Entry point.
 * <ul>
 *   <li>No arguments: starts the map (Triq) and opens it in its own window.</li>
 *   <li>{@code --detector}: opens the detector window, to test photos and videos.</li>
 *   <li>{@code <input.jpg> [output.jpg]}: command-line mode, prints detections and writes an annotated image + CSV.</li>
 *   <li>{@code --model best.onnx <input.jpg> [output.jpg]}: same, with a YOLO model.</li>
 *   <li>{@code --eval <split folder> [--model best.onnx]}: precision / recall / AP on a labelled dataset.</li>
 * </ul>
 */
public class Main {

    public static void main(String[] args) throws Exception {
        OpenCV.loadLocally(); // loads the bundled native OpenCV library

        if (args.length == 0) {
            startMap();
            return;
        }
        if (args[0].equals("--detector")) {
            SwingUtilities.invokeLater(() -> new MainWindow().setVisible(true));
            return;
        }

        runCli(args);
    }

    /** Starts the map on this computer and opens it, or starts the public server when a host asks for it. */
    private static void startMap() throws Exception {
        if (System.getenv("TRIQ_ONLINE") != null) { // set in the Dockerfile
            String port = System.getenv().getOrDefault("PORT", "8080"), address = System.getenv("DATABASE_URL");
            if (address == null || address.isBlank()) {
                System.err.println("Set DATABASE_URL to the address of a PostgreSQL database.");
                System.exit(1);
            }
            new WebServer(Database.postgres(address.strip()), Integer.parseInt(port), true).start();
            System.out.println("Triq is online on port " + port);
            return;
        }

        Path data = Path.of("data"), running = data.resolve("address.txt");
        Database db;
        try {
            db = Database.local(data);
        } catch (Database.AlreadyOpen e) {
            System.out.println("Triq is already running, opening it.");
            openWindow(Files.exists(running) ? Files.readString(running).strip() : "http://localhost:8080/");
            return;
        }
        WebServer server = new WebServer(db, 8080, false);
        server.start();
        Files.writeString(running, server.url());
        System.out.println("Triq is running at " + server.url());
        System.out.println("Keep this window open. Close it to stop Triq.");
        openWindow(server.url());
    }

    /** Opens the map in its own window, without tabs or address bar. Falls back to the normal browser. */
    private static void openWindow(String url) throws Exception {
        for (String folder : new String[]{"ProgramFiles(x86)", "ProgramFiles", "LocalAppData"}) {
            String root = System.getenv(folder);
            if (root == null) continue;
            for (String exe : new String[]{"Microsoft/Edge/Application/msedge.exe", "Google/Chrome/Application/chrome.exe"}) {
                Path browser = Path.of(root, exe);
                if (!Files.isRegularFile(browser)) continue;
                try {
                    new ProcessBuilder(browser.toString(), "--app=" + url, "--window-size=1360,860")
                            .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
                    return;
                } catch (IOException e) {
                    System.err.println("Could not start " + browser + ": " + e.getMessage());
                }
            }
        }
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
            Desktop.getDesktop().browse(URI.create(url));
        }
    }

    private static void runCli(String[] args) throws Exception {
        Path model = null, split = null;
        List<String> files = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            boolean option = args[i].equals("--model") || args[i].equals("--eval");
            if (option && i + 1 == args.length) usage();
            if (args[i].equals("--model")) model = Path.of(args[++i]);
            else if (args[i].equals("--eval")) split = Path.of(args[++i]);
            else files.add(args[i]);
        }
        if (split != null) {
            runEvaluation(split, model);
            return;
        }
        if (files.isEmpty()) usage();

        String input = files.get(0);
        String output = files.size() > 1 ? files.get(1) : "annotated_" + Path.of(input).getFileName();

        Mat image = Imgcodecs.imread(input);
        if (image.empty()) {
            System.err.println("Could not read image: " + input);
            System.exit(1);
        }

        DetectorConfig config = DetectorConfig.defaults();
        Detector detector = model == null ? new PotholeDetector(config) : new YoloPotholeDetector(model, config);
        config.minConfidence = detector.suggestedConfidence();
        List<Detection> detections = detector.detect(image);

        System.out.printf("Found %d pothole candidate(s) in %s%n", detections.size(), input);
        detections.forEach(d -> System.out.println("  " + d));

        Imgcodecs.imwrite(output, detector.annotate(image, detections));
        Path csv = Path.of(output + ".csv");
        ReportExporter.toCsv(input, detections, csv);
        System.out.println("Annotated image: " + output);
        System.out.println("CSV report:      " + csv);
    }

    /** Compares the classical detector with the YOLO model (if given) on the same images. */
    private static void runEvaluation(Path split, Path model) throws Exception {
        DetectorConfig cfg = DetectorConfig.defaults();
        cfg.minConfidence = 0.01; // keep weak detections too, AP needs the full curve

        List<Detector> detectors = new ArrayList<>();
        detectors.add(new PotholeDetector(cfg));
        if (model != null) detectors.add(new YoloPotholeDetector(model, cfg));

        System.out.printf("%-28s %7s %7s %10s %8s %8s %8s %10s%n",
                "Detector", "Images", "Labels", "Precision", "Recall", "F1", "AP50", "ms/image");
        for (Detector d : detectors) {
            Evaluator.Result r = Evaluator.evaluate(d, split, d.suggestedConfidence());
            System.out.printf("%-28s %7d %7d %10.3f %8.3f %8.3f %8.3f %10.1f%n", r.detector(), r.images(),
                    r.labels(), r.precision(), r.recall(), r.f1(), r.ap50(), r.msPerImage());
        }
        System.out.println("Precision, recall and F1 use each detector's suggested confidence, IoU >= 0.50");
    }

    private static void usage() {
        System.err.println("Usage: [--model best.onnx] <input.jpg> [output.jpg]  |  --eval <split folder> [--model best.onnx]");
        System.exit(2);
    }
}
