package org.hkvc.donate;

import com.sun.net.httpserver.HttpExchange;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import org.bouncycastle.crypto.generators.SCrypt;

final class Auth {
  final Store store;
  final String adminEmail;
  final String origin;
  final Map<String, long[]> attempts = new HashMap<>();

  Auth(Store store, String email, String password, String origin) throws Exception {
    this.store = store;
    adminEmail = email.trim().toLowerCase(Locale.ROOT);
    this.origin = origin;
    if (!adminEmail.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+"))
      throw new IllegalArgumentException("Configure ADMIN_EMAIL");
    if (store.one("SELECT id FROM accounts WHERE role='admin'") == null) {
      if (password.length() < 12 || password.startsWith("replace-"))
        throw new IllegalArgumentException(
            "Configure INITIAL_ADMIN_PASSWORD with at least 12 characters");
      store.update(
          "INSERT INTO accounts (id,email,password_hash,role) VALUES (?,?,?,'admin')",
          UUID.randomUUID().toString(),
          adminEmail,
          hash(password));
    }
  }

  static byte[] random(int size) {
    byte[] b = new byte[size];
    new SecureRandom().nextBytes(b);
    return b;
  }

  /**
   * One-off operator bootstrap, restricted to the three fictional upload-test donors. Only hashes
   * travel through deployment configuration; plaintext passwords are never logged.
   */
  void bootstrapTestDonors(Application app) throws Exception {
    String input = System.getenv().getOrDefault("HKICF_TEST_DONOR_LOGIN_HASHES", "");
    if (input.isBlank()) return;
    var entries = Application.list(Application.JSON.readValue(input, List.class));
    for (Object raw : entries) {
      var item = Application.object(raw);
      String email = Application.string(item, "email"),
          passwordHash = Application.string(item, "passwordHash");
      Validation.require(
          email.matches("hkicf-test-[abc]@example\\.com")
              && passwordHash.matches("[a-f0-9]{32}:[a-f0-9]{128}"),
          "Invalid test login bootstrap");
      String marker = "test-donor-login-v1:" + email + ":" + digest(passwordHash);
      if (store.one("SELECT name FROM runtime_migrations WHERE name=?", marker) != null) continue;
      var donor = store.one("SELECT id FROM donors WHERE email=?", email);
      if (donor == null && item.get("createIfMissing") instanceof Map) {
        var seed = Application.object(item.get("createIfMissing"));
        var values =
            List.of(
                Application.string(seed, "name"),
                Application.string(seed, "phone"),
                email,
                Application.string(seed, "address"),
                Application.string(seed, "total"),
                "2026-11-22");
        String csv =
            "姓名,電話,郵箱,個人地址,捐款總額（HKD）,最新捐款日期\n"
                + values.stream()
                    .map(v -> "\"" + v.replace("\"", "\"\"") + "\"")
                    .collect(java.util.stream.Collectors.joining(","));
        new DonorImport(app).run(Application.map("csv", csv), true);
        donor = store.one("SELECT id FROM donors WHERE email=?", email);
      }
      if (donor == null) continue;
      String donorId = (String) donor.get("id");
      var old = store.one("SELECT id FROM accounts WHERE donor_id=?", donor.get("id"));
      String accountId = old == null ? UUID.randomUUID().toString() : (String) old.get("id");
      store.transaction(
          () -> {
            store.update(
                "INSERT INTO accounts (id,email,password_hash,role,donor_id) VALUES"
                    + " (?,?,?,'donor',?) ON CONFLICT(donor_id) DO UPDATE SET"
                    + " email=excluded.email,password_hash=excluded.password_hash",
                accountId,
                email,
                passwordHash,
                donorId);
            store.update("DELETE FROM sessions WHERE account_id=?", accountId);
            store.update("UPDATE donors SET user_id=? WHERE id=?", accountId, donorId);
            store.update("INSERT INTO runtime_migrations VALUES (?,?)", marker, Store.now());
            return null;
          });
    }
  }

  static String digest(String token) throws Exception {
    return HexFormat.of()
        .formatHex(
            MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
  }

  static String hash(String password) {
    String salt = HexFormat.of().formatHex(random(16));
    return salt
        + ":"
        + HexFormat.of()
            .formatHex(
                SCrypt.generate(
                    password.getBytes(StandardCharsets.UTF_8),
                    salt.getBytes(StandardCharsets.UTF_8),
                    16384,
                    8,
                    1,
                    64));
  }

  static boolean check(String password, String hash) {
    try {
      String[] parts = hash.split(":");
      return MessageDigest.isEqual(
          HexFormat.of().parseHex(parts[1]),
          SCrypt.generate(
              password.getBytes(StandardCharsets.UTF_8),
              parts[0].getBytes(StandardCharsets.UTF_8),
              16384,
              8,
              1,
              64));
    } catch (Exception e) {
      return false;
    }
  }

  String tab(HttpExchange e) {
    String value = e.getRequestHeaders().getFirst("X-Session-Tab");
    if (value == null) value = Application.params(e).get("sessionTab");
    if (value == null) {
      String ref = e.getRequestHeaders().getFirst("Referer");
      if (ref != null && !origin.isBlank() && ref.startsWith(origin + "/"))
        try {
          String query = java.net.URI.create(ref).getRawQuery();
          if (query != null)
            for (String part : query.split("&"))
              if (part.startsWith("sessionTab=")) {
                value = java.net.URLDecoder.decode(part.substring(11), StandardCharsets.UTF_8);
                break;
              }
        } catch (Exception ignored) {
        }
    }
    if (value != null && !value.matches("[0-9a-f-]{36}"))
      throw new Application.Failure(400, "Invalid tab session");
    return value;
  }

  String cookieName(HttpExchange e) {
    String tab = tab(e);
    return tab == null ? "donate_session" : "donate_session_" + tab.replace("-", "");
  }

  String token(HttpExchange e) {
    String name = cookieName(e), cookie = e.getRequestHeaders().getFirst("Cookie");
    if (cookie != null)
      for (String piece : cookie.split(";")) {
        String[] parts = piece.trim().split("=", 2);
        if (parts.length == 2 && parts[0].equals(name) && parts[1].matches("[a-f0-9]{64}"))
          return parts[1];
      }
    return null;
  }

  Map<String, Object> user(HttpExchange e) throws Exception {
    String token = token(e);
    return token == null
        ? null
        : store.one(
            "SELECT a.id,a.role,a.donor_id,CASE WHEN a.role='admin' THEN a.email ELSE d.email END"
                + " AS email FROM sessions s JOIN accounts a ON a.id=s.account_id LEFT JOIN donors"
                + " d ON d.id=a.donor_id WHERE s.token_hash=? AND s.expires_at>? AND"
                + " (a.role='admin' OR d.id IS NOT NULL)",
            digest(token),
            System.currentTimeMillis());
  }

  boolean admin(Map<String, Object> user) {
    return user != null && "admin".equals(user.get("role"));
  }

  void sameOrigin(HttpExchange e) {
    String expected =
        origin.isBlank() ? "http://" + e.getRequestHeaders().getFirst("Host") : origin;
    if (!expected.equals(e.getRequestHeaders().getFirst("Origin")))
      throw new Application.Failure(403, "Invalid origin");
  }

  Map<String, Object> login(HttpExchange e, Map<String, Object> body) throws Exception {
    sameOrigin(e);
    String ip = e.getRemoteAddress().getAddress().getHostAddress();
    long now = System.currentTimeMillis();
    long[] attempt = attempts.get(ip);
    if (attempt != null && attempt[1] > now && attempt[0] >= 5)
      throw new Application.Failure(429, "Too many attempts. Try again in 15 minutes.");
    String email = Application.string(body, "email").trim().toLowerCase(Locale.ROOT),
        password = Application.string(body, "password");
    if (password.length() > 256) throw new Application.Failure(401, "Invalid credentials");
    var a =
        store.one(
            "SELECT a.* FROM accounts a LEFT JOIN donors d ON d.id=a.donor_id WHERE (a.role='admin'"
                + " AND a.email=?) OR (a.role='donor' AND d.email=?)",
            email,
            email);
    boolean valid =
        check(
            password,
            a == null ? "0".repeat(32) + ":" + "0".repeat(128) : (String) a.get("password_hash"));
    if (a == null || !valid) {
      attempts.put(
          ip, new long[] {attempt != null && attempt[1] > now ? attempt[0] + 1 : 1, now + 900000});
      if (attempts.size() > 10000) attempts.values().removeIf(v -> v[1] < now);
      throw new Application.Failure(401, "Invalid email or password");
    }
    String portal = Application.string(body, "portal");
    Validation.require(
        portal.isBlank() || List.of("admin", "donor").contains(portal), "Invalid login portal");
    if (!portal.isBlank() && !portal.equals(a.get("role")))
      throw new Application.Failure(
          403,
          portal.equals("admin")
              ? "此為管理員登入入口，請使用管理員帳號；用戶請前往用戶登入。 / Use an administrator account here. Donors should"
                  + " use donor sign in."
              : "此為用戶登入入口，管理員請前往管理員登入。 / This is donor sign in. Administrators should use"
                  + " administrator sign in.");
    attempts.remove(ip);
    String token = HexFormat.of().formatHex(random(32));
    store.update("DELETE FROM sessions WHERE expires_at<=?", now);
    store.update(
        "INSERT INTO sessions VALUES (?,?,?)", digest(token), a.get("id"), now + 7 * 86400000L);
    e.getResponseHeaders()
        .set(
            "Set-Cookie",
            cookieName(e)
                + "="
                + token
                + "; Path=/; HttpOnly; SameSite=Lax; Max-Age=604800"
                + (origin.startsWith("https://") ? "; Secure" : ""));
    return Application.map(
        "user", Application.map("id", a.get("id"), "email", email, "role", a.get("role")));
  }

  Map<String, Object> changePassword(
      HttpExchange e, Map<String, Object> user, Map<String, Object> body) throws Exception {
    sameOrigin(e);
    if (user == null) throw new Application.Failure(401, "Sign in required");
    int minimum = admin(user) ? 12 : 8;
    String current = Application.string(body, "currentPassword"),
        next = Application.string(body, "newPassword"),
        confirmation = Application.string(body, "confirmPassword");
    Validation.require(
        current.length() <= 256
            && next.length() >= minimum
            && next.length() <= 128
            && !next.isBlank(),
        "新密碼須為 " + minimum + " 至 128 個字元 / Use a new password of " + minimum + "–128 characters");
    Validation.require(next.equals(confirmation), "兩次輸入的新密碼不相同 / The new passwords do not match");
    String key = "password:" + user.get("id");
    long now = System.currentTimeMillis();
    var attempt = attempts.get(key);
    if (attempt != null && attempt[1] > now && attempt[0] >= 5)
      throw new Application.Failure(429, "Too many attempts. Try again in 15 minutes.");
    var account = store.one("SELECT password_hash FROM accounts WHERE id=?", user.get("id"));
    if (account == null || !check(current, (String) account.get("password_hash"))) {
      attempts.put(
          key, new long[] {attempt != null && attempt[1] > now ? attempt[0] + 1 : 1, now + 900000});
      throw new Application.Failure(400, "目前密碼不正確 / The current password is incorrect");
    }
    Validation.require(!next.equals(current), "新密碼須與目前密碼不同 / Choose a different new password");
    String passwordHash = hash(next), currentToken = token(e);
    store.transaction(
        () -> {
          store.update(
              "UPDATE accounts SET password_hash=? WHERE id=?", passwordHash, user.get("id"));
          store.update(
              "DELETE FROM sessions WHERE account_id=? AND token_hash<>?",
              user.get("id"),
              digest(currentToken));
          return null;
        });
    attempts.remove(key);
    return Application.map("ok", true);
  }

  Map<String, Object> fork(HttpExchange e, Map<String, Object> user, Map<String, Object> body)
      throws Exception {
    sameOrigin(e);
    String next = Application.string(body, "nextTab");
    if (!next.matches("[0-9a-f-]{36}") || next.equals(tab(e)))
      throw new Application.Failure(400, "Invalid new tab context");
    if (user == null) return Application.map("ok", true);
    String token = HexFormat.of().formatHex(random(32));
    store.update(
        "INSERT INTO sessions VALUES (?,?,?)",
        digest(token),
        user.get("id"),
        System.currentTimeMillis() + 7 * 86400000L);
    e.getResponseHeaders()
        .set(
            "Set-Cookie",
            "donate_session_"
                + next.replace("-", "")
                + "="
                + token
                + "; Path=/; HttpOnly; SameSite=Lax; Max-Age=604800"
                + (origin.startsWith("https://") ? "; Secure" : ""));
    return Application.map("ok", true);
  }

  void logout(HttpExchange e) throws Exception {
    String token = token(e);
    if (token != null) store.update("DELETE FROM sessions WHERE token_hash=?", digest(token));
    e.getResponseHeaders()
        .set(
            "Set-Cookie",
            cookieName(e)
                + "=; Path=/; HttpOnly; SameSite=Lax; Max-Age=0"
                + (origin.startsWith("https://") ? "; Secure" : ""));
  }

  Map<String, Object> provision(Map<String, Object> body) throws Exception {
    var d =
        store.one("SELECT id,email FROM donors WHERE id=?", Application.string(body, "donorId"));
    if (d == null) throw new Application.Failure(404, "Donor not found");
    if (Application.string(d, "email").isBlank())
      throw new Application.Failure(400, "請先補填電郵再開通登入 / Add an email before creating a login");
    if (adminEmail.equals(d.get("email")))
      throw new Application.Failure(409, "Administrator email cannot be used for a donor login");
    var old = store.one("SELECT id FROM accounts WHERE donor_id=?", d.get("id"));
    String id = old == null ? UUID.randomUUID().toString() : (String) old.get("id"),
        password = Base64.getUrlEncoder().withoutPadding().encodeToString(random(18));
    store.transaction(
        () -> {
          store.update(
              "INSERT INTO accounts (id,email,password_hash,role,donor_id) VALUES (?,?,?,'donor',?)"
                  + " ON CONFLICT(donor_id) DO UPDATE SET"
                  + " email=excluded.email,password_hash=excluded.password_hash",
              id,
              d.get("email"),
              hash(password),
              d.get("id"));
          store.update("DELETE FROM sessions WHERE account_id=?", id);
          store.update("UPDATE donors SET user_id=? WHERE id=?", id, d.get("id"));
          return null;
        });
    return Application.map("email", d.get("email"), "password", password);
  }
}
