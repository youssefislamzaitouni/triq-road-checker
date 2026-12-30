package ma.emsi.triq.web;

import ma.emsi.triq.web.Hazard.Type;
import ma.emsi.triq.web.RouteChecker.Point;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Invented reports for a demonstration. Only the visitor who asked sees them, and they are never saved. */
final class Samples {

    private static final int MAX_VISITORS = 500;

    private final Map<String, List<Hazard>> byVisitor = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, List<Hazard>> eldest) {
            return size() > MAX_VISITORS;
        }
    };

    synchronized List<Hazard> of(String visitor) {
        return byVisitor.getOrDefault(visitor, List.of());
    }

    synchronized void remove(String visitor) {
        byVisitor.remove(visitor);
    }

    void show(String visitor, List<List<Point>> routes) {
        if (visitor.isEmpty()) throw new BadRequest("Reload the page and try again.");
        if (routes.isEmpty()) throw new BadRequest("Choose a trip first");
        Instant now = Instant.now();
        List<Hazard> list = new ArrayList<>();
        List<Point> first = routes.get(0);
        add(list, first, 0.18, Type.POTHOLE, 2, "Right lane", now.minus(Duration.ofDays(3)));
        add(list, first, 0.34, Type.POTHOLE, 3, "Deep, hard to see at night", now.minus(Duration.ofDays(9)));
        add(list, first, 0.52, Type.ACCIDENT, 3, "Two cars, one lane closed", now.minus(Duration.ofMinutes(14)));
        add(list, first, 0.71, Type.ROADWORK, 2, "Road narrows", now.minus(Duration.ofDays(1)));
        add(list, first, 0.86, Type.POTHOLE, 1, "", now.minus(Duration.ofDays(20)));
        for (List<Point> other : routes.subList(1, routes.size())) {
            add(list, other, 0.45, Type.POTHOLE, 1, "", now.minus(Duration.ofDays(5)));
        }
        synchronized (this) {
            byVisitor.put(visitor, List.copyOf(list));
        }
    }

    /** Negative numbers, so an example can never be mistaken for a report in the database. */
    private static void add(List<Hazard> list, List<Point> route, double at, Type type, int level, String note, Instant created) {
        Point p = RouteChecker.along(route, at);
        list.add(new Hazard(-1 - list.size(), type, p.lat(), p.lon(), level, note, created, created, 0, 0, false, true));
    }
}
