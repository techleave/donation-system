package org.hkvc.donate;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * Java HTTP/API application. Railway hosts both this JVM and its persistent SQLite/files volume.
 */
public final class Application {
  static final ObjectMapper JSON = new ObjectMapper();
  final Store store;
  final Donations donations;
  final TreeAdoptions treeAdoptions;
  final StRedemptions stRedemptions;
  final Memberships memberships;
  final Concerts concerts;
  final Auth auth;
  final Map<String, Object> defaults;
  final String portal, editor;
  static final int MAX_BODY = 12 * 1024 * 1024;

  public Application() throws Exception {
    store = new Store(System.getenv().getOrDefault("DATA_DIR", "./data"));
    donations = new Donations(store);
    treeAdoptions = new TreeAdoptions(this);
    concerts = new Concerts(this);
    stRedemptions = new StRedemptions(this);
    memberships = new Memberships(this);
    if (store.all("PRAGMA table_info(reward_requests)").stream()
        .noneMatch(c -> "revision".equals(c.get("name"))))
      store.exec("ALTER TABLE reward_requests ADD COLUMN revision INTEGER NOT NULL DEFAULT 1");
    auth =
        new Auth(
            store,
            System.getenv().getOrDefault("ADMIN_EMAIL", ""),
            System.getenv().getOrDefault("INITIAL_ADMIN_PASSWORD", ""),
            System.getenv().getOrDefault("PUBLIC_URL", "").replaceAll("/$", ""));
    auth.bootstrapTestDonors(this);
    defaults = object(JSON.readValue(resourceText("lib/default-config.json"), Map.class));
    InterfaceCopy.apply(defaults);
    portal = resourceText("lib/portal.html");
    editor = resourceText("lib/admin.html");
    updateCommemorativeLeafCopy();
    updateExclusiveBenefits();
  }

  /** One-time, targeted content edit requested for the commemorative-leaf card. */
  void updateCommemorativeLeafCopy() throws Exception {
    String migration = "commemorative-leaf-copy-20261111-v1";
    if (store.one("SELECT name FROM runtime_migrations WHERE name=?", migration) != null) return;
    store.transaction(
        () -> {
          var row = store.one("SELECT draft,published FROM site_content WHERE id=1");
          if (row == null) return null;
          var draft = object(JSON.readValue((String) row.get("draft"), Map.class));
          var published = object(JSON.readValue((String) row.get("published"), Map.class));
          boolean changed = commemorativeLeafCopy(draft) | commemorativeLeafCopy(published);
          if (changed) {
            store.update(
                "UPDATE site_content SET draft=?,published=?,revision=revision+1,updated_at=? WHERE"
                    + " id=1",
                JSON.writeValueAsString(draft),
                JSON.writeValueAsString(published),
                Store.now());
            store.update(
                "INSERT INTO runtime_migrations(name,applied_at) VALUES (?,?)",
                migration,
                Store.now());
          }
          return null;
        });
  }

  static boolean commemorativeLeafCopy(Map<String, Object> config) throws Exception {
    for (Object raw : list(config.get("categories"))) {
      var category = object(raw);
      if (!"gift66e7d1f75cda4ddd93ef092ecfa59178".equals(category.get("id"))) continue;
      category.put(
          "content",
          JSON.readValue(
              "{\"title\":{\"zh\":\"Tree of Support 紀念葉\",\"en\":\"Tree of Support Commemorative"
                  + " Leaf\"},\"short\":{\"zh\":\"以您的姓名或 Logo 訂製專屬紀念葉\",\"en\":\"A commemorative"
                  + " leaf featuring your name(s) or"
                  + " logo\"},\"description\":{\"zh\":\"您的專屬紀念葉可展示姓名或 Logo（最多 14 個中文字或 38"
                  + " 個英文字元），並將成為持續成長的 Tree of Support 藝術裝置的一部分，於 HKICF 2026"
                  + " 活動期間展出。\",\"en\":\"Your own commemorative leaf featuring your name(s) or logo"
                  + " (up to 14 Chinese or 38 English characters) in our growing Tree of Support,"
                  + " an installation to be showcased throughout the HKICF 2026 event.\"}}",
              Map.class));
      return true;
    }
    return false;
  }

  /** Add the requested benefits without replacing other gifts, covers or donor data. */
  void updateExclusiveBenefits() throws Exception {
    String migration = "exclusive-benefits-20261121-v1";
    if (store.one("SELECT name FROM runtime_migrations WHERE name=?", migration) != null) return;
    store.transaction(
        () -> {
          var row = store.one("SELECT draft,published FROM site_content WHERE id=1");
          if (row == null) return null;
          var draft = object(JSON.readValue((String) row.get("draft"), Map.class));
          var published = object(JSON.readValue((String) row.get("published"), Map.class));
          exclusiveBenefits(draft);
          exclusiveBenefits(published);
          store.update(
              "UPDATE site_content SET draft=?,published=?,revision=revision+1,updated_at=? WHERE"
                  + " id=1",
              JSON.writeValueAsString(draft),
              JSON.writeValueAsString(published),
              Store.now());
          store.update(
              "INSERT INTO runtime_migrations(name,applied_at) VALUES (?,?)",
              migration,
              Store.now());
          return null;
        });
  }

  static void exclusiveBenefits(Map<String, Object> config) {
    String category = "gifta94a1d5bd0014b7fa00ebe992bf7016c";
    for (Object raw : list(config.get("categories"))) {
      var c = object(raw);
      if (category.equals(c.get("id"))) {
        var content = c.get("content") == null ? map() : object(c.get("content"));
        content.put(
            "description",
            map(
                "zh",
                "捐款者可享 HKVC／HKICF"
                    + " 專屬禮遇，包括本次籌款計劃特別設計的紀念襟章及合作餐廳優惠。我們亦會不定期舉辦捐款者專屬活動，例如私人放映、捐款者聚會及後台導賞。每次兌換使用"
                    + " 1,000 積分，具體安排由團隊跟進確認。",
                "en",
                "In addition to the above, donors will be entitled to HKVC/HKICF exclusive benefits"
                    + " such as a special pin designed for this campaign, and discounts at"
                    + " partnering restaurants. From time to time, we organise exclusive donors’"
                    + " events such as private screening sessions, donors’ gatherings and backstage"
                    + " tours. Redemption allowances are assigned by the administrator. Our team"
                    + " will follow up to confirm the arrangements."));
        c.put("content", content);
      }
    }
    var items = list(config.get("items"));
    String[][] benefits = {
      {
        "campaign-pin",
        "活動紀念襟章",
        "Campaign pin",
        "專為本次籌款計劃設計的紀念襟章。",
        "A special pin designed for this fundraising campaign."
      },
      {
        "restaurant-benefit",
        "合作餐廳優惠",
        "Partner restaurant discounts",
        "合作餐廳的捐款者專屬優惠，適用餐廳及詳情由團隊確認。",
        "Exclusive discounts at partnering restaurants. Our team will confirm participating"
            + " restaurants and details."
      },
      {
        "donor-events",
        "捐款者專屬活動",
        "Exclusive donors’ events",
        "不定期舉辦私人放映、捐款者聚會及後台導賞，活動安排由團隊確認。",
        "Private screening sessions, donors’ gatherings and backstage tours organised from time to"
            + " time. Our team will confirm event arrangements."
      }
    };
    for (String[] b : benefits) {
      String id = "exclusive-" + b[0];
      if (items.stream().map(Application::object).noneMatch(i -> id.equals(i.get("id"))))
        items.add(
            map(
                "id",
                id,
                "category",
                category,
                "title",
                map("zh", b[1], "en", b[2]),
                "description",
                map("zh", b[3], "en", b[4]),
                "points",
                1000,
                "enabled",
                true));
    }
  }

  public static void main(String[] args) throws Exception {
    var app = new Application();
    var server =
        HttpServer.create(
            new InetSocketAddress(
                "0.0.0.0", Integer.parseInt(System.getenv().getOrDefault("PORT", "8080"))),
            64);
    server.createContext("/", app::handle);
    server.setExecutor(
        new ThreadPoolExecutor(
            8,
            8,
            0L,
            TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(64),
            new ThreadPoolExecutor.CallerRunsPolicy()));
    Runtime.getRuntime()
        .addShutdownHook(
            new Thread(
                () -> {
                  server.stop(2);
                  try {
                    app.store.close();
                  } catch (Exception ignored) {
                  }
                }));
    server.start();
    System.out.println("HKVC donation service ready");
  }

  static byte[] resource(String name) throws IOException {
    try (var in = Application.class.getClassLoader().getResourceAsStream(name)) {
      if (in == null) throw new FileNotFoundException(name);
      return in.readAllBytes();
    }
  }

  static String resourceText(String name) throws IOException {
    return new String(resource(name), StandardCharsets.UTF_8);
  }

  static final class Failure extends RuntimeException {
    private static final long serialVersionUID = 1L;
    final int status;

    Failure(int status, String message) {
      super(message);
      this.status = status;
    }
  }

  static Map<String, Object> map(Object... parts) {
    var m = new LinkedHashMap<String, Object>();
    for (int i = 0; i < parts.length; i += 2) m.put((String) parts[i], parts[i + 1]);
    return m;
  }

  @SuppressWarnings("unchecked")
  static Map<String, Object> object(Object value) {
    if (!(value instanceof Map)) throw new Failure(400, "Invalid object");
    return (Map<String, Object>) value;
  }

  @SuppressWarnings("unchecked")
  static List<Object> list(Object value) {
    if (!(value instanceof List)) throw new Failure(400, "Invalid list");
    return (List<Object>) value;
  }

  static String string(Map<String, Object> b, String key) {
    Object v = b.get(key);
    return v instanceof String ? (String) v : "";
  }

  static int number(Object value) {
    return value instanceof Number n ? n.intValue() : 0;
  }

  static byte[] body(HttpExchange e) throws IOException {
    byte[] b = e.getRequestBody().readNBytes(MAX_BODY + 1);
    if (b.length > MAX_BODY) throw new Failure(413, "Request too large");
    return b;
  }

  static Map<String, Object> bodyJson(HttpExchange e) throws IOException {
    try {
      return object(JSON.readValue(body(e), Map.class));
    } catch (Failure f) {
      throw f;
    } catch (Exception ex) {
      throw new Failure(400, "Invalid JSON");
    }
  }

  static Map<String, String> params(HttpExchange e) {
    var out = new HashMap<String, String>();
    String query = e.getRequestURI().getRawQuery();
    if (query != null)
      for (String part : query.split("&")) {
        String[] p = part.split("=", 2);
        out.put(
            URLDecoder.decode(p[0], StandardCharsets.UTF_8),
            p.length == 2 ? URLDecoder.decode(p[1], StandardCharsets.UTF_8) : "");
      }
    return out;
  }

  static int offset(Map<String, String> params) {
    try {
      return Math.max(0, Integer.parseInt(params.getOrDefault("offset", "0")));
    } catch (Exception e) {
      return 0;
    }
  }

  static String mime(String path) {
    String ext = path.substring(path.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
    return switch (ext) {
      case "png" -> "image/png";
      case "jpg", "jpeg" -> "image/jpeg";
      case "gif" -> "image/gif";
      case "webp" -> "image/webp";
      case "svg" -> "image/svg+xml";
      case "ico" -> "image/x-icon";
      case "css" -> "text/css";
      case "js" -> "text/javascript";
      default -> "application/octet-stream";
    };
  }

  static void bytes(HttpExchange e, int status, byte[] body, String type) throws IOException {
    e.getResponseHeaders().set("Content-Type", type);
    e.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
    e.sendResponseHeaders(status, body.length);
    e.getResponseBody().write(body);
  }

  static void json(HttpExchange e, int status, Object value) throws IOException {
    e.getResponseHeaders().set("Cache-Control", "no-store");
    bytes(e, status, JSON.writeValueAsBytes(value), "application/json; charset=utf-8");
  }

  static void redirect(HttpExchange e, int status, String to) throws IOException {
    e.getResponseHeaders().set("Location", to);
    e.getResponseHeaders().set("Cache-Control", "no-store");
    e.sendResponseHeaders(status, -1);
  }

  void admin(HttpExchange e, Map<String, Object> user, boolean write) {
    if (!auth.admin(user)) throw new Failure(403, "Forbidden");
    if (write) auth.sameOrigin(e);
  }

  Map<String, Object> own(Map<String, Object> user) throws Exception {
    return user == null || !"donor".equals(user.get("role"))
        ? null
        : store.one("SELECT * FROM donors WHERE id=?", user.get("donor_id"));
  }

  Map<String, Object> donorById(Object id) throws Exception {
    return store.one("SELECT * FROM donors WHERE id=?", id);
  }

  Map<String, Object> publicDonor(Map<String, Object> d) throws Exception {
    var result =
        map(
            "id",
            d.get("id"),
            "prefix",
            d.get("prefix"),
            "englishName",
            d.get("english_name"),
            "chineseName",
            d.get("chinese_name"),
            "phone",
            d.get("phone"),
            "address",
            d.get("address"),
            "email",
            d.get("email"),
            "demoPoints",
            d.get("points"),
            "revision",
            d.get("revision"),
            "updatedAt",
            d.get("updated_at"),
            "photoUrl",
            d.get("photo_key") == null
                ? null
                : "/api/donors/photo?id=" + d.get("id") + "&v=" + d.get("revision"));
    result.put(
        "additionalAddresses",
        store.all(
            "SELECT address,created_at AS createdAt FROM donor_addresses WHERE donor_id=? AND"
                + " address<>? ORDER BY created_at DESC,address",
            d.get("id"),
            d.get("address")));
    result.putAll(donations.summary(d.get("id")));
    result.put("stRedemptions", stRedemptions.profile(d.get("id")));
    result.put("membershipCode", memberships.codeIfExists(d.get("id")));
    var latest =
        store.one(
            "SELECT MAX(NULLIF(donated_on,'')) AS latest FROM donation_entries WHERE donor_id=?",
            d.get("id"));
    result.put(
        "latestDonationDate",
        latest == null || latest.get("latest") == null ? "" : latest.get("latest"));
    return result;
  }

  List<Map<String, Object>> publicDonors(List<Map<String, Object>> rows) throws Exception {
    var out = new ArrayList<Map<String, Object>>();
    for (var d : rows) out.add(publicDonor(d));
    return out;
  }

  void handle(HttpExchange e) {
    try {
      String path = e.getRequestURI().getPath(), method = e.getRequestMethod();
      if (path.equals("/health")) {
        synchronized (store) {
          store.one("SELECT 1");
        }
        json(e, 200, map("status", "ok", "backend", "java"));
        return;
      }
      if (path.startsWith("/assets/")
          || List.of("/favicon.svg", "/file.svg", "/globe.svg", "/window.svg").contains(path)) {
        if (!method.equals("GET")) throw new Failure(405, "Method not allowed");
        if (path.contains("..") || path.contains("\\") || path.contains("\u0000"))
          throw new Failure(404, "Not found");
        e.getResponseHeaders().set("Cache-Control", "public, max-age=3600");
        try {
          bytes(e, 200, resource("public" + path), mime(path));
        } catch (FileNotFoundException f) {
          throw new Failure(404, "Not found");
        }
        return;
      }
      // All SQL reads/mutations share one lock; every compound write also uses a real transaction.
      synchronized (store) {
        route(e, path, method);
      }
    } catch (Failure f) {
      try {
        json(e, f.status, map("error", f.getMessage()));
      } catch (IOException ignored) {
      }
    } catch (Exception ex) {
      System.err.println("Request failed: " + ex.getClass().getSimpleName());
      try {
        json(e, 500, map("error", "Unable to complete request"));
      } catch (IOException ignored) {
      }
    } finally {
      e.close();
    }
  }

  void route(HttpExchange e, String path, String method) throws Exception {
    var p = params(e);
    var user = auth.user(e);
    if (path.equals("/api/auth/login") && method.equals("POST")) {
      json(e, 200, auth.login(e, bodyJson(e)));
      return;
    }
    if (path.equals("/api/auth/fork") && method.equals("POST")) {
      json(e, 200, auth.fork(e, user, bodyJson(e)));
      return;
    }
    if (path.equals("/api/auth/password") && method.equals("POST")) {
      json(e, 200, auth.changePassword(e, user, bodyJson(e)));
      return;
    }
    if (path.equals("/api/auth/me") && method.equals("GET")) {
      json(e, 200, map("user", user));
      return;
    }
    if (path.equals("/api/accounts") && method.equals("POST")) {
      admin(e, user, true);
      json(e, 200, auth.provision(bodyJson(e)));
      return;
    }
    if (path.equals("/api/admin/import-site-data") && method.equals("POST")) {
      admin(e, user, true);
      json(e, 200, new Migration(store).importData(bodyJson(e)));
      return;
    }
    if (path.equals("/signout")) {
      String tab = auth.tab(e);
      auth.logout(e);
      redirect(e, 303, tab == null ? "/" : "/?sessionTab=" + tab);
      return;
    }
    if (path.equals("/")
        || path.equals("/signin")
        || path.equals("/admin")
        || path.equals("/admin/editor")) {
      if (!method.equals("GET")) throw new Failure(405, "Method not allowed");
      if (path.startsWith("/admin")) {
        if (user == null || !auth.admin(user)) {
          String tab = auth.tab(e);
          redirect(
              e,
              302,
              "/signin?return_to="
                  + URLEncoder.encode(path, StandardCharsets.UTF_8)
                  + (tab == null ? "" : "&sessionTab=" + tab));
          return;
        }
        admin(e, user, false);
      }
      if (path.equals("/signin") && user != null && !"1".equals(p.get("newAccount"))) {
        String target = p.getOrDefault("return_to", "");
        boolean administratorTarget =
            target.equals("/admin") || target.startsWith("/admin/") || target.startsWith("/admin?");
        if (auth.admin(user) == administratorTarget) {
          redirect(
              e,
              303,
              target.startsWith("/")
                      && !target.startsWith("//")
                      && !target.startsWith("/signin")
                      && !target.contains("\\")
                  ? target
                  : administratorTarget ? "/admin" : "/");
          return;
        }
      }
      e.getResponseHeaders().set("Cache-Control", "no-store");
      String html =
          path.equals("/admin/editor")
              ? editor
              : path.equals("/admin")
                  ? portal.replace("const ADMIN_MODE=false;", "const ADMIN_MODE=true;")
                  : portal;
      bytes(e, 200, html.getBytes(StandardCharsets.UTF_8), "text/html; charset=utf-8");
      return;
    }
    if (path.equals("/api/profile") && method.equals("GET")) {
      if (user == null) throw new Failure(401, "Sign in to view your profile");
      var d = own(user);
      json(e, 200, map("donor", d == null ? null : publicDonor(d)));
      return;
    }
    if (path.equals("/api/config")) {
      content(e, method, p, user);
      return;
    }
    if (path.equals("/api/concerts")) {
      concerts.events(e, method, p, user);
      return;
    }
    if (path.equals("/api/concert-responses")) {
      concerts.responses(e, method, p, user);
      return;
    }
    if (path.equals("/api/donors")) {
      donors(e, method, p, user);
      return;
    }
    if (path.equals("/api/donors/forfeitures")) {
      forfeitureHistory(e, method, p, user);
      return;
    }
    if (path.equals("/api/donors/donations")) {
      donationHistory(e, method, p, user);
      return;
    }
    if (path.equals("/api/donors/points")) {
      points(e, method, p, user);
      return;
    }
    if (path.equals("/api/donors/import") && method.equals("POST")) {
      importDonors(e, user);
      return;
    }
    if (path.equals("/api/donors/gift-allowance") && method.equals("POST")) {
      admin(e, user, true);
      var b = bodyJson(e);
      String donorId = Validation.id(b.get("donorId")),
          category =
              b.get("category") == null
                  ? "gifta94a1d5bd0014b7fa00ebe992bf7016c"
                  : string(b, "category");
      Validation.require(
          Donations.manualCategory(category)
              && list(object(getContent().get("published")).get("categories")).stream()
                  .map(Application::object)
                  .anyMatch(
                      c -> category.equals(c.get("id")) && !Boolean.TRUE.equals(c.get("archived"))),
          "Choose a published additional gift");
      int
          total =
              Validation.integer(
                  b.get("total"), 0, 10000000, "Enter a whole number of redemptions"),
          revision =
              Validation.integer(b.get("revision"), 1, Integer.MAX_VALUE, "Invalid revision");
      store.transaction(
          () -> {
            var donor = donorById(donorId);
            if (donor == null) throw new Failure(404, "Donor not found");
            if (number(donor.get("revision")) != revision)
              throw new Failure(409, "資料已更新，請重新載入 / Profile changed. Reload before saving.");
            var entitlement =
                object(object(donations.summary(donorId).get("entitlements")).get(category));
            long used = entitlement == null ? 0 : ((Number) entitlement.get("used")).longValue();
            Validation.require(
                total >= used, "分配總次數不可少於已使用次數 / Total allowances cannot be below previous usage");
            store.update(
                "INSERT INTO manual_reward_allowances VALUES (?,?,?,?) ON"
                    + " CONFLICT(donor_id,category) DO UPDATE SET"
                    + " total=excluded.total,updated_at=excluded.updated_at",
                donorId,
                category,
                total,
                Store.now());
            store.update(
                "UPDATE donors SET revision=revision+1,updated_at=? WHERE id=?",
                Store.now(),
                donorId);
            return null;
          });
      json(e, 200, map("donor", publicDonor(donorById(donorId))));
      return;
    }
    if (path.equals("/api/rewards/forfeit") && method.equals("POST")) {
      auth.sameOrigin(e);
      json(e, 200, forfeitReward(user, bodyJson(e)));
      return;
    }
    if (path.equals("/api/benefits/confirm")) {
      if (!method.equals("POST")) throw new Failure(405, "Method not allowed");
      auth.sameOrigin(e);
      json(e, 200, new BenefitConfirmation(this).confirm(user, bodyJson(e)));
      return;
    }
    if (path.equals("/api/st-fulfilments") || path.equals("/api/st-receipt")) {
      stRedemptions.handle(e, method, p, user, path.equals("/api/st-receipt"));
      return;
    }
    if (path.equals("/api/sponsors")) {
      memberships.sponsors(e, method, p, user);
      return;
    }
    if (path.equals("/api/membership") || path.equals("/api/membership/qr")) {
      memberships.member(e, method, p, user, path.endsWith("/qr"));
      return;
    }
    if (path.equals("/api/requests")) {
      requests(e, method, p, user);
      return;
    }
    if (path.equals("/api/tree-adoptions") || path.equals("/api/tree-adoptions/qr")) {
      treeAdoptions.handle(e, method, p, user, path.endsWith("/qr"));
      return;
    }
    if (path.equals("/api/leaf-logo")) {
      leafLogo(e, method, p, user);
      return;
    }
    if (path.equals("/api/donors/photo")
        || path.equals("/api/covers")
        || path.startsWith("/media/")) {
      images(e, path, method, p, user);
      return;
    }
    throw new Failure(404, "Not found");
  }

  Map<String, Object> normalize(Map<String, Object> config) {
    var t = object(config.get("theme"));
    if (number(t.get("artRevision")) != 20261012) {
      t.put("art", "/assets/signin-seed-art-v2.png");
      t.put("artRevision", 20261012);
    }
    if (number(t.get("brandRevision")) != 20261012)
      t.putAll(
          map(
              "primary",
              "#366538",
              "background",
              "#e2d9b9",
              "accent",
              "#fade4b",
              "logo",
              "/assets/hkvc-logo.svg",
              "logoSecondary",
              "/assets/hkicf-logo.svg",
              "brandRevision",
              20261012));
    var en = object(object(config.get("copy")).get("en"));
    if ("Welcome, donor.".equals(en.get("hello"))) en.put("hello", "Welcome");
    for (Object raw : list(config.get("items"))) {
      var item = object(raw);
      String title = string(object(item.get("title")), "en");
      if ("airport-1".equals(item.get("id"))
          && title.equals("Airport display supporter placement")) {
        item.put("title", map("zh", "機場貴賓休息室使用權益", "en", "Airport lounge access"));
        item.put(
            "description",
            map(
                "zh",
                "申請一次機場貴賓休息室使用權益，使用安排由團隊跟進確認。",
                "en",
                "Request one airport lounge visit. Our team will follow up to confirm the"
                    + " arrangements."));
      }
    }
    list(config.get("items"))
        .removeIf(
            raw -> {
              var item = object(raw);
              return "airport-2".equals(item.get("id"))
                  && "Airport display programme".equals(string(object(item.get("title")), "en"));
            });
    object(object(config.get("copy")).get("zh")).putAll(map("card", "旋律手工卡", "airport", "機場貴賓休息室"));
    object(object(config.get("copy")).get("en"))
        .putAll(map("card", "Melody Card", "airport", "Airport Lounge"));
    for (Object c : list(config.get("categories"))) object(c).putIfAbsent("cover", "");
    InterfaceCopy.apply(config);
    return config;
  }

  Map<String, Object> getContent() throws Exception {
    var r = store.one("SELECT * FROM site_content WHERE id=1");
    return r == null
        ? map("draft", defaults, "published", defaults, "revision", 0, "updatedAt", null)
        : map(
            "draft",
            normalize(object(JSON.readValue((String) r.get("draft"), Map.class))),
            "published",
            normalize(object(JSON.readValue((String) r.get("published"), Map.class))),
            "revision",
            r.get("revision"),
            "updatedAt",
            r.get("updated_at"));
  }

  void content(HttpExchange e, String method, Map<String, String> p, Map<String, Object> user)
      throws Exception {
    if (method.equals("GET")) {
      var c = getContent();
      if ("1".equals(p.get("admin"))) {
        admin(e, user, false);
        json(e, 200, c);
      } else json(e, 200, map("config", c.get("published"), "revision", c.get("revision")));
      return;
    }
    if (!method.equals("POST")) throw new Failure(405, "Method not allowed");
    admin(e, user, true);
    var b = bodyJson(e);
    var config = Validation.config(b.get("config"));
    int revision =
        Validation.integer(b.get("revision"), 0, Integer.MAX_VALUE - 1, "Invalid revision");
    String action = string(b, "action");
    Validation.require(List.of("draft", "publish").contains(action), "Invalid action");
    String now = Store.now(), value = JSON.writeValueAsString(config);
    int changed =
        revision == 0
            ? store.update(
                "INSERT OR IGNORE INTO site_content (id,draft,published,revision,updated_at) VALUES"
                    + " (1,?,?,1,?)",
                value,
                action.equals("publish") ? value : JSON.writeValueAsString(defaults),
                now)
            : store.update(
                "UPDATE site_content SET draft=?,published=CASE WHEN ?=1 THEN ? ELSE published"
                    + " END,revision=revision+1,updated_at=? WHERE id=1 AND revision=?",
                value,
                action.equals("publish") ? 1 : 0,
                value,
                now,
                revision);
    if (changed == 0) throw new Failure(409, "Content changed elsewhere. Reload before saving.");
    json(e, 200, map("revision", revision + 1, "updatedAt", now));
  }

  void donors(HttpExchange e, String method, Map<String, String> p, Map<String, Object> user)
      throws Exception {
    admin(e, user, !method.equals("GET"));
    if (method.equals("GET")) {
      if (p.containsKey("id")) {
        var d = donorById(Validation.id(p.get("id")));
        if (d == null) throw new Failure(404, "Donor not found");
        json(e, 200, map("donor", publicDonor(d)));
        return;
      }
      String search = p.getOrDefault("search", "");
      if (search.length() > 150) search = search.substring(0, 150);
      String term = "%" + search.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
      var rows =
          store.all(
              "SELECT * FROM donors WHERE english_name LIKE ? ESCAPE '!' OR chinese_name LIKE ?"
                  + " ESCAPE '!' OR phone LIKE ? ESCAPE '!' OR email LIKE ? ESCAPE '!' ORDER BY"
                  + " english_name COLLATE NOCASE,id LIMIT 51 OFFSET ?",
              term,
              term,
              term,
              term,
              offset(p));
      json(
          e,
          200,
          map(
              "donors",
              publicDonors(rows.stream().limit(50).toList()),
              "hasMore",
              rows.size() > 50));
      return;
    }
    var b = bodyJson(e);
    String now = Store.now();
    if (method.equals("POST")) {
      String donorType = Donations.donorType(b.get("donorType"));
      var d = Validation.donor(b);
      String address = postalAddress(b.get("address"));
      String id = UUID.randomUUID().toString();
      int changed =
          store.update(
              "INSERT OR IGNORE INTO donors"
                  + " (id,prefix,english_name,chinese_name,phone,email,address,revision,created_at,updated_at)"
                  + " VALUES (?,?,?,?,?,?,?,1,?,?)",
              id,
              d.get("prefix"),
              d.get("englishName"),
              d.get("chineseName"),
              d.get("phone"),
              d.get("email"),
              address,
              now,
              now);
      if (changed == 0) throw new Failure(409, "A donor with this email already exists");
      store.update("UPDATE donors SET donor_type=? WHERE id=?", donorType, id);
      json(e, 201, map("donor", publicDonor(donorById(id))));
      return;
    }
    String id = Validation.id(b.get("id"));
    int revision = Validation.integer(b.get("revision"), 1, Integer.MAX_VALUE, "Invalid revision");
    var old = donorById(id);
    if (old == null) throw new Failure(404, "Donor not found");
    if (method.equals("PATCH")) {
      String donorType = Donations.donorType(b.getOrDefault("donorType", old.get("donor_type")));
      var d = Validation.donor(b);
      if (string(d, "email").isBlank()
          && store.one("SELECT id FROM accounts WHERE donor_id=?", id) != null)
        throw new Failure(400, "An active login account must retain its email");
      String address =
          b.containsKey("address") ? postalAddress(b.get("address")) : string(old, "address");
      if (store.one("SELECT id FROM donors WHERE email=? AND id<>?", d.get("email"), id) != null)
        throw new Failure(409, "A donor with this email already exists");
      int changed =
          store.transaction(
              () -> {
                if (number(old.get("revision")) != revision)
                  throw new Failure(409, "This profile changed. Reload before editing.");
                // Update account email as well; changing a profile email never creates a stale
                // duplicate login.
                if (store.one(
                        "SELECT id FROM accounts WHERE email=? AND (donor_id IS NULL OR"
                            + " donor_id<>?)",
                        d.get("email"),
                        id)
                    != null)
                  throw new Failure(409, "This email is already used by another account");
                store.update("UPDATE accounts SET email=? WHERE donor_id=?", d.get("email"), id);
                store.update("UPDATE donors SET donor_type=? WHERE id=?", donorType, id);
                return store.update(
                    "UPDATE donors SET"
                        + " prefix=?,english_name=?,chinese_name=?,phone=?,email=?,address=?,revision=revision+1,updated_at=?"
                        + " WHERE id=? AND revision=?",
                    d.get("prefix"),
                    d.get("englishName"),
                    d.get("chineseName"),
                    d.get("phone"),
                    d.get("email"),
                    address,
                    now,
                    id,
                    revision);
              });
      if (changed == 0) throw new Failure(409, "This profile changed. Reload before editing.");
      json(e, 200, map("donor", publicDonor(donorById(id))));
      return;
    }
    if (method.equals("DELETE")) {
      int changed =
          store.transaction(
              () -> {
                if (number(old.get("revision")) != revision)
                  throw new Failure(409, "Profile changed. Reload before deleting.");
                store.update("DELETE FROM donor_point_entries WHERE donor_id=?", id);
                return store.update("DELETE FROM donors WHERE id=? AND revision=?", id, revision);
              });
      if (changed == 0) throw new Failure(409, "Profile changed. Reload before deleting.");
      store.delete((String) old.get("photo_key"));
      json(e, 200, map("ok", true));
      return;
    }
    throw new Failure(405, "Method not allowed");
  }

  void points(HttpExchange e, String method, Map<String, String> p, Map<String, Object> user)
      throws Exception {
    if (method.equals("GET")) {
      var d = auth.admin(user) ? donorById(p.getOrDefault("id", "")) : own(user);
      if (d == null) throw new Failure(403, "Profile required");
      if (p.containsKey("id") && !p.get("id").equals(d.get("id")))
        throw new Failure(403, "Forbidden");
      var rows =
          store.all(
              "SELECT id,amount,kind,created_at FROM donor_point_entries WHERE donor_id=? AND"
                  + " applied=1 ORDER BY created_at DESC,id DESC LIMIT 51 OFFSET ?",
              d.get("id"),
              offset(p));
      json(
          e,
          200,
          map(
              "donor",
              publicDonor(d),
              "entries",
              rows.stream().limit(50).toList(),
              "hasMore",
              rows.size() > 50));
      return;
    }
    if (!method.equals("POST")) throw new Failure(405, "Method not allowed");
    admin(e, user, true);
    var b = bodyJson(e);
    String donorId = Validation.id(b.get("donorId")), entryId = Validation.id(b.get("entryId"));
    int amount =
        Validation.integer(b.get("amount"), 1, 10000000, "Enter a positive whole number of points");
    store.transaction(
        () -> {
          var old = store.one("SELECT * FROM donor_point_entries WHERE id=?", entryId);
          if (old != null) {
            if (!donorId.equals(old.get("donor_id"))
                || number(old.get("amount")) != amount
                || !"add".equals(old.get("kind")))
              throw new Failure(409, "Invalid points operation");
            return null;
          }
          var donor = donorById(donorId);
          if (donor == null || number(donor.get("points")) + amount > 10000000)
            throw new Failure(409, "Donor not found or point balance exceeds limit");
          String now = Store.now();
          store.update(
              "INSERT INTO donor_point_entries (id,donor_id,amount,kind,created_at,applied) VALUES"
                  + " (?,?,?,'add',?,1)",
              entryId,
              donorId,
              amount,
              now);
          store.update(
              "UPDATE donors SET points=points+?,revision=revision+1,updated_at=? WHERE id=?",
              amount,
              now,
              donorId);
          return null;
        });
    json(e, 200, map("donor", publicDonor(donorById(donorId))));
  }

  void forfeitureHistory(
      HttpExchange e, String method, Map<String, String> p, Map<String, Object> user)
      throws Exception {
    admin(e, user, false);
    if (!method.equals("GET")) throw new Failure(405, "Method not allowed");
    String donorId = Validation.id(p.get("id"));
    if (donorById(donorId) == null) throw new Failure(404, "Donor not found");
    var rows =
        store.all(
            "SELECT f.id,f.category,f.quantity,f.created_at,'reward' AS kind,CASE WHEN a.request_id"
                + " IS NULL THEN 0 ELSE 1 END AS automatic,a.donation_entry_id AS donationEntryId"
                + " FROM reward_forfeitures f LEFT JOIN reward_automatic_waivers a ON"
                + " a.request_id=f.id WHERE f.donor_id=? UNION ALL SELECT id,event_id AS"
                + " category,quantity,created_at,'concert' AS kind,0 AS automatic,NULL AS"
                + " donationEntryId FROM concert_responses WHERE donor_id=? AND kind='decline'"
                + " ORDER BY created_at DESC,id DESC LIMIT 51 OFFSET ?",
            donorId,
            donorId,
            offset(p));
    for (var row : rows)
      if ("concert".equals(row.get("kind"))) {
        var event = concerts.event((String) row.get("category"));
        row.put("title", event.get("title"));
        row.put("titleEn", event.get("titleEn"));
      }
    json(e, 200, map("records", rows.stream().limit(50).toList(), "hasMore", rows.size() > 50));
  }

  void donationHistory(
      HttpExchange e, String method, Map<String, String> p, Map<String, Object> user)
      throws Exception {
    if (method.equals("GET")) {
      var d = auth.admin(user) ? donorById(p.getOrDefault("id", "")) : own(user);
      if (d == null || p.containsKey("id") && !p.get("id").equals(d.get("id")))
        throw new Failure(403, "Profile required");
      var rows =
          store.all(
              "SELECT e.*,COALESCE(c.amount_minor,e.delta_minor) AS effective_minor FROM"
                  + " donation_entries e LEFT JOIN donation_entry_corrections c ON c.entry_id=e.id"
                  + " WHERE e.donor_id=? ORDER BY e.created_at DESC,e.rowid DESC LIMIT 51 OFFSET ?",
              d.get("id"),
              offset(p));
      var latest = donations.latestEntry(d.get("id"));
      for (var row : rows) {
        row.put(
            "canCorrect",
            auth.admin(user) && latest != null && row.get("id").equals(latest.get("id")));
        var basis =
            store.one(
                "SELECT highest_step FROM donation_reward_basis WHERE entry_id=?", row.get("id"));
        row.put(
            "rewardStepHighWater",
            basis == null
                ? Math.max(0, ((Number) row.get("effective_minor")).longValue()) / 500000
                : basis.get("highest_step"));
        var grant =
            store.one(
                "SELECT units FROM donation_reward_grants WHERE operation_id=?", row.get("id"));
        row.put("benefitUnitsAdded", grant == null ? 0 : grant.get("units"));
      }
      json(
          e,
          200,
          map(
              "donor",
              publicDonor(d),
              "entries",
              rows.stream().limit(50).toList(),
              "hasMore",
              rows.size() > 50));
      return;
    }
    if (method.equals("PATCH")) {
      admin(e, user, true);
      var b = bodyJson(e);
      String donorId = Validation.id(b.get("donorId")),
          entryId = Validation.id(b.get("entryId")),
          operation = Validation.id(b.get("operationId"));
      long amount = Donations.money(b.get("donationAmount"));
      int revision =
          Validation.integer(b.get("revision"), 1, Integer.MAX_VALUE, "Invalid revision");
      store.transaction(
          () -> {
            var donor = donorById(donorId);
            if (donor == null) throw new Failure(404, "Donor not found");
            if (store.one("SELECT id FROM donation_correction_history WHERE id=?", operation)
                    == null
                && number(donor.get("revision")) != revision)
              throw new Failure(409, "Profile changed. Reload before saving donations.");
            donations.correct(operation, donorId, entryId, amount, string(user, "id"));
            return null;
          });
      json(e, 200, map("donor", publicDonor(donorById(donorId))));
      return;
    }
    if (!method.equals("POST")) throw new Failure(405, "Method not allowed");
    admin(e, user, true);
    var b = bodyJson(e);
    String donorId = Validation.id(b.get("donorId")),
        id = Validation.id(b.get("entryId")),
        date = Donations.date(b.get("donationDate"));
    long amount;
    if (b.containsKey("donationAmount")) {
      long payment = Donations.money(b.get("donationAmount"));
      var previous = store.one("SELECT * FROM donation_entries WHERE id=?", id);
      if (previous != null) {
        if (!donorId.equals(previous.get("donor_id"))
            || payment != ((Number) previous.get("delta_minor")).longValue()
            || !date.equals(previous.get("donated_on")))
          throw new Failure(409, "Donation operation identifier already used");
        amount = ((Number) previous.get("amount_minor")).longValue();
      } else amount = donations.total(donorId) + payment;
      Validation.require(amount <= 100000000000L, "Donation total exceeds limit");
    } else amount = Donations.money(b.get("cumulativeDonation"));
    int revision = Validation.integer(b.get("revision"), 1, Integer.MAX_VALUE, "Invalid revision");
    store.transaction(
        () -> {
          var d = donorById(donorId);
          if (d == null) throw new Failure(404, "Donor not found");
          var old = store.one("SELECT id FROM donation_entries WHERE id=?", id);
          if (old == null && number(d.get("revision")) != revision)
            throw new Failure(409, "Profile changed. Reload before saving donations.");
          if (old == null)
            Validation.require(
                amount >= donations.total(donorId),
                "新增捐款不可減少累計總額，請修改最新一筆捐款 / Added donations cannot reduce the total. Edit the latest"
                    + " donation instead.");
          donations.snapshot(id, donorId, amount, date, "manual-habit", false);
          return null;
        });
    json(e, 200, map("donor", publicDonor(donorById(donorId))));
  }

  static String donationImportId(Object donorId, Map<String, Object> d) {
    return UUID.nameUUIDFromBytes(
            ("donation-snapshot-v1:"
                    + donorId
                    + ":"
                    + d.get("donationDate")
                    + ":"
                    + d.get("donationMinor"))
                .getBytes(StandardCharsets.UTF_8))
        .toString();
  }

  void importDonors(HttpExchange e, Map<String, Object> user) throws Exception {
    admin(e, user, true);
    var b = bodyJson(e);
    String action = string(b, "action");
    Validation.require(List.of("preview", "import").contains(action), "Invalid import action");
    json(e, 200, new DonorImport(this).run(b, action.equals("import")));
  }

  static boolean deliveryAddressField(Map<String, Object> f) {
    String key = string(f, "key").toLowerCase(Locale.ROOT);
    var label = object(f.get("label"));
    String text = (string(label, "zh") + " " + string(label, "en")).toLowerCase(Locale.ROOT);
    return !key.contains("email")
        && !text.contains("email")
        && (key.contains("address") || text.contains("地址") || text.contains("address"));
  }

  static String postalAddress(Object value) {
    Validation.require(value == null || value instanceof String, "Invalid address");
    String address = value == null ? "" : ((String) value).trim();
    Validation.require(address.length() <= 1000, "Address must be at most 1,000 characters");
    return address;
  }

  void requests(HttpExchange e, String method, Map<String, String> p, Map<String, Object> user)
      throws Exception {
    if (method.equals("GET")) {
      if (user == null) throw new Failure(401, "Sign in required");
      List<Map<String, Object>> rows;
      if (auth.admin(user))
        rows =
            store.all(
                "SELECT id,name,email,category,fields,submitted_at,status,revision FROM"
                    + " reward_requests ORDER BY submitted_at DESC,id DESC LIMIT 51 OFFSET ?",
                offset(p));
      else {
        var d = own(user);
        if (d == null) throw new Failure(403, "Profile required");
        rows =
            store.all(
                "SELECT id,category,fields,submitted_at,status,revision FROM reward_requests WHERE"
                    + " donor_id=? ORDER BY submitted_at DESC,id DESC LIMIT 51 OFFSET ?",
                d.get("id"),
                offset(p));
      }
      for (var r : rows) {
        r.put("fields", JSON.readValue((String) r.get("fields"), Map.class));
        if ("airport".equals(r.get("category")))
          r.put("stFulfilments", stRedemptions.records((String) r.get("id")));
        if ("forfeited".equals(r.get("status"))) {
          var auto =
              store.one(
                  "SELECT donation_entry_id,preference_id FROM reward_automatic_waivers WHERE"
                      + " request_id=?",
                  r.get("id"));
          r.put("automatic", auto != null);
          if (auto != null) {
            r.put("donationEntryId", auto.get("donation_entry_id"));
            r.put("preferenceId", auto.get("preference_id"));
          }
          var f = store.one("SELECT created_at FROM reward_forfeitures WHERE id=?", r.get("id"));
          r.put("forfeitedAt", f == null ? r.get("submitted_at") : f.get("created_at"));
        }
      }
      json(e, 200, map("requests", rows.stream().limit(50).toList(), "hasMore", rows.size() > 50));
      return;
    }
    if (method.equals("PATCH")) {
      if (user == null) throw new Failure(401, "Sign in required");
      auth.sameOrigin(e);
      var b = bodyJson(e);
      String id = Validation.id(b.get("id")), status = string(b, "status");
      var row = store.one("SELECT * FROM reward_requests WHERE id=?", id);
      if (row == null) throw new Failure(404, "Request not found");
      boolean leaf = LeafRules.isLeaf((String) row.get("category")), manager = auth.admin(user);
      var donor = own(user);
      if (!manager) {
        if (donor == null || !donor.get("id").equals(row.get("donor_id")))
          throw new Failure(403, "Forbidden");
        if (!List.of("forfeited", "cancelled").contains(status))
          throw new Failure(400, "Use the edit form to change a pending request");
        if ("forfeited".equals(row.get("status"))) {
          json(e, 200, map("ok", true, "donor", publicDonor(donor)));
          return;
        }
        if (!"pending".equals(row.get("status")))
          throw new Failure(409, "只可放棄待審核申請 / Only pending requests can be declined");
        if (b.containsKey("revision") && number(b.get("revision")) != number(row.get("revision")))
          throw new Failure(409, "Request changed. Reload before continuing.");
        String cat = (String) row.get("category"), now = Store.now();
        var detail = object(JSON.readValue((String) row.get("fields"), Map.class));
        long qty = Donations.quantity(detail, cat);
        store.transaction(
            () -> {
              store.update(
                  "INSERT INTO reward_forfeitures VALUES (?,?,?,?,?)",
                  id,
                  donor.get("id"),
                  cat,
                  qty,
                  now);
              detail.put("review", field("放棄時間", "Declined at", now));
              store.update(
                  "UPDATE reward_requests SET status='forfeited',fields=?,revision=revision+1 WHERE"
                      + " id=? AND status='pending'",
                  JSON.writeValueAsString(detail),
                  id);
              store.update(
                  "UPDATE donors SET revision=revision+1,updated_at=? WHERE id=?",
                  now,
                  donor.get("id"));
              return null;
            });
        json(
            e,
            200,
            map(
                "ok",
                true,
                "status",
                "forfeited",
                "donor",
                publicDonor(donorById(donor.get("id")))));
        return;
      }

      if (!manager
          && (!leaf
              || donor == null
              || !donor.get("id").equals(row.get("donor_id"))
              || !status.equals("cancelled"))) throw new Failure(403, "Forbidden");
      String before = (String) row.get("status");
      if ("airport".equals(row.get("category")))
        throw new Failure(
            409, "請透過 ST 兌換管理上傳憑證並完成 / Complete ST redemptions by uploading fulfilment evidence");
      if (before.equals("forfeited"))
        throw new Failure(409, "Forfeited allowances cannot be restored");
      if (leaf) {
        Validation.require(
            List.of("approved", "rejected", "cancelled", "complete").contains(status),
            "Invalid review status");
        if (!before.equals(status)
            && !(before.equals("pending")
                    && List.of("approved", "rejected", "cancelled").contains(status)
                || manager && before.equals("approved") && status.equals("complete")))
          throw new Failure(
              409, "申請狀態已改變，請重新載入 / Request status changed. Reload before continuing.");
        if (!manager && !before.equals("pending") && !before.equals("cancelled"))
          throw new Failure(409, "已審核的申請不可取消 / Reviewed requests cannot be cancelled");
      } else {
        if (!manager) throw new Failure(403, "Forbidden");
        Validation.require(List.of("pending", "complete").contains(status), "Invalid status");
      }
      store.transaction(
          () -> {
            if (!before.equals(status)) {
              var details = object(JSON.readValue((String) row.get("fields"), Map.class));
              if (leaf)
                details.put("review", field("狀態更新", "Status update", status + " · " + Store.now()));
              store.update(
                  "UPDATE reward_requests SET status=?,fields=? WHERE id=? AND status=?",
                  status,
                  JSON.writeValueAsString(details),
                  id,
                  before);
              store.update(
                  "UPDATE donors SET revision=revision+1,updated_at=? WHERE id=?",
                  Store.now(),
                  row.get("donor_id"));
            }
            return null;
          });
      json(
          e,
          200,
          map(
              "ok",
              true,
              "status",
              status,
              "donor",
              donor == null ? null : publicDonor(donorById(donor.get("id")))));
      return;
    }
    if (!method.equals("POST")) throw new Failure(405, "Method not allowed");
    auth.sameOrigin(e);
    var result = submitReward(user, bodyJson(e));
    json(e, result.status(), result.body());
  }

  Map<String, Object> forfeitReward(Map<String, Object> user, Map<String, Object> b)
      throws Exception {
    var donor = own(user);
    if (donor == null) throw new Failure(401, "Donor sign-in required");
    String id = Validation.id(b.get("requestId")), category = string(b, "category");
    Validation.require(Validation.validCategory(category), "Invalid reward");
    var rewardConfig = object(getContent().get("published"));
    Validation.require(
        list(rewardConfig.get("categories")).stream()
            .map(Application::object)
            .anyMatch(
                c ->
                    category.equals(c.get("id"))
                        && Boolean.TRUE.equals(c.get("enabled"))
                        && !Boolean.TRUE.equals(c.get("archived"))),
        "Reward unavailable");
    Validation.require(
        b.get("all") == null || b.get("all") instanceof Boolean, "Invalid forfeit mode");
    boolean all = Boolean.TRUE.equals(b.get("all"));
    int quantity = Validation.integer(b.get("quantity"), 1, 10000000, "Invalid quantity");
    store.transaction(
        () -> {
          var old = store.one("SELECT * FROM reward_forfeitures WHERE id=?", id);
          if (old != null) {
            if (!donor.get("id").equals(old.get("donor_id"))
                || !category.equals(old.get("category"))
                || number(old.get("quantity")) != quantity)
              throw new Failure(409, "Operation already used");
            return null;
          }
          if (all) {
            var entitlement =
                object(
                    object(donations.summary(donor.get("id")).get("entitlements")).get(category));
            if (((Number) entitlement.get("remaining")).longValue() != quantity)
              throw new Failure(
                  409, "權益已更新，請重新確認全部剩餘次數 / Allowances changed. Confirm the new remaining total.");
          }
          donations.reserve(donor.get("id"), category, quantity);
          store.update(
              "INSERT INTO reward_forfeitures VALUES (?,?,?,?,?)",
              id,
              donor.get("id"),
              category,
              quantity,
              Store.now());
          store.update(
              "INSERT INTO reward_requests"
                  + " (id,receipt,name,email,category,donor_id,fields,submitted_at,status) VALUES"
                  + " (?,?,?,?,?,?,?,?, 'forfeited')",
              id,
              UUID.randomUUID().toString(),
              donor.get("english_name"),
              donor.get("email"),
              category,
              donor.get("id"),
              JSON.writeValueAsString(
                  map("quantity", field("放棄次數", "Forfeited allowances", String.valueOf(quantity)))),
              Store.now());
          store.update(
              "UPDATE reward_requests SET benefit_version=? WHERE id=?",
              donations.grantUnits(donor.get("id")),
              id);
          store.update(
              "UPDATE donors SET revision=revision+1,updated_at=? WHERE id=?",
              Store.now(),
              donor.get("id"));
          return null;
        });
    return map("donor", publicDonor(donorById(donor.get("id"))));
  }

  record RewardSubmission(int status, Map<String, Object> body) {}

  RewardSubmission submitReward(Map<String, Object> user, Map<String, Object> b) throws Exception {
    var donor = own(user);
    if (donor == null)
      throw new Failure(401, "Please sign in with your donor Profile before submitting.");
    String id = Validation.id(b.get("requestId")), category = string(b, "category");
    var old = store.one("SELECT * FROM reward_requests WHERE id=?", id);
    if (old != null) {
      if (!donor.get("id").equals(old.get("donor_id")) || !category.equals(old.get("category")))
        throw new Failure(409, "Request identifier already used");
      return new RewardSubmission(
          200,
          map(
              "id",
              id,
              "time",
              old.get("submitted_at"),
              "fields",
              JSON.readValue((String) old.get("fields"), Map.class),
              "status",
              old.get("status"),
              "donor",
              publicDonor(donor)));
    }
    Map<String, Object> editing = null;
    if (b.containsKey("editRequestId")) {
      editing =
          store.one(
              "SELECT * FROM reward_requests WHERE id=?", Validation.id(b.get("editRequestId")));
      if (editing == null || !donor.get("id").equals(editing.get("donor_id")))
        throw new Failure(403, "Forbidden");
      if (!category.equals(editing.get("category")) || !"pending".equals(editing.get("status")))
        throw new Failure(409, "只可修改待審核申請 / Only pending requests can be edited");
      if (number(b.get("editRevision")) != number(editing.get("revision")))
        throw new Failure(409, "Request changed. Reload before editing.");
    }
    final Map<String, Object> edit = editing;
    final int reserved =
        edit == null
            ? 0
            : Math.toIntExact(
                Donations.quantity(
                    object(JSON.readValue((String) edit.get("fields"), Map.class)), category));
    var cfg = object(getContent().get("published"));
    Validation.require(
        list(cfg.get("categories")).stream()
            .map(Application::object)
            .anyMatch(
                c ->
                    category.equals(c.get("id"))
                        && Boolean.TRUE.equals(c.get("enabled"))
                        && !Boolean.TRUE.equals(c.get("archived"))),
        "Reward unavailable");
    var submitted = b.get("fields") == null ? map() : object(b.get("fields"));
    var fields = new LinkedHashMap<String, Object>();
    for (Object raw :
        LeafRules.isLeaf(category) ? List.of() : list(object(cfg.get("fields")).get(category))) {
      var f = object(raw);
      if ("description".equals(f.get("type"))) continue;
      String key = string(f, "key");
      if (category.equals("airport") && List.of("stAccountName", "stQuantity").contains(key))
        continue;
      if (List.of(
              "displayName",
              "name",
              "contact",
              "customerName",
              "customerEmail",
              "contactName",
              "contactEmail",
              "phone",
              "email")
          .contains(key)) {
        if (key.equals("displayName"))
          fields.put(
              key,
              map(
                  "label",
                  f.get("label"),
                  "value",
                  string(donor, "chinese_name").isBlank()
                      ? donor.get("english_name")
                      : donor.get("chinese_name")));
        continue;
      }
      Object val = submitted.getOrDefault(key, "");
      int maxLength = f.get("maxLength") == null ? 2000 : number(f.get("maxLength"));
      Validation.require(
          val instanceof String
              && ((String) val).length() <= maxLength
              && (!Boolean.TRUE.equals(f.get("required")) || !((String) val).isBlank()),
          "Check " + string(object(f.get("label")), "en"));
      String value = (String) val;
      if ("number".equals(f.get("type")) && !value.isEmpty()) {
        double n;
        try {
          n = Double.parseDouble(value);
        } catch (Exception ex) {
          throw new Failure(400, "Invalid number");
        }
        Validation.require(
            Double.isFinite(n)
                && (f.get("min") == null || n >= ((Number) f.get("min")).doubleValue())
                && (f.get("max") == null
                    || category.equals("tree") && key.equals("leaves")
                    || n <= ((Number) f.get("max")).doubleValue()),
            "Invalid number");
      }
      if ("select".equals(f.get("type")))
        Validation.require(
            list(f.get("options")).stream()
                .map(Application::object)
                .anyMatch(o -> value.equals(o.get("zh")) || value.equals(o.get("en"))),
            "Invalid choice");
      fields.put(key, map("label", f.get("label"), "value", value));
    }
    String addressFromFields = "";
    if (!LeafRules.isLeaf(category))
      for (Object raw : list(object(cfg.get("fields")).get(category))) {
        var f = object(raw);
        if (deliveryAddressField(f) && !"description".equals(f.get("type"))) {
          var saved = fields.get(string(f, "key"));
          if (saved instanceof Map) {
            String candidate = postalAddress(object(saved).get("value"));
            if (!candidate.isBlank()) {
              addressFromFields = candidate;
              break;
            }
          }
        }
      }
    String deliveryAddress =
        category.equals("card")
            ? postalAddress(submitted.getOrDefault("address", string(donor, "address")))
            : addressFromFields;
    if (category.equals("card")) {
      Validation.require(!deliveryAddress.isBlank(), "請填寫郵寄地址 / Enter a delivery address");
      fields.put("address", field("郵寄地址", "Delivery address", deliveryAddress));
    }
    String addressAction = string(b, "addressAction"),
        addressBaseline = postalAddress(b.get("addressBaseline")),
        profileAddress = postalAddress(donor.get("address"));
    if (!deliveryAddress.isBlank()
        && !profileAddress.isBlank()
        && !deliveryAddress.equals(profileAddress)) {
      if (!List.of("replace", "append").contains(addressAction))
        throw new Failure(
            409, "兌換地址與檔案不同，請選擇更新或新增地址 / Choose whether to replace or add this address");
      if (!profileAddress.equals(addressBaseline))
        throw new Failure(409, "檔案地址已變更，請重新確認 / Profile address changed. Reload and confirm again");
    }
    int quantity = 1;
    if (LeafRules.isLeaf(category)) {
      LeafRules.validate(submitted, fields, (String) donor.get("id"), store);
      var available =
          object(object(donations.summary(donor.get("id")).get("entitlements")).get(category));
      long remaining = edit == null ? ((Number) available.get("remaining")).longValue() : reserved;
      if (remaining < 1)
        throw new Failure(409, "此項權益暫無可兌換額度 / No available allowance for this reward");
      quantity = Math.toIntExact(remaining);
    }
    if (category.equals("tree")) {
      try {
        double n = Double.parseDouble(string(submitted, "leaves"));
        Validation.require(
            Double.isFinite(n) && n == Math.rint(n) && n >= 1 && n <= 10000,
            "Choose a whole number of trees");
        quantity = (int) n;
      } catch (NumberFormatException ex) {
        throw new Failure(400, "Choose a whole number of trees");
      }
      fields.put("leaves", field("種樹數量", "Number of trees", String.valueOf(quantity)));
    }
    if (category.equals("airport")) {
      var available =
          object(object(donations.summary(donor.get("id")).get("entitlements")).get(category));
      long remaining = edit == null ? ((Number) available.get("remaining")).longValue() : reserved;
      if (remaining < 1)
        throw new Failure(409, "此項權益暫無可兌換額度 / No available allowance for this reward");
      quantity = Math.toIntExact(remaining);
      String accountName = string(submitted, "stAccountName").trim();
      Validation.require(
          !accountName.isBlank()
              && accountName.length() <= 150
              && !accountName.matches("(?s).*[\\x00-\\x1f\\x7f].*"),
          "請填寫 Smart Traveller 註冊帳戶名稱（最多 150 個字元） / Enter your registered Smart Traveller account"
              + " name (up to 150 characters)");
      if (!String.valueOf(remaining).equals(string(submitted, "stQuantity")))
        throw new Failure(
            409,
            "ST 額度已更新，請返回重新確認全部兌換 / ST allowance changed. Start again to confirm all redemptions");
      fields.put(
          "stAccountName",
          field("Smart Traveller 註冊帳戶名稱", "Registered Smart Traveller account name", accountName));
      fields.put(
          "stPoints", field("本次兌換 ST 積分", "ST Points requested", String.valueOf(remaining * 1000)));
    }
    fields.put(
        "quantity", field("使用此項權益次數", "Allowance used for this reward", String.valueOf(quantity)));
    if (List.of("airport", "ticket").contains(category)
        || list(cfg.get("items")).stream()
            .map(Application::object)
            .anyMatch(
                i -> category.equals(i.get("category")) && Boolean.TRUE.equals(i.get("enabled")))) {
      var item =
          list(cfg.get("items")).stream()
              .map(Application::object)
              .filter(
                  i ->
                      Objects.equals(i.get("id"), b.get("itemId"))
                          && category.equals(i.get("category"))
                          && Boolean.TRUE.equals(i.get("enabled")))
              .findFirst()
              .orElseThrow(() -> new Failure(400, "Select an available item"));
      fields.put("reward", field("兌換項目", "Reward", item.get("title")));
      if (category.equals("ticket"))
        fields.put("mode", field("兌換方式", "Redemption type", item.get("mode")));
    }
    String now = Store.now(),
        donorId = (String) donor.get("id"),
        name = (string(donor, "prefix") + " " + string(donor, "english_name")).trim();
    int redeemQuantity = quantity;
    store.transaction(
        () -> {
          if (edit == null) donations.reserve(donorId, category, redeemQuantity);
          else
            Validation.require(
                redeemQuantity == reserved, "Editing cannot change the reserved quantity");
          if (!deliveryAddress.isBlank()) {
            if (profileAddress.isBlank() || addressAction.equals("replace"))
              store.update("UPDATE donors SET address=? WHERE id=?", deliveryAddress, donorId);
            else if (!deliveryAddress.equals(profileAddress))
              store.update(
                  "INSERT OR IGNORE INTO donor_addresses (donor_id,address,created_at) VALUES"
                      + " (?,?,?)",
                  donorId,
                  deliveryAddress,
                  now);
          }
          store.update(
              "UPDATE donors SET revision=revision+1,updated_at=? WHERE id=?", now, donorId);
          if (edit != null) {
            fields.put("updatedAt", field("最後修改時間", "Last edited at", now));
            store.update(
                "UPDATE reward_requests SET fields=?,revision=revision+1 WHERE id=? AND"
                    + " status='pending' AND revision=?",
                JSON.writeValueAsString(fields),
                edit.get("id"),
                edit.get("revision"));
          } else {
            store.update(
                "INSERT INTO reward_requests"
                    + " (id,receipt,name,email,category,donor_id,fields,submitted_at,status) VALUES"
                    + " (?,?,?,?,?,?,?,?, 'pending')",
                id,
                UUID.randomUUID().toString(),
                name,
                donor.get("email"),
                category,
                donorId,
                JSON.writeValueAsString(fields),
                now);
            store.update(
                "UPDATE reward_requests SET benefit_version=? WHERE id=?",
                donations.grantUnits(donorId),
                id);
          }
          return null;
        });
    return new RewardSubmission(
        edit == null ? 201 : 200,
        map(
            "id",
            edit == null ? id : edit.get("id"),
            "time",
            edit == null ? now : edit.get("submitted_at"),
            "fields",
            fields,
            "status",
            "pending",
            "donor",
            publicDonor(donorById(donorId))));
  }

  void leafLogo(HttpExchange e, String method, Map<String, String> p, Map<String, Object> user)
      throws Exception {
    if (user == null) throw new Failure(401, "Sign in required");
    var donor = own(user);
    if (method.equals("GET")) {
      String donorId = Validation.id(p.get("donorId")), key = p.getOrDefault("key", "");
      if (!auth.admin(user) && (donor == null || !donorId.equals(donor.get("id"))))
        throw new Failure(403, "Forbidden");
      if (!key.matches("[0-9a-f-]{36}\\.(png|jpg)")) throw new Failure(404, "Not found");
      var file = store.object("leaf-logos/" + donorId + "/" + key);
      if (!Files.isRegularFile(file)) throw new Failure(404, "Not found");
      e.getResponseHeaders().set("Cache-Control", "private, no-store");
      bytes(e, 200, Files.readAllBytes(file), mime(key));
      return;
    }
    if (!method.equals("POST")) throw new Failure(405, "Method not allowed");
    auth.sameOrigin(e);
    if (donor == null) throw new Failure(403, "Donor profile required");
    var file = multipart(e).get("file");
    Validation.require(
        file != null && file.bytes.length > 0 && file.bytes.length <= 2 * 1024 * 1024,
        "Logo must be PNG or JPG, up to 2 MB");
    String ext = imageExtension(file.bytes, true);
    try (var input =
        javax.imageio.ImageIO.createImageInputStream(new ByteArrayInputStream(file.bytes))) {
      var readers = javax.imageio.ImageIO.getImageReaders(input);
      Validation.require(readers.hasNext(), "Invalid logo image");
      var reader = readers.next();
      try {
        reader.setInput(input);
        Validation.require(
            reader.getWidth(0) <= 10000 && reader.getHeight(0) <= 10000,
            "Logo dimensions too large");
      } finally {
        reader.dispose();
      }
    }
    String key = UUID.randomUUID() + "." + ext;
    store.put("leaf-logos/" + donor.get("id") + "/" + key, file.bytes);
    json(e, 201, map("key", key));
  }

  static Map<String, Object> field(String zh, String en, Object value) {
    return map("label", map("zh", zh, "en", en), "value", value);
  }

  record Part(String filename, byte[] bytes) {
    String text() {
      return new String(bytes, StandardCharsets.UTF_8);
    }
  }

  static Map<String, Part> multipart(HttpExchange e) throws IOException {
    String type = e.getRequestHeaders().getFirst("Content-Type");
    if (type == null || !type.startsWith("multipart/form-data"))
      throw new Failure(400, "Invalid upload");
    var match =
        java.util.regex.Pattern.compile("boundary=(?:\"([^\"]+)\"|([^;\\s]+))").matcher(type);
    if (!match.find()) throw new Failure(400, "Missing multipart boundary");
    String boundary = match.group(1) != null ? match.group(1) : match.group(2);
    if (boundary.length() > 200) throw new Failure(400, "Invalid boundary");
    String raw = new String(body(e), StandardCharsets.ISO_8859_1), delimiter = "--" + boundary;
    var parts = new HashMap<String, Part>();
    int start = raw.indexOf(delimiter);
    if (start != 0) throw new Failure(400, "Invalid multipart body");
    while (start >= 0) {
      int after = start + delimiter.length();
      if (raw.startsWith("--", after)) break;
      if (!raw.startsWith("\r\n", after)) throw new Failure(400, "Invalid multipart body");
      int headEnd = raw.indexOf("\r\n\r\n", after + 2);
      if (headEnd < 0 || headEnd - after > 8192) throw new Failure(400, "Invalid upload headers");
      int end = raw.indexOf("\r\n" + delimiter, headEnd + 4);
      if (end < 0) throw new Failure(400, "Invalid upload");
      String header = raw.substring(after + 2, headEnd);
      var name =
          java.util.regex.Pattern.compile("(?:^|;)\\s*name=\"([^\"]+)\"")
              .matcher(
                  header.substring(
                      header.toLowerCase(Locale.ROOT).indexOf("content-disposition:")));
      if (!name.find()) throw new Failure(400, "Invalid upload field");
      var file = java.util.regex.Pattern.compile("filename=\"([^\"]*)\"").matcher(header);
      String filename = file.find() ? file.group(1) : null;
      String key = name.group(1);
      if (parts.containsKey(key)) throw new Failure(400, "Duplicate upload field");
      parts.put(
          key,
          new Part(
              filename, raw.substring(headEnd + 4, end).getBytes(StandardCharsets.ISO_8859_1)));
      start = end + 2;
    }
    return parts;
  }

  static String imageExtension(byte[] data, boolean photo) {
    if (data.length >= 8
        && Arrays.equals(
            Arrays.copyOf(data, 8), new byte[] {(byte) 137, 80, 78, 71, 13, 10, 26, 10}))
      return "png";
    if (data.length >= 3
        && (data[0] & 255) == 255
        && (data[1] & 255) == 216
        && (data[2] & 255) == 255) return "jpg";
    if (!photo) {
      String head =
          new String(Arrays.copyOf(data, Math.min(data.length, 12)), StandardCharsets.ISO_8859_1);
      if (head.startsWith("RIFF") && head.length() == 12 && head.endsWith("WEBP")) return "webp";
      if (head.startsWith("GIF87a") || head.startsWith("GIF89a")) return "gif";
    }
    throw new Failure(400, photo ? "Use PNG or JPG only" : "Use PNG, JPG, WebP or GIF");
  }

  void images(
      HttpExchange e, String path, String method, Map<String, String> p, Map<String, Object> user)
      throws Exception {
    if (path.startsWith("/media/") && method.equals("GET")) {
      String key = path.substring(7);
      if (!key.matches("[0-9a-f-]{36}\\.(png|jpg|webp|gif)")) throw new Failure(404, "Not found");
      var file = store.object("reward-covers/" + key);
      if (!Files.exists(file)) throw new Failure(404, "Not found");
      e.getResponseHeaders().set("Cache-Control", "public, max-age=31536000, immutable");
      bytes(e, 200, Files.readAllBytes(file), mime(key));
      return;
    }
    boolean photo = path.equals("/api/donors/photo");
    if (photo && method.equals("GET")) {
      String id = Validation.id(p.get("id"));
      var d = auth.admin(user) ? donorById(id) : own(user);
      if (d == null || !id.equals(d.get("id"))) throw new Failure(403, "Forbidden");
      if (d.get("photo_key") == null || !Files.exists(store.object((String) d.get("photo_key"))))
        throw new Failure(404, "Not found");
      e.getResponseHeaders().set("Cache-Control", "private, no-store");
      bytes(
          e,
          200,
          Files.readAllBytes(store.object((String) d.get("photo_key"))),
          mime((String) d.get("photo_key")));
      return;
    }
    if (!method.equals("POST") || !photo && !path.equals("/api/covers"))
      throw new Failure(405, "Method not allowed");
    if (photo) {
      auth.sameOrigin(e);
      if (user == null) throw new Failure(401, "Sign in required");
    } else admin(e, user, true);
    var parts = multipart(e);
    var file = parts.get("file");
    Validation.require(
        file != null
            && file.filename() != null
            && file.bytes.length > 0
            && file.bytes.length <= 10 * 1024 * 1024,
        "Select an image under 10 MB");
    String ext = imageExtension(file.bytes, photo),
        key = (photo ? "donor-photos/" : "reward-covers/") + UUID.randomUUID() + "." + ext;
    if (!photo) {
      store.put(key, file.bytes);
      json(e, 201, map("url", "/media/" + key.substring("reward-covers/".length())));
      return;
    }
    Validation.require(parts.containsKey("id") && parts.containsKey("revision"), "Invalid donor");
    String id = Validation.id(parts.get("id").text());
    int revision;
    try {
      revision = Integer.parseInt(parts.get("revision").text());
    } catch (Exception ex) {
      throw new Failure(400, "Invalid revision");
    }
    var d = auth.admin(user) ? donorById(id) : own(user);
    if (!auth.admin(user) && (d == null || !id.equals(d.get("id"))))
      throw new Failure(403, "Forbidden");
    if (d == null) throw new Failure(404, "Donor not found");
    if (number(d.get("revision")) != revision)
      throw new Failure(409, "Profile changed. Reload before uploading.");
    store.put(key, file.bytes);
    int changed =
        store.update(
            "UPDATE donors SET photo_key=?,revision=revision+1,updated_at=? WHERE id=? AND"
                + " revision=?",
            key,
            Store.now(),
            id,
            revision);
    if (changed == 0) {
      store.delete(key);
      throw new Failure(409, "Profile changed. Reload before uploading.");
    }
    store.delete((String) d.get("photo_key"));
    json(e, 200, map("donor", publicDonor(donorById(id))));
  }
}
