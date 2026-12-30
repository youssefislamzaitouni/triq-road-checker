package ma.emsi.triq.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import ma.emsi.triq.core.Detection;
import ma.emsi.triq.core.Detector;
import ma.emsi.triq.core.DetectorConfig;
import ma.emsi.triq.core.PotholeDetector;
import ma.emsi.triq.core.YoloPotholeDetector;
import ma.emsi.triq.web.Accounts.User;
import ma.emsi.triq.web.Hazard.Type;
import ma.emsi.triq.web.HazardStore.Seen;
import ma.emsi.triq.web.RouteChecker.Hit;
import ma.emsi.triq.web.RouteChecker.Point;
import org.opencv.core.CvException;
import org.opencv.core.Mat;
import org.opencv.core.MatOfByte;
import org.opencv.core.MatOfInt;
import org.opencv.core.Size;
import org.opencv.imgcodecs.Imgcodecs;
import org.opencv.imgproc.Imgproc;

import java.io.IOException;
import java.io.InputStream;
import java.net.BindException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

/**
 * Serves the map page and its data. On your own computer nobody else can reach it, see {@code online}.
 *
 * <pre>
 * GET  /api/me                       who is signed in
 * POST /api/register, /api/login     body = name and password, POST /api/logout, DELETE /api/me
 * GET  /api/hazards                  every active report
 * POST /api/hazards?type&lat&lon&level&note   new report, body = optional photo (signed in)
 * POST /api/hazards/{id}/confirm|gone  "still there" / "gone", one vote per person (signed in)
 * DELETE /api/hazards/{id}           removes your own report
 * POST /api/check                    body = one route per line "lat,lon lat,lon ...", returns the reports on each
 * POST /api/photo                    body = photo, returns what the pothole detector sees (signed in)
 * POST /api/samples, DELETE /api/samples   invented reports, only for the visitor who asks
 * </pre>
 */
public final class WebServer {

    private static final int MAX_BODY = 15 * 1024 * 1024;
    private static final Map<String, String> TYPES = Map.of("html", "text/html; charset=utf-8",
            "css", "text/css; charset=utf-8", "js", "text/javascript; charset=utf-8", "svg", "image/svg+xml");

    private static final int MAX_TEXT = 2 * 1024 * 1024;
    private static final String COOKIE = "triq_session";

    private final HazardStore store;
    private final Accounts accounts;
    private final Samples samples = new Samples();
    private final RateLimit reports = new RateLimit(20, Duration.ofHours(1));
    private final RateLimit photoChecks = new RateLimit(40, Duration.ofHours(1));
    private final boolean online;
    private final Detector detector;
    private final HttpServer server;

    /** @param online true on a public server: everyone can reach it, and sign-ins need https */
    public WebServer(Database db, int firstPort, boolean online) throws IOException {
        this.online = online;
        store = new HazardStore(db);
        accounts = new Accounts(db);

        DetectorConfig config = DetectorConfig.defaults();
        config.roadTopRatio = 0; // photos of a pothole are close-ups, there is no sky to skip
        Path model = Path.of("models", "best.onnx");
        detector = Files.isRegularFile(model) ? new YoloPotholeDetector(model, config) : new PotholeDetector(config);
        config.minConfidence = detector.suggestedConfidence();

        server = online ? HttpServer.create(new InetSocketAddress(firstPort), 0) : bind(firstPort);
        server.setExecutor(Executors.newFixedThreadPool(16));
        server.createContext("/", this::handle);
    }

    /** Takes the next port when one is busy, for example when the app is already running. */
    private static HttpServer bind(int firstPort) throws IOException {
        for (int port = firstPort; ; port++) {
            try {
                return HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
            } catch (BindException e) {
                if (firstPort == 0 || port >= firstPort + 10) throw e;
            }
        }
    }

    public void start() {
        server.start();
    }

    public void stop() {
        server.stop(0);
    }

    public String url() {
        return "http://localhost:" + server.getAddress().getPort() + "/";
    }

    // ---------------------------------------------------------------- requests

    private void handle(HttpExchange x) throws IOException {
        try (x) {
            try {
                if (!allowed(x)) {
                    send(x, 403, "text/plain", "Forbidden".getBytes(StandardCharsets.UTF_8));
                    return;
                }
                String path = x.getRequestURI().getPath();
                if (path.startsWith("/api/")) api(x, x.getRequestMethod() + " " + path.substring(5));
                else if (path.startsWith("/photos/")) photo(x, path.substring(8));
                else page(x, path.equals("/") ? "/index.html" : path);
            } catch (BadRequest e) {
                json(x, e.status, "{\"error\":" + Json.quote(e.getMessage()) + "}");
            } catch (NumberFormatException e) {
                json(x, 400, "{\"error\":\"Invalid number\"}");
            } catch (RuntimeException | IOException e) {
                e.printStackTrace();
                if (x.getResponseCode() < 0) json(x, 500, "{\"error\":\"Something went wrong. Please try again.\"}");
            }
        }
    }

    /** Other websites open in the same browser must not be able to use Triq in someone's name. */
    private boolean allowed(HttpExchange x) {
        String host = x.getRequestHeaders().getFirst("Host");
        String origin = x.getRequestHeaders().getFirst("Origin");
        if (host == null) return false;
        if (!online) {
            int port = server.getAddress().getPort();
            if (!host.equals("localhost:" + port) && !host.equals("127.0.0.1:" + port)) return false;
        }
        return origin == null || origin.equals("http://" + host) || origin.equals("https://" + host);
    }

    private void api(HttpExchange x, String call) throws IOException {
        String token = cookie(x);
        User user = accounts.user(token);
        long id = user == null ? 0 : user.id();
        String visitor = visitor(x);
        switch (call) {
            case "GET me" -> json(x, 200, me(user));
            case "POST register", "POST login" -> {
                Map<String, String> form = parameters(new String(body(x, 10_000), StandardCharsets.UTF_8));
                String name = form.getOrDefault("name", ""), password = form.getOrDefault("password", "");
                String key = call.equals("POST login") ? accounts.login(name, password) : accounts.register(name, password);
                setCookie(x, key, Accounts.SESSION.toSeconds());
                json(x, 200, me(accounts.user(key)));
            }
            case "POST logout" -> {
                accounts.logout(token);
                setCookie(x, "", 0);
                json(x, 200, me(null));
            }
            case "DELETE me" -> {
                accounts.delete(signedIn(user).id());
                setCookie(x, "", 0);
                json(x, 200, me(null));
            }
            case "GET hazards" -> json(x, 200, list(visible(id, visitor)));
            case "POST hazards" -> {
                signedIn(user);
                if (!reports.allow(id)) throw new BadRequest(429, "That is a lot of reports. Try again in an hour.");
                json(x, 201, json(report(id, parameters(x.getRequestURI().getRawQuery()), body(x, MAX_BODY))));
            }
            case "POST check" -> json(x, 200, check(routes(body(x, MAX_TEXT)), visible(id, visitor)));
            case "POST photo" -> {
                signedIn(user);
                if (!photoChecks.allow(id)) throw new BadRequest(429, "That is a lot of photos. Try again in an hour.");
                json(x, 200, look(body(x, MAX_BODY)));
            }
            case "POST samples" -> {
                samples.show(visitor, routes(body(x, MAX_TEXT)));
                json(x, 200, list(visible(id, visitor)));
            }
            case "DELETE samples" -> {
                samples.remove(visitor);
                json(x, 200, list(visible(id, visitor)));
            }
            default -> oneReport(x, call, user);
        }
    }

    /** POST hazards/{id}/confirm, POST hazards/{id}/gone and DELETE hazards/{id} */
    private void oneReport(HttpExchange x, String call, User user) throws IOException {
        String[] p = call.split("[ /]");
        boolean vote = p.length == 4 && p[0].equals("POST") && (p[3].equals("confirm") || p[3].equals("gone"));
        boolean remove = p.length == 3 && p[0].equals("DELETE");
        if (!vote && !remove || !p[1].equals("hazards")) throw new BadRequest(404, "Unknown address");
        long person = signedIn(user).id(), id = Long.parseLong(p[2]);
        if (vote) {
            json(x, 200, json(store.vote(person, id, p[3].equals("confirm"))));
        } else {
            store.remove(person, id);
            json(x, 200, "{}");
        }
    }

    private static User signedIn(User user) {
        if (user == null) throw new BadRequest(401, "Sign in first.");
        return user;
    }

    private List<Seen> visible(long user, String visitor) {
        List<Seen> all = new ArrayList<>(store.active(user));
        for (Hazard h : samples.of(visitor)) all.add(new Seen(h, false, false));
        return all;
    }

    private Seen report(long user, Map<String, String> q, byte[] photo) {
        Type type;
        try {
            type = Type.valueOf(q.getOrDefault("type", ""));
        } catch (IllegalArgumentException e) {
            throw new BadRequest("Choose what you want to report");
        }
        Point p = point(q.getOrDefault("lat", "") + "," + q.getOrDefault("lon", ""));
        int level = Integer.parseInt(q.getOrDefault("level", "2"));
        if (level < 1 || level > 3) throw new BadRequest("Invalid level");

        byte[] jpeg = null;
        if (photo.length > 0) {
            Mat img = decode(photo);
            // Encoding again also removes the GPS position and other private data from the photo.
            jpeg = jpeg(type == Type.POTHOLE ? annotated(img) : img);
        }
        return store.add(user, type, p.lat(), p.lon(), level, q.getOrDefault("note", ""), Instant.now(), jpeg);
    }

    /** What the detector sees in a photo, before the report is sent. */
    private String look(byte[] photo) {
        List<Detection> found = detect(decode(photo));
        int level = found.stream().mapToInt(d -> d.severity().ordinal() + 1).max().orElse(0);
        return "{\"potholes\":" + found.size() + ",\"level\":" + level + "}";
    }

    private static String check(List<List<Point>> routes, List<Seen> visible) {
        Map<Long, Seen> byId = visible.stream().collect(Collectors.toMap(s -> s.hazard().id(), s -> s));
        List<Hazard> hazards = visible.stream().map(Seen::hazard).toList();
        return routes.stream().map(route -> {
            List<Hit> hits = RouteChecker.check(route, hazards);
            return "{\"cost\":" + RouteChecker.cost(hits) + ",\"hits\":" + hits.stream()
                    .map(h -> "{\"at\":" + Math.round(h.atMetres()) + ",\"hazard\":" + json(byId.get(h.hazard().id())) + "}")
                    .collect(Collectors.joining(",", "[", "]")) + "}";
        }).collect(Collectors.joining(",", "[", "]"));
    }

    // ---------------------------------------------------------------- photos

    private synchronized List<Detection> detect(Mat img) {
        return detector.detect(img);
    }

    private synchronized Mat annotated(Mat img) {
        return detector.annotate(img, detector.detect(img));
    }

    private static Mat decode(byte[] bytes) {
        Mat img = new Mat();
        try {
            if (bytes.length > 0) img = Imgcodecs.imdecode(new MatOfByte(bytes), Imgcodecs.IMREAD_COLOR);
        } catch (CvException e) {
            // far too many pixels, or a damaged file
        }
        if (img.empty()) throw new BadRequest("This photo could not be read. Use a JPG or PNG file.");
        double s = 960.0 / Math.max(img.cols(), img.rows());
        if (s < 1) Imgproc.resize(img, img, new Size(Math.round(img.cols() * s), Math.round(img.rows() * s)), 0, 0, Imgproc.INTER_AREA);
        return img;
    }

    private static byte[] jpeg(Mat img) {
        MatOfByte out = new MatOfByte();
        Imgcodecs.imencode(".jpg", img, out, new MatOfInt(Imgcodecs.IMWRITE_JPEG_QUALITY, 85));
        return out.toArray();
    }

    private void photo(HttpExchange x, String name) throws IOException {
        byte[] jpeg = name.matches("\\d{1,18}\\.jpg") ? store.photo(Long.parseLong(name.replace(".jpg", ""))) : null;
        if (jpeg != null) send(x, 200, "image/jpeg", jpeg);
        else send(x, 404, "text/plain", new byte[0]);
    }

    // ---------------------------------------------------------------- who is asking

    private static String cookie(HttpExchange x) {
        for (String header : x.getRequestHeaders().getOrDefault("Cookie", List.of()))
            for (String c : header.split(";\\s*"))
                if (c.startsWith(COOKIE + "=") && c.length() > COOKIE.length() + 1) return c.substring(COOKIE.length() + 1);
        return null;
    }

    private void setCookie(HttpExchange x, String value, long seconds) {
        x.getResponseHeaders().set("Set-Cookie", COOKIE + "=" + value + "; Path=/; HttpOnly; SameSite=Lax; Max-Age=" + seconds
                + (online ? "; Secure" : ""));
    }

    /** A random name the page gives itself, only used to show the example reports to the right person. */
    private static String visitor(HttpExchange x) {
        String v = x.getRequestHeaders().getFirst("X-Triq-Visitor");
        return v != null && v.matches("[A-Za-z0-9-]{8,64}") ? v : "";
    }

    private static String me(User user) {
        return "{\"name\":" + (user == null ? "null" : Json.quote(user.name())) + "}";
    }

    // ---------------------------------------------------------------- helpers

    private static void page(HttpExchange x, String path) throws IOException {
        String type = TYPES.get(path.substring(path.lastIndexOf('.') + 1));
        try (InputStream in = type == null || path.contains("..") ? null : WebServer.class.getResourceAsStream("/web" + path)) {
            if (in == null) send(x, 404, "text/plain", "Not found".getBytes(StandardCharsets.UTF_8));
            else send(x, 200, type, in.readAllBytes());
        }
    }

    private static byte[] body(HttpExchange x, int max) throws IOException {
        byte[] b = x.getRequestBody().readNBytes(max + 1);
        if (b.length > max) throw new BadRequest(413, max == MAX_BODY ? "This photo is too large. The limit is 15 MB." : "This is too long.");
        return b;
    }

    private static Map<String, String> parameters(String raw) {
        Map<String, String> q = new HashMap<>();
        if (raw != null) for (String pair : raw.split("&")) {
            int i = pair.indexOf('=');
            try {
                if (i > 0) q.put(pair.substring(0, i), URLDecoder.decode(pair.substring(i + 1), StandardCharsets.UTF_8));
            } catch (IllegalArgumentException e) {
                throw new BadRequest("This could not be read.");
            }
        }
        return q;
    }

    static List<List<Point>> routes(byte[] body) {
        List<List<Point>> routes = new ArrayList<>();
        for (String line : new String(body, StandardCharsets.UTF_8).split("\n")) {
            if (line.isBlank()) continue;
            List<Point> route = new ArrayList<>();
            for (String p : line.trim().split(" ")) route.add(point(p));
            if (route.size() < 2) throw new BadRequest("A route needs at least two points");
            routes.add(route);
        }
        return routes;
    }

    private static Point point(String text) {
        String[] t = text.split(",");
        if (t.length != 2) throw new BadRequest("Choose a place on the map");
        double lat = Double.parseDouble(t[0]), lon = Double.parseDouble(t[1]);
        if (!(Math.abs(lat) <= 90 && Math.abs(lon) <= 180)) throw new BadRequest("This place is not on the map");
        return new Point(lat, lon);
    }

    private static String json(Seen s) {
        return s.hazard().json(s.mine(), s.voted());
    }

    private static String list(List<Seen> hazards) {
        return hazards.stream().map(WebServer::json).collect(Collectors.joining(",", "[", "]"));
    }

    private static void json(HttpExchange x, int status, String text) throws IOException {
        send(x, status, "application/json; charset=utf-8", text.getBytes(StandardCharsets.UTF_8));
    }

    private static void send(HttpExchange x, int status, String type, byte[] body) throws IOException {
        x.getResponseHeaders().set("Content-Type", type);
        x.getResponseHeaders().set("Cache-Control", "no-cache");
        x.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        x.getResponseHeaders().set("X-Frame-Options", "DENY");
        x.getResponseHeaders().set("Referrer-Policy", "strict-origin-when-cross-origin"); // OpenStreetMap wants to know the site
        x.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        if (body.length > 0) x.getResponseBody().write(body);
    }
}
