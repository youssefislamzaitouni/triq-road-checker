package ma.emsi.triq.web;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** The reports, photos and votes in the database. */
final class HazardStore {

    /** A report as one person sees it. */
    record Seen(Hazard hazard, boolean mine, boolean voted) {
    }

    private static final String SELECT = """
            SELECT h.*, p.hazard_id AS photo, v.user_id AS voter FROM hazards h
            LEFT JOIN photos p ON p.hazard_id = h.id
            LEFT JOIN votes v ON v.hazard_id = h.id AND v.user_id = ?
            """;
    private static final int MAX_NOTE = 200;

    private final Database db;

    HazardStore(Database db) {
        this.db = db;
    }

    /** @param user who is looking, or 0 when nobody is signed in */
    List<Seen> active(long user) {
        Instant now = Instant.now();
        long oldest = now.minus(Hazard.Type.LONGEST).toEpochMilli();
        return db.run(c -> {
            try (PreparedStatement s = c.prepareStatement(SELECT + "WHERE h.last_seen > ? AND h.gone < 2 + h.confirmations ORDER BY h.id")) {
                s.setLong(1, user);
                s.setLong(2, oldest);
                List<Seen> found = new ArrayList<>();
                ResultSet r = s.executeQuery();
                while (r.next()) {
                    Seen seen = read(r, user);
                    if (seen.hazard.active(now)) found.add(seen);
                }
                return found;
            }
        });
    }

    /** @param photo a JPEG, or null */
    Seen add(long user, Hazard.Type type, double lat, double lon, int level, String note, Instant created, byte[] photo) {
        String clean = note.replaceAll("[\\s\\p{Cntrl}]+", " ").strip();
        if (clean.length() > MAX_NOTE) clean = clean.substring(0, MAX_NOTE);
        String text = clean;
        return db.run(c -> {
            long id;
            try (PreparedStatement s = c.prepareStatement("""
                    INSERT INTO hazards (user_id, type, lat, lon, level, note, created, last_seen, confirmations, gone)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0, 0)""", new String[]{"id"})) {
                s.setLong(1, user);
                s.setString(2, type.name());
                s.setDouble(3, lat);
                s.setDouble(4, lon);
                s.setInt(5, level);
                s.setString(6, text);
                s.setLong(7, created.toEpochMilli());
                s.setLong(8, created.toEpochMilli());
                s.executeUpdate();
                id = Database.newId(s);
            }
            if (photo != null) {
                try (PreparedStatement s = c.prepareStatement("INSERT INTO photos (hazard_id, jpeg) VALUES (?, ?)")) {
                    s.setLong(1, id);
                    s.setBytes(2, photo);
                    s.executeUpdate();
                }
            }
            return find(c, id, user);
        });
    }

    /** One vote per person, and none on your own report. */
    Seen vote(long user, long id, boolean stillThere) {
        return db.run(c -> {
            Seen seen = find(c, id, user);
            if (seen == null) throw new BadRequest(404, "This report no longer exists.");
            if (seen.mine) throw new BadRequest("This is your own report. You can remove it instead.");
            try (PreparedStatement s = c.prepareStatement("INSERT INTO votes (hazard_id, user_id) VALUES (?, ?)")) {
                s.setLong(1, id);
                s.setLong(2, user);
                s.executeUpdate();
            } catch (SQLException e) {
                if (Database.duplicate(e)) throw new BadRequest(409, "You already answered for this report.");
                throw e;
            }
            try (PreparedStatement s = c.prepareStatement(stillThere
                    ? "UPDATE hazards SET confirmations = confirmations + 1, last_seen = ? WHERE id = ?"
                    : "UPDATE hazards SET gone = gone + 1 WHERE id = ?")) {
                if (stillThere) s.setLong(1, System.currentTimeMillis());
                s.setLong(stillThere ? 2 : 1, id);
                s.executeUpdate();
            }
            return find(c, id, user);
        });
    }

    /** People can only remove their own reports. */
    void remove(long user, long id) {
        int removed = db.run(c -> {
            try (PreparedStatement s = c.prepareStatement("DELETE FROM hazards WHERE id = ? AND user_id = ?")) {
                s.setLong(1, id);
                s.setLong(2, user);
                return s.executeUpdate();
            }
        });
        if (removed == 0) throw new BadRequest(404, "This is not one of your reports.");
    }

    /** @return the JPEG, or null */
    byte[] photo(long id) {
        return db.run(c -> {
            try (PreparedStatement s = c.prepareStatement("SELECT jpeg FROM photos WHERE hazard_id = ?")) {
                s.setLong(1, id);
                ResultSet r = s.executeQuery();
                return r.next() ? r.getBytes(1) : null;
            }
        });
    }

    private static Seen find(Connection c, long id, long user) throws SQLException {
        try (PreparedStatement s = c.prepareStatement(SELECT + "WHERE h.id = ?")) {
            s.setLong(1, user);
            s.setLong(2, id);
            ResultSet r = s.executeQuery();
            return r.next() ? read(r, user) : null;
        }
    }

    private static Seen read(ResultSet r, long user) throws SQLException {
        long owner = r.getLong("user_id"); // 0 when the account was deleted
        boolean photo = r.getLong("photo") != 0, voted = r.getLong("voter") != 0;
        Hazard h = new Hazard(r.getLong("id"), Hazard.Type.valueOf(r.getString("type")), r.getDouble("lat"), r.getDouble("lon"),
                r.getInt("level"), r.getString("note"), Instant.ofEpochMilli(r.getLong("created")),
                Instant.ofEpochMilli(r.getLong("last_seen")), r.getInt("confirmations"), r.getInt("gone"), photo, false);
        return new Seen(h, user != 0 && owner == user, voted);
    }
}
