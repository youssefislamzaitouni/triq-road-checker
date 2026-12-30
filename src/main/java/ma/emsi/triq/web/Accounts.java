package ma.emsi.triq.web;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;

/** Creates accounts and remembers who is signed in. Passwords and sign-in keys are only stored as hashes. */
final class Accounts {

    static final Duration SESSION = Duration.ofDays(30);
    private static final int ROUNDS = 210_000;
    private static final SecureRandom RANDOM = new SecureRandom();
    /** Checked when a name does not exist, so the answer takes as long as for a wrong password. */
    private static final String NOBODY = hash("nobody", new byte[16]);

    record User(long id, String name) {
    }

    private final Database db;
    private final RateLimit wrongPasswords = new RateLimit(10, Duration.ofMinutes(10));
    private final RateLimit newAccounts = new RateLimit(100, Duration.ofHours(1));

    Accounts(Database db) {
        this.db = db;
    }

    /** @return the key that signs the new user in */
    String register(String name, String password) {
        String clean = name.strip();
        if (!clean.matches("[\\p{L}\\p{N}_.-]{3,30}"))
            throw new BadRequest("Choose a name of 3 to 30 letters or numbers, without spaces.");
        if (password.length() < 8) throw new BadRequest("Use a password of at least 8 characters.");
        if (password.length() > 200) throw new BadRequest("This password is too long.");
        if (!newAccounts.allow("all")) throw new BadRequest(429, "Too many new accounts right now. Try again later.");
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        String stored = hash(password, salt);
        long id = db.run(c -> {
            try (PreparedStatement s = c.prepareStatement(
                    "INSERT INTO users (name, name_key, password, created) VALUES (?, ?, ?, ?)", new String[]{"id"})) {
                s.setString(1, clean);
                s.setString(2, key(clean));
                s.setString(3, stored);
                s.setLong(4, System.currentTimeMillis());
                s.executeUpdate();
                return Database.newId(s);
            } catch (SQLException e) {
                if (Database.duplicate(e)) throw new BadRequest(409, "This name is taken. Choose another one.");
                throw e;
            }
        });
        return open(id);
    }

    /** @return the key that signs the user in */
    String login(String name, String password) {
        String key = key(name.strip());
        if (key.length() > 30 || password.length() > 200) throw new BadRequest(401, "Wrong name or password.");
        if (wrongPasswords.full(key)) throw new BadRequest(429, "Too many tries. Wait 10 minutes.");
        record Row(long id, String password) {
        }
        Row row = db.run(c -> {
            try (PreparedStatement s = c.prepareStatement("SELECT id, password FROM users WHERE name_key = ?")) {
                s.setString(1, key);
                ResultSet r = s.executeQuery();
                return r.next() ? new Row(r.getLong(1), r.getString(2)) : null;
            }
        });
        boolean right = matches(password, row == null ? NOBODY : row.password);
        if (row == null || !right) {
            wrongPasswords.allow(key);
            throw new BadRequest(401, "Wrong name or password.");
        }
        return open(row.id);
    }

    private String open(long user) {
        byte[] random = new byte[32];
        RANDOM.nextBytes(random);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        long now = System.currentTimeMillis();
        db.run(c -> {
            try (Statement old = c.createStatement()) {
                old.executeUpdate("DELETE FROM sessions WHERE expires < " + now);
            }
            try (PreparedStatement s = c.prepareStatement("INSERT INTO sessions (token_hash, user_id, expires) VALUES (?, ?, ?)")) {
                s.setString(1, sha256(token));
                s.setLong(2, user);
                s.setLong(3, now + SESSION.toMillis());
                return s.executeUpdate();
            }
        });
        return token;
    }

    /** @return who this key belongs to, or null */
    User user(String token) {
        if (token == null) return null;
        return db.run(c -> {
            try (PreparedStatement s = c.prepareStatement(
                    "SELECT u.id, u.name FROM sessions s JOIN users u ON u.id = s.user_id WHERE s.token_hash = ? AND s.expires > ?")) {
                s.setString(1, sha256(token));
                s.setLong(2, System.currentTimeMillis());
                ResultSet r = s.executeQuery();
                return r.next() ? new User(r.getLong(1), r.getString(2)) : null;
            }
        });
    }

    void logout(String token) {
        if (token == null) return;
        db.run(c -> {
            try (PreparedStatement s = c.prepareStatement("DELETE FROM sessions WHERE token_hash = ?")) {
                s.setString(1, sha256(token));
                return s.executeUpdate();
            }
        });
    }

    /** Removes the account. Its reports stay on the map, without a link to the person. */
    void delete(long user) {
        db.run(c -> {
            try (PreparedStatement s = c.prepareStatement("DELETE FROM users WHERE id = ?")) {
                s.setLong(1, user);
                return s.executeUpdate();
            }
        });
    }

    // ---------------------------------------------------------------- hashes

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    private static String hash(String password, byte[] salt) {
        return ROUNDS + ":" + HexFormat.of().formatHex(salt) + ":" + HexFormat.of().formatHex(derive(password, salt, ROUNDS));
    }

    private static boolean matches(String password, String stored) {
        String[] p = stored.split(":");
        byte[] expected = HexFormat.of().parseHex(p[2]);
        return MessageDigest.isEqual(expected, derive(password, HexFormat.of().parseHex(p[1]), Integer.parseInt(p[0])));
    }

    private static byte[] derive(String password, byte[] salt, int rounds) {
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA512")
                    .generateSecret(new PBEKeySpec(password.toCharArray(), salt, rounds, 256)).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
