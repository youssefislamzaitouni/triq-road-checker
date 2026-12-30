package ma.emsi.triq.web;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Finds which reports are on a route, and how far from the start. */
public final class RouteChecker {

    /** GPS positions and map lines are both a few metres off, so "on the road" needs some room. */
    static final double MAX_METRES = 35;
    private static final double METRES_PER_DEGREE = 111_320;

    public record Point(double lat, double lon) {
    }

    /** @param atMetres distance driven from the start of the route */
    public record Hit(Hazard hazard, double atMetres) {
    }

    private RouteChecker() {
    }

    /** @return the reports on this route, in driving order */
    public static List<Hit> check(List<Point> route, List<Hazard> hazards) {
        List<Hit> hits = new ArrayList<>();
        for (Hazard h : hazards) {
            double best = MAX_METRES, at = -1, driven = 0;
            double kx = METRES_PER_DEGREE * Math.cos(Math.toRadians(h.lat())); // metres per degree of longitude here
            for (int i = 1; i < route.size(); i++) {
                Point a = route.get(i - 1), b = route.get(i);
                // Flat coordinates in metres, with the report at the origin.
                double ax = (a.lon() - h.lon()) * kx, ay = (a.lat() - h.lat()) * METRES_PER_DEGREE;
                double dx = (b.lon() - a.lon()) * kx, dy = (b.lat() - a.lat()) * METRES_PER_DEGREE;
                double length = Math.hypot(dx, dy);
                double t = length == 0 ? 0 : Math.max(0, Math.min(1, -(ax * dx + ay * dy) / (length * length)));
                double distance = Math.hypot(ax + t * dx, ay + t * dy);
                if (distance < best) {
                    best = distance;
                    at = driven + t * length;
                }
                driven += length;
            }
            if (at >= 0) hits.add(new Hit(h, at));
        }
        hits.sort(Comparator.comparingDouble(Hit::atMetres));
        return hits;
    }

    /** Estimated minutes lost to the reports on a route. */
    public static double cost(List<Hit> hits) {
        return hits.stream().mapToDouble(h -> h.hazard().type().cost(h.hazard().level())).sum();
    }

    /** The point at a fraction (0 to 1) of the route's length. */
    static Point along(List<Point> route, double fraction) {
        double total = 0;
        for (int i = 1; i < route.size(); i++) total += metres(route.get(i - 1), route.get(i));
        double left = total * fraction;
        for (int i = 1; i < route.size(); i++) {
            Point a = route.get(i - 1), b = route.get(i);
            double d = metres(a, b);
            if (d >= left && d > 0) {
                double t = left / d;
                return new Point(a.lat() + t * (b.lat() - a.lat()), a.lon() + t * (b.lon() - a.lon()));
            }
            left -= d;
        }
        return route.get(route.size() - 1);
    }

    private static double metres(Point a, Point b) {
        double kx = METRES_PER_DEGREE * Math.cos(Math.toRadians(a.lat()));
        return Math.hypot((b.lon() - a.lon()) * kx, (b.lat() - a.lat()) * METRES_PER_DEGREE);
    }
}
