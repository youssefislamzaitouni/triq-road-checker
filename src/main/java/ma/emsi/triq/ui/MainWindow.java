package ma.emsi.triq.ui;

import ma.emsi.triq.core.Detection;
import ma.emsi.triq.core.Detector;
import ma.emsi.triq.core.DetectorConfig;
import ma.emsi.triq.core.PotholeDetector;
import ma.emsi.triq.core.Severity;
import ma.emsi.triq.core.YoloPotholeDetector;
import ma.emsi.triq.io.ReportExporter;
import ma.emsi.triq.util.ImageUtils;
import ma.emsi.triq.util.SampleImageGenerator;
import org.opencv.core.Mat;
import org.opencv.core.MatOfByte;
import org.opencv.imgcodecs.Imgcodecs;

import javax.swing.*;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.DoubleConsumer;

/** Main window: picture or video in the middle, results and settings on the right. */
public class MainWindow extends JFrame {

    private static final String IMAGES = "*.jpg;*.jpeg;*.png;*.bmp";
    private static final String VIDEOS = "*.mp4;*.avi;*.mov;*.mkv";

    private final DetectorConfig config = DetectorConfig.defaults();
    private final Detector classical = new PotholeDetector(config);
    private Detector yolo;
    private volatile Detector detector = classical;

    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "detector");
        t.setDaemon(true);
        return t;
    });

    private final ImageView view = new ImageView();
    private final DefaultListModel<Detection> listModel = new DefaultListModel<>();
    private final JList<Detection> list = new JList<>(listModel);
    private final JLabel total = Theme.label("0", Font.BOLD, 44, Theme.TEXT);
    private final JLabel totalCaption = Theme.label("potholes", Font.PLAIN, 14, Theme.MUTED);
    private final Map<Severity, JLabel> counts = new EnumMap<>(Severity.class);
    private final JLabel status = Theme.label("Ready", Font.PLAIN, 13, Theme.MUTED);

    private final JPanel transport = new JPanel(new BorderLayout(12, 0));
    private final Theme.PlayButton playButton = new Theme.PlayButton(e -> togglePlay());
    private final JSlider timeline = new JSlider(0, 1000, 0);
    private final JLabel time = Theme.label("0:00 / 0:00", Font.PLAIN, 13, Theme.MUTED);
    private boolean updatingTimeline;

    private final Theme.FlatButton classicalButton = new Theme.FlatButton("Classical", e -> use(classical));
    private final Theme.FlatButton yoloButton = new Theme.FlatButton("YOLO", e -> useYolo());
    private Setting roadTop, darkness, minSize, minConfidence;

    private Mat currentImage;
    private String currentSource = "";
    private List<Detection> currentDetections = List.of(); // boxes on screen
    private List<Detection> report = List.of();            // potholes that go into the CSV
    private VideoPlayer player;
    private double videoLength;
    private int request; // number of the latest picture analysis, older results are dropped

    public MainWindow() {
        super("Pothole Detector");
        setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
        setIconImage(icon());
        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(Theme.BG);
        root.add(buildHeader(), BorderLayout.NORTH);
        root.add(buildCenter(), BorderLayout.CENTER);
        root.add(buildSidebar(), BorderLayout.EAST);
        setContentPane(root);
        installDrop(root);
        installShortcuts(root);
        setMinimumSize(new Dimension(1000, 640));
        setSize(1280, 800);
        setLocationRelativeTo(null);

        setFocusTraversalPolicy(new LayoutFocusTraversalPolicy() {
            @Override
            public Component getInitialComponent(Window w) {
                return view;
            }
        });
        view.setRoadTop(config.roadTopRatio, false);
        classicalButton.setOn(true);
        Path model = Path.of("models", "best.onnx");
        if (Files.isRegularFile(model)) loadModel(model.toFile());
    }

    // ---------------------------------------------------------------- layout

    private JComponent buildHeader() {
        JPanel bar = new JPanel(new BorderLayout());
        bar.setBackground(Theme.PANEL);
        bar.setBorder(BorderFactory.createEmptyBorder(12, 16, 12, 16));

        JPanel sources = row(8);
        sources.add(new Theme.FlatButton("Photo", e -> chooseImage()));
        sources.add(new Theme.FlatButton("Video", e -> chooseVideo()));
        sources.add(new Theme.FlatButton("Webcam", e -> startVideo(null)));
        sources.add(new Theme.FlatButton("Demo", e -> loadDemo()));
        bar.add(sources, BorderLayout.WEST);

        JPanel detectors = row(8);
        detectors.add(Theme.label("Detector", Font.PLAIN, 13, Theme.MUTED));
        detectors.add(classicalButton);
        detectors.add(yoloButton);
        yoloButton.setToolTipText("Load a trained model (.onnx)");
        bar.add(detectors, BorderLayout.EAST);
        return bar;
    }

    private JComponent buildCenter() {
        JPanel center = new JPanel(new BorderLayout());
        center.setOpaque(false);
        center.add(view, BorderLayout.CENTER);

        transport.setBackground(Theme.PANEL);
        transport.setBorder(BorderFactory.createEmptyBorder(8, 16, 8, 16));
        Theme.style(timeline);
        timeline.getAccessibleContext().setAccessibleName("Video position");
        timeline.addChangeListener(e -> {
            if (updatingTimeline || player == null) return;
            double seconds = timeline.getValue() / 1000.0 * videoLength;
            time.setText(clock(seconds) + " / " + clock(videoLength));
            if (!timeline.getValueIsAdjusting()) player.seek(seconds);
        });
        transport.add(playButton, BorderLayout.WEST);
        transport.add(timeline, BorderLayout.CENTER);
        transport.add(time, BorderLayout.EAST);
        transport.setVisible(false);

        JPanel foot = new JPanel(new BorderLayout());
        foot.setBackground(Theme.PANEL);
        status.setBorder(BorderFactory.createEmptyBorder(8, 16, 8, 16));
        foot.add(transport, BorderLayout.NORTH);
        foot.add(status, BorderLayout.SOUTH);
        center.add(foot, BorderLayout.SOUTH);
        return center;
    }

    private JComponent buildSidebar() {
        JPanel side = new JPanel(new BorderLayout(0, 16));
        side.setBackground(Theme.PANEL);
        side.setPreferredSize(new Dimension(320, 0));
        side.setBorder(BorderFactory.createEmptyBorder(8, 20, 20, 20));

        // count
        JPanel summary = new JPanel(new BorderLayout(0, 8));
        summary.setOpaque(false);
        JPanel big = row(10);
        big.add(total);
        big.add(totalCaption);
        summary.add(big, BorderLayout.NORTH);
        JPanel split = new JPanel(new GridLayout(1, 3, 8, 0));
        split.setOpaque(false);
        for (Severity s : new Severity[]{Severity.HIGH, Severity.MEDIUM, Severity.LOW}) {
            JLabel n = Theme.label("0", Font.BOLD, 20, Theme.color(s));
            counts.put(s, n);
            JPanel cell = new JPanel(new BorderLayout());
            cell.setBackground(Theme.RAISED);
            cell.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
            cell.add(n, BorderLayout.CENTER);
            cell.add(Theme.label(title(s), Font.PLAIN, 12, Theme.MUTED), BorderLayout.SOUTH);
            split.add(cell);
        }
        summary.add(split, BorderLayout.CENTER);
        side.add(summary, BorderLayout.NORTH);

        // list
        list.setOpaque(false);
        list.setCellRenderer(new DetectionRow());
        list.setFixedCellHeight(46);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.addListSelectionListener(e -> view.highlight(currentDetections.indexOf(list.getSelectedValue())));
        JScrollPane scroll = new JScrollPane(list);
        Theme.style(scroll);
        side.add(scroll, BorderLayout.CENTER);

        // settings and export
        JPanel bottom = new JPanel();
        bottom.setOpaque(false);
        bottom.setLayout(new BoxLayout(bottom, BoxLayout.Y_AXIS));
        roadTop = new Setting("Ignore top of picture", 0, 80, 1, "%", config.roadTopRatio * 100, v -> config.roadTopRatio = v / 100);
        darkness = new Setting("Darkness needed", 1, 40, 1, "", config.adaptiveC, v -> config.adaptiveC = v);
        minSize = new Setting("Smallest pothole", 1, 50, 10, "%", config.minAreaRatio * 100, v -> config.minAreaRatio = v / 100);
        minConfidence = new Setting("Minimum confidence", 0, 100, 1, "%", config.minConfidence * 100, v -> config.minConfidence = v / 100);
        roadTop.slider.addChangeListener(e -> view.setRoadTop(config.roadTopRatio, roadTop.slider.getValueIsAdjusting()));
        for (Setting s : new Setting[]{minConfidence, roadTop, darkness, minSize}) {
            bottom.add(s);
            bottom.add(Box.createVerticalStrut(8));
        }
        JPanel buttons = new JPanel(new GridLayout(1, 3, 8, 0));
        buttons.setOpaque(false);
        buttons.setAlignmentX(LEFT_ALIGNMENT);
        buttons.add(compact(new Theme.FlatButton("Reset", e -> resetSettings()), "Put the settings back to their defaults"));
        buttons.add(compact(new Theme.FlatButton("CSV", e -> exportCsv()), "Save the results as a CSV report"));
        buttons.add(compact(new Theme.FlatButton("Picture", e -> savePicture()), "Save the picture with its boxes"));
        bottom.add(Box.createVerticalStrut(6));
        bottom.add(buttons);
        side.add(bottom, BorderLayout.SOUTH);
        return side;
    }

    private static JPanel row(int gap) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, gap, 0));
        p.setOpaque(false);
        p.setBorder(BorderFactory.createEmptyBorder(0, -gap, 0, -gap));
        return p;
    }

    private static JButton compact(JButton b, String tip) {
        b.setBorder(BorderFactory.createEmptyBorder(9, 4, 9, 4));
        b.setToolTipText(tip);
        return b;
    }

    /** Caption, value and slider. The slider holds whole numbers, the value is slider / scale. */
    private final class Setting extends JPanel {
        final JSlider slider;
        private final int scale;
        private final int initial;

        Setting(String caption, int min, int max, int scale, String unit, double value, DoubleConsumer apply) {
            super(new BorderLayout(0, 2));
            this.scale = scale;
            setOpaque(false);
            setAlignmentX(LEFT_ALIGNMENT);
            initial = (int) Math.round(value * scale);
            slider = new JSlider(min, max, initial);
            Theme.style(slider);
            slider.getAccessibleContext().setAccessibleName(caption);
            JLabel number = Theme.label(format(unit), Font.BOLD, 13, Theme.TEXT);
            add(Theme.label(caption, Font.PLAIN, 13, Theme.MUTED), BorderLayout.WEST);
            add(number, BorderLayout.EAST);
            add(slider, BorderLayout.SOUTH);
            slider.addChangeListener(e -> {
                number.setText(format(unit));
                apply.accept((double) slider.getValue() / scale);
                if (!slider.getValueIsAdjusting()) analyseAgain();
            });
        }

        private String format(String unit) {
            return scale == 1 ? slider.getValue() + unit
                    : String.format(Locale.ROOT, "%.1f%s", (double) slider.getValue() / scale, unit);
        }

        void reset() {
            slider.setValue(initial);
        }
    }

    /** One pothole in the list: colour, severity, size and confidence. */
    private final class DetectionRow extends JComponent implements ListCellRenderer<Detection> {
        private Detection d;
        private int index;
        private boolean selected;

        @Override
        public Component getListCellRendererComponent(JList<? extends Detection> l, Detection value, int i,
                                                      boolean sel, boolean focus) {
            d = value;
            index = i;
            selected = sel;
            return this;
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = Theme.smooth(g);
            int h = getHeight() - 6, w = getWidth() - 4;
            g2.setColor(selected ? Theme.HOVER : Theme.RAISED);
            g2.fillRoundRect(0, 0, w, h, 10, 10);
            g2.setColor(Theme.color(d.severity()));
            g2.fillOval(12, h / 2 - 5, 10, 10);
            g2.setColor(Theme.TEXT);
            g2.setFont(Theme.font(Font.BOLD, 13));
            FontMetrics fm = g2.getFontMetrics();
            int base = (h + fm.getAscent() - fm.getDescent()) / 2;
            g2.drawString((index + 1) + ".  " + title(d.severity()), 32, base);
            String confidence = Math.round(d.confidence() * 100) + "%";
            g2.drawString(confidence, w - 12 - fm.stringWidth(confidence), base);
            g2.setFont(Theme.font(Font.PLAIN, 12));
            g2.setColor(Theme.MUTED);
            g2.drawString(d.box().width + " × " + d.box().height + " px", 130, base);
            g2.dispose();
        }
    }

    // ---------------------------------------------------------------- input

    private void chooseImage() {
        File f = choose("Open a road photo", IMAGES);
        if (f != null) openImage(f);
    }

    private void chooseVideo() {
        File f = choose("Open a road video", VIDEOS);
        if (f != null) startVideo(f);
    }

    /** The system file window, which looks right on every platform. */
    private File choose(String title, String pattern) {
        FileDialog dialog = new FileDialog(this, title, FileDialog.LOAD);
        dialog.setFile(pattern);
        dialog.setVisible(true);
        return dialog.getFile() == null ? null : new File(dialog.getDirectory(), dialog.getFile());
    }

    private File chooseTarget(String title, String name) {
        FileDialog dialog = new FileDialog(this, title, FileDialog.SAVE);
        dialog.setFile(name);
        dialog.setVisible(true);
        if (dialog.getFile() == null) return null;
        String extension = name.substring(name.lastIndexOf('.'));
        String file = dialog.getFile().contains(".") ? dialog.getFile() : dialog.getFile() + extension;
        return new File(dialog.getDirectory(), file);
    }

    private void open(File f) {
        String name = f.getName().toLowerCase(Locale.ROOT);
        String extension = "*" + name.substring(Math.max(0, name.lastIndexOf('.')));
        if (List.of(IMAGES.split(";")).contains(extension)) openImage(f);
        else if (List.of(VIDEOS.split(";")).contains(extension)) startVideo(f);
        else if (extension.equals("*.onnx")) loadModel(f);
        else error("This file type is not supported: " + f.getName());
    }

    private void openImage(File f) {
        Mat img;
        try {
            // Decoded from memory because OpenCV cannot open paths with accents on Windows.
            img = Imgcodecs.imdecode(new MatOfByte(Files.readAllBytes(f.toPath())), Imgcodecs.IMREAD_COLOR);
        } catch (Exception e) {
            img = new Mat();
        }
        if (img.empty()) error("This picture could not be read: " + f.getName());
        else showPicture(img, f.getName());
    }

    private void loadDemo() {
        showPicture(SampleImageGenerator.generate(960, 640, 3, 42), "Demo road");
    }

    private void showPicture(Mat img, String source) {
        stopVideo();
        currentImage = img;
        currentSource = source;
        list.clearSelection();
        analysePicture();
    }

    private void installDrop(JComponent target) {
        target.setTransferHandler(new TransferHandler() {
            @Override
            public boolean canImport(TransferSupport support) {
                return support.isDataFlavorSupported(DataFlavor.javaFileListFlavor);
            }

            @Override
            public boolean importData(TransferSupport support) {
                try {
                    List<?> files = (List<?>) support.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
                    if (files.isEmpty()) return false;
                    SwingUtilities.invokeLater(() -> open((File) files.get(0)));
                    return true;
                } catch (Exception e) {
                    return false;
                }
            }
        });
    }

    private void installShortcuts(JComponent root) {
        bind(root, KeyStroke.getKeyStroke("ctrl O"), this::chooseImage);
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0), this::togglePlay);
    }

    private static void bind(JComponent root, KeyStroke key, Runnable action) {
        root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(key, key.toString());
        root.getActionMap().put(key.toString(), new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                action.run();
            }
        });
    }

    // ---------------------------------------------------------------- video

    /** @param file video file, or null for the webcam */
    private void startVideo(File file) {
        stopVideo();
        request++; // drop a picture analysis that is still running
        currentImage = null;
        currentSource = file == null ? "Webcam" : file.getName();
        list.clearSelection();
        status.setText("Opening " + currentSource + "...");
        VideoPlayer[] self = new VideoPlayer[1];
        self[0] = new VideoPlayer(file == null ? null : file.getAbsolutePath(), () -> detector, new VideoPlayer.Listener() {
            @Override
            public void onFrame(VideoPlayer.Frame frame) {
                BufferedImage picture = ImageUtils.toBufferedImage(frame.image());
                try {
                    // Waiting keeps frames from piling up when the window is slower than the video.
                    SwingUtilities.invokeAndWait(() -> {
                        if (player == self[0]) showFrame(frame, picture);
                    });
                } catch (Exception e) {
                    self[0].stop();
                }
            }

            @Override
            public void onEnd() {
                SwingUtilities.invokeLater(() -> {
                    if (player != self[0]) return;
                    playButton.setPlaying(false);
                    status.setText(currentSource + "  ·  finished, press play to watch it again");
                });
            }

            @Override
            public void onError(String message) {
                SwingUtilities.invokeLater(() -> {
                    if (player != self[0]) return;
                    stopVideo();
                    status.setText("Ready");
                    error(message);
                });
            }
        });
        player = self[0];
        videoLength = 0;
        playButton.setPlaying(true);
        transport.setVisible(true);
        timeline.setEnabled(file != null);
        time.setText(file == null ? "Live" : "0:00");
        player.start();
    }

    private void showFrame(VideoPlayer.Frame f, BufferedImage picture) {
        currentImage = f.image();
        currentDetections = f.detections();
        videoLength = f.length();
        view.highlight(-1);
        view.show(picture, f.detections(), f.ids(), detector.name() + "  ·  " + f.detectMs() + " ms");
        showResults(f.unique(), f.unique().size() == 1 ? "pothole so far" : "potholes so far");
        if (!player.isPaused()) status.setText(currentSource + "  ·  each pothole is counted once");
        if (f.length() > 0) {
            if (!timeline.getValueIsAdjusting()) {
                updatingTimeline = true;
                timeline.setValue((int) Math.round(f.position() / f.length() * 1000));
                updatingTimeline = false;
                time.setText(clock(f.position()) + " / " + clock(f.length()));
            }
        }
    }

    private void togglePlay() {
        if (player == null) return;
        boolean pause = !player.isPaused();
        if (!pause && videoLength > 0 && timeline.getValue() >= 995) player.seek(0); // replay
        player.setPaused(pause);
        playButton.setPlaying(!pause);
    }

    private void stopVideo() {
        if (player != null) player.stop();
        player = null;
        transport.setVisible(false);
    }

    private static String clock(double seconds) {
        int s = (int) Math.round(seconds);
        return s / 60 + ":" + String.format("%02d", s % 60);
    }

    // ---------------------------------------------------------------- detection

    private void analyseAgain() {
        if (player != null) player.refresh();
        else analysePicture();
    }

    private void analysePicture() {
        if (currentImage == null) return;
        Mat img = currentImage;
        Detector d = detector;
        int id = ++request;
        status.setText("Analysing " + currentSource + "...");
        worker.execute(() -> {
            try {
                long t0 = System.nanoTime();
                List<Detection> found = d.detect(img);
                long ms = (System.nanoTime() - t0) / 1_000_000;
                BufferedImage picture = ImageUtils.toBufferedImage(img);
                SwingUtilities.invokeLater(() -> {
                    if (id != request || player != null) return;
                    currentDetections = found;
                    view.highlight(-1);
                    view.show(picture, found, List.of(), d.name() + "  ·  " + ms + " ms");
                    showResults(found, found.size() == 1 ? "pothole" : "potholes");
                    status.setText(currentSource + "  ·  " + img.cols() + " × " + img.rows());
                });
            } catch (Exception e) {
                SwingUtilities.invokeLater(() -> error("Detection failed: " + e.getMessage()));
            }
        });
    }

    private void showResults(List<Detection> potholes, String caption) {
        if (!potholes.equals(report) || listModel.size() != potholes.size()) {
            listModel.clear();
            listModel.addAll(potholes);
        }
        report = potholes;
        total.setText(String.valueOf(potholes.size()));
        totalCaption.setText(caption);
        counts.forEach((severity, label) ->
                label.setText(String.valueOf(potholes.stream().filter(p -> p.severity() == severity).count())));
    }

    private void use(Detector d) {
        detector = d;
        classicalButton.setOn(d == classical);
        yoloButton.setOn(d == yolo);
        darkness.slider.setEnabled(d == classical); // only used by the classical pipeline
        minSize.slider.setEnabled(d == classical);
        minConfidence.slider.setValue((int) Math.round(d.suggestedConfidence() * 100));
        analyseAgain();
    }

    private void useYolo() {
        if (yolo != null && detector != yolo) {
            use(yolo);
            return;
        }
        File f = choose("Open a trained YOLO model", "*.onnx"); // first use, or change the model
        if (f != null) loadModel(f);
    }

    private void loadModel(File f) {
        try {
            yolo = new YoloPotholeDetector(f.toPath(), config);
            yoloButton.setToolTipText(f.getName() + ". Click again to load another model.");
            use(yolo);
        } catch (Exception e) {
            error("This model could not be loaded. Export it with the notebook in the training folder.\n" + e.getMessage());
        }
    }

    private void resetSettings() {
        for (Setting s : new Setting[]{roadTop, darkness, minSize}) s.reset();
        minConfidence.slider.setValue((int) Math.round(detector.suggestedConfidence() * 100));
    }

    // ---------------------------------------------------------------- export

    private void exportCsv() {
        if (currentImage == null) {
            status.setText("Open a photo or video first");
            return;
        }
        List<Detection> rows = report;
        File f = chooseTarget("Save the report", "potholes_report.csv");
        if (f == null) return;
        try {
            ReportExporter.toCsv(currentSource, rows, f.toPath());
            status.setText("Report saved: " + f);
        } catch (Exception e) {
            error("The report could not be saved: " + e.getMessage());
        }
    }

    private void savePicture() {
        if (currentImage == null) {
            status.setText("Open a photo or video first");
            return;
        }
        Mat annotated = detector.annotate(currentImage, currentDetections);
        File f = chooseTarget("Save the picture", "annotated.png");
        if (f == null) return;
        try {
            MatOfByte bytes = new MatOfByte();
            String name = f.getName().toLowerCase(Locale.ROOT);
            Imgcodecs.imencode(name.endsWith(".jpg") || name.endsWith(".jpeg") ? ".jpg" : ".png", annotated, bytes);
            Files.write(f.toPath(), bytes.toArray());
            status.setText("Picture saved: " + f);
        } catch (Exception e) {
            error("The picture could not be saved: " + e.getMessage());
        }
    }

    // ---------------------------------------------------------------- helpers

    private void error(String message) {
        JOptionPane.showMessageDialog(this, message, "Pothole Detector", JOptionPane.WARNING_MESSAGE);
    }

    private static String title(Severity s) {
        return switch (s) {
            case HIGH -> "High";
            case MEDIUM -> "Medium";
            case LOW -> "Low";
        };
    }

    private static Image icon() {
        BufferedImage img = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = Theme.smooth(img.getGraphics());
        g.setColor(Theme.ACCENT);
        g.fillRoundRect(2, 2, 60, 60, 16, 16);
        g.setColor(Theme.ON_ACCENT);
        g.fillOval(10, 22, 44, 24);
        g.dispose();
        return img;
    }
}
