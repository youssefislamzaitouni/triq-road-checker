package ma.emsi.triq.web;

import ma.emsi.triq.web.Hazard.Type;
import ma.emsi.triq.web.RouteChecker.Point;
import nu.pattern.OpenCV;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.*;

class WebTest {

    // 0.01 degrees of latitude is about 1113 m
    private static final List<Point> NORTH = List.of(new Point(33.50, -7.60), new Point(33.51, -7.60), new Point(33.52, -7.60));

    private Database db;
    private long ali, sara;

    @BeforeAll
    static void loadOpenCv() {
        OpenCV.loadLocally();
    }

    /** Set TRIQ_TEST_DB to the address of an empty PostgreSQL database to run the same tests on it. */
    @BeforeEach
    void openDatabase() {
        String postgres = System.getenv("TRIQ_TEST_DB");
        db = postgres == null ? Database.memory("test" + System.nanoTime()) : Database.postgres(postgres);
        ali = person();
        sara = person();
    }

    @AfterEach
    void closeDatabase() {
        db.close();
    }

    private static String name() {
        return "u" + Long.toString(ThreadLocalRandom.current().nextLong(Long.MAX_VALUE), 36);
    }

    private long person() {
        Accounts accounts = new Accounts(db);
        return accounts.user(accounts.register(name(), "correct horse")).id();
    }

    /** Only the reports of these tests, so a database that was used before works too. */
    private List<Hazard> active(HazardStore store) {
        return store.active(ali).stream().filter(HazardStore.Seen::mine).map(HazardStore.Seen::hazard).toList();
    }

    @Test
    void findsHazardsOnTheRouteInDrivingOrder() {
        HazardStore store = new HazardStore(db);
        store.add(ali, Type.POTHOLE, 33.515, -7.6001, 2, "far", Instant.now(), null);   // 9 m aside
        store.add(ali, Type.ACCIDENT, 33.505, -7.6000, 3, "near", Instant.now(), null);
        store.add(ali, Type.FLOOD, 33.505, -7.6100, 3, "other street", Instant.now(), null); // 930 m aside
        var hits = RouteChecker.check(NORTH, active(store));
        assertEquals(List.of("near", "far"), hits.stream().map(h -> h.hazard().note()).toList());
        assertEquals(557, hits.get(0).atMetres(), 5);
        assertEquals(1670, hits.get(1).atMetres(), 5);
        assertEquals(16, RouteChecker.cost(hits), 1e-9);
    }

    @Test
    void oldAccidentsDisappearButPotholesStay() {
        HazardStore store = new HazardStore(db);
        Instant yesterday = Instant.now().minus(Duration.ofDays(1));
        store.add(ali, Type.ACCIDENT, 33.5, -7.6, 3, "", yesterday, null);
        store.add(ali, Type.POTHOLE, 33.5, -7.6, 3, "", yesterday, null);
        assertEquals(List.of(Type.POTHOLE), active(store).stream().map(Hazard::type).toList());
    }

    @Test
    void everyoneHasOneVoteAndEnoughVotesRemoveAReport() {
        HazardStore store = new HazardStore(db);
        long id = store.add(ali, Type.POTHOLE, 33.5, -7.6, 1, "tab\tand\nline", Instant.now(), new byte[]{1, 2}).hazard().id();
        assertEquals("tab and line", active(store).get(0).note());
        assertArrayEquals(new byte[]{1, 2}, store.photo(id));
        assertThrows(BadRequest.class, () -> store.vote(ali, id, true), "own report");
        store.vote(sara, id, false);
        assertThrows(BadRequest.class, () -> store.vote(sara, id, false), "second vote");
        assertEquals(1, active(store).get(0).gone());
        store.vote(person(), id, false);
        assertEquals(0, active(store).size());
    }

    @Test
    void onlyTheOwnerRemovesAReportAndItOutlivesTheAccount() {
        HazardStore store = new HazardStore(db);
        long first = store.add(ali, Type.POTHOLE, 33.5, -7.6, 1, "", Instant.now(), new byte[]{1}).hazard().id();
        assertThrows(BadRequest.class, () -> store.remove(sara, first));
        store.remove(ali, first);
        assertNull(store.photo(first));
        long second = store.add(ali, Type.POTHOLE, 33.5, -7.6, 1, "", Instant.now(), null).hazard().id();
        new Accounts(db).delete(ali);
        var left = store.active(0).stream().filter(s -> s.hazard().id() == second).toList();
        assertEquals(1, left.size());
        assertFalse(left.get(0).mine());
    }

    @Test
    void accountsNeedTheRightPassword() {
        Accounts accounts = new Accounts(db);
        String name = name();
        String key = accounts.register(name, "correct horse");
        assertEquals(name, accounts.user(key).name());
        assertEquals(409, assertThrows(BadRequest.class, () -> accounts.register(name.toUpperCase(), "another password")).status);
        assertThrows(BadRequest.class, () -> accounts.register(name(), "short"));
        assertEquals(name, accounts.user(accounts.login(name, "correct horse")).name());
        accounts.logout(key);
        assertNull(accounts.user(key));
        for (int i = 0; i < 10; i++)
            assertEquals(401, assertThrows(BadRequest.class, () -> accounts.login(name, "wrong")).status);
        assertEquals(429, assertThrows(BadRequest.class, () -> accounts.login(name, "correct horse")).status);
    }

    @Test
    void localReportsSurviveARestart(@TempDir Path dir) {
        try (Database first = Database.local(dir)) {
            Accounts accounts = new Accounts(first);
            long user = accounts.user(accounts.register("driver", "correct horse")).id();
            new HazardStore(first).add(user, Type.POTHOLE, 33.5, -7.6, 1, "kept", Instant.now(), null);
        }
        try (Database again = Database.local(dir)) {
            assertEquals("kept", new HazardStore(again).active(0).get(0).hazard().note());
            assertNotNull(new Accounts(again).login("driver", "correct horse"));
        }
    }

    @Test
    void serverNeedsASignInAndRefusesOtherWebsites() throws Exception {
        WebServer server = new WebServer(db, 0, false);
        server.start();
        try (HttpClient client = HttpClient.newHttpClient()) {
            String api = server.url() + "api/";
            // A place of its own for every run, in the middle of the sea.
            double lat = -40 - ThreadLocalRandom.current().nextDouble(10);
            String report = "hazards?type=ACCIDENT&lat=" + (lat + 0.005) + "&lon=-7.6&level=2&note=%22hi%22";
            assertEquals(401, send(client, "POST", api + report, "").statusCode());
            var registered = send(client, "POST", api + "register", "name=" + name() + "&password=correct+horse");
            assertEquals(200, registered.statusCode());
            String set = registered.headers().firstValue("Set-Cookie").orElseThrow();
            assertTrue(set.contains("HttpOnly") && set.contains("SameSite=Lax"), set);
            String cookie = set.substring(0, set.indexOf(';'));
            assertEquals(201, send(client, "POST", api + report, "", "Cookie", cookie).statusCode());
            assertEquals(403, send(client, "POST", api + report, "", "Origin", "http://evil.example", "Cookie", cookie).statusCode());
            assertEquals(400, send(client, "POST", api + "hazards?type=ACCIDENT&lat=x&lon=1", "", "Cookie", cookie).statusCode());
            assertEquals(400, send(client, "POST", api + "hazards?type=POTHOLE&lat=1&lon=1", "not a photo", "Cookie", cookie).statusCode());

            String route = lat + ",-7.60 " + (lat + 0.02) + ",-7.60";
            String checked = send(client, "POST", api + "check", route).body();
            assertTrue(checked.contains("\"cost\":8.0") && checked.contains("\\\"hi\\\"") && checked.contains("\"mine\":false"), checked);
            assertTrue(send(client, "POST", api + "check", route, "Cookie", cookie).body().contains("\"mine\":true"));

            // Example reports are only for the visitor who asked for them.
            String mine = send(client, "POST", api + "samples", route, "X-Triq-Visitor", "visitor-1", "Cookie", cookie).body();
            assertTrue(mine.contains("\"sample\":true"), mine);
            assertFalse(send(client, "GET", api + "hazards", "").body().contains("\"sample\":true"));

            assertEquals(404, send(client, "GET", server.url() + "photos/..%2Ftriq.mv.db", "", "Cookie", cookie).statusCode());
            assertEquals(200, send(client, "POST", api + "logout", "", "Cookie", cookie).statusCode());
            assertEquals("{\"name\":null}", send(client, "GET", api + "me", "", "Cookie", cookie).body());
        } finally {
            server.stop();
        }
    }

    private static HttpResponse<String> send(HttpClient client, String method, String url, String body, String... headers) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url)).method(method, HttpRequest.BodyPublishers.ofString(body));
        if (headers.length > 0) request.headers(headers);
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
