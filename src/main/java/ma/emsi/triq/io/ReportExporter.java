package ma.emsi.triq.io;

import ma.emsi.triq.core.Detection;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** Exports detections to CSV (later: database, GPS coordinates, map dashboard). */
public final class ReportExporter {

    private ReportExporter() {
    }

    public static void toCsv(String source, List<Detection> detections, Path csv) throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add("timestamp,source,x,y,width,height,area_px,area_ratio,confidence,severity");
        String now = LocalDateTime.now().toString();
        for (Detection d : detections) {
            lines.add(String.format(java.util.Locale.ROOT, "%s,%s,%d,%d,%d,%d,%.0f,%.4f,%.3f,%s",
                    now, source.replace(',', '_'), d.box().x, d.box().y, d.box().width, d.box().height,
                    d.area(), d.areaRatio(), d.confidence(), d.severity()));
        }
        Files.write(csv, lines);
    }
}
