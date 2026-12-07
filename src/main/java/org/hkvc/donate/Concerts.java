package org.hkvc.donate;

import static org.hkvc.donate.Application.*;

import com.sun.net.httpserver.HttpExchange;
import java.util.*;

/** Concerts have their own publication state, donation bands and ticket ledger. */
final class Concerts {
  final Application app;
  final Store store;

  Concerts(Application app) throws Exception {
    this.app = app;
    store = app.store;
    store.exec(
        "CREATE TABLE IF NOT EXISTS concert_events (id TEXT PRIMARY KEY,data TEXT NOT NULL,revision"
            + " INTEGER NOT NULL,created_at TEXT NOT NULL,updated_at TEXT NOT NULL)");
    store.exec(
        "CREATE TABLE IF NOT EXISTS concert_responses (id TEXT PRIMARY KEY,event_id TEXT NOT NULL"
            + " REFERENCES concert_events(id),donor_id TEXT NOT NULL REFERENCES donors(id) ON"
            + " DELETE CASCADE,kind TEXT NOT NULL,quantity INTEGER NOT NULL,status TEXT NOT"
            + " NULL,note TEXT NOT NULL,created_at TEXT NOT NULL,updated_at TEXT NOT NULL)");
    store.exec(
        "CREATE INDEX IF NOT EXISTS concert_response_owner ON"
            + " concert_responses(event_id,donor_id)");
    store.exec(
        "CREATE TABLE IF NOT EXISTS concert_reviews (id TEXT PRIMARY KEY,response_id TEXT NOT NULL"
            + " REFERENCES concert_responses(id) ON DELETE CASCADE,status TEXT NOT NULL,actor TEXT"
            + " NOT NULL,created_at TEXT NOT NULL)");
  }

  Map<String, Object> data(Map<String, Object> row) throws Exception {
    var c = object(JSON.readValue((String) row.get("data"), Map.class));
    c.put("id", row.get("id"));
    c.put("revision", row.get("revision"));
    c.put("updatedAt", row.get("updated_at"));
    return c;
  }

  Map<String, Object> event(String id) throws Exception {
    var row = store.one("SELECT * FROM concert_events WHERE id=?", id);
    if (row == null) throw new Failure(404, "Concert not found");
    return data(row);
  }

  long earned(Map<String, Object> c, String donor) throws Exception {
    long donation = app.donations.total(donor), result = 0;
    for (Object raw : list(c.get("tiers"))) {
      var tier = object(raw);
      long min = ((Number) tier.get("minMinor")).longValue();
      Object max = tier.get("maxMinor");
      if (donation >= min && (max == null || donation <= ((Number) max).longValue()))
        result = number(tier.get("tickets"));
    }
    return result;
  }

  Map<String, Object> balance(Map<String, Object> c, String donor) throws Exception {
    var row =
        store.one(
            "SELECT COALESCE(SUM(quantity),0) AS used FROM concert_responses WHERE event_id=? AND"
                + " donor_id=? AND kind IN ('redeem','decline') AND status NOT IN"
                + " ('rejected','cancelled')",
            c.get("id"),
            donor);
    long total = earned(c, donor), used = ((Number) row.get("used")).longValue();
    return map("earned", total, "used", used, "remaining", Math.max(0, total - used));
  }

  static String bounded(Map<String, Object> b, String key, int max) {
    String s = string(b, key).trim();
    Validation.require(s.length() <= max, "Text too long: " + key);
    return s;
  }

  Map<String, Object> validate(Map<String, Object> b) {
    String title = bounded(b, "title", 150),
        titleEn = bounded(b, "titleEn", 150),
        cover = bounded(b, "cover", 2000);
    Validation.require(!title.isBlank() || !titleEn.isBlank(), "請填寫音樂會名稱 / Enter a concert title");
    Validation.require(cover.isBlank() || Validation.image(cover), "Invalid cover URL");
    String date = bounded(b, "eventDate", 40);
    Validation.require(
        date.isBlank() || date.matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}(:\\d{2})?"),
        "Invalid event date");
    if (!date.isBlank())
      try {
        java.time.LocalDateTime.parse(date);
      } catch (Exception ex) {
        throw new Failure(400, "Invalid event date");
      }
    if (Boolean.TRUE.equals(b.get("published")))
      Validation.require(
          !date.isBlank() && !string(b, "venue").isBlank() && !cover.isBlank(),
          "上線前請填寫封面、日期時間及地點 / Add a cover, date, time and venue before publishing");
    var tiers = new ArrayList<Map<String, Object>>();
    long last = -1;
    boolean open = false;
    for (Object raw : list(b.get("tiers"))) {
      var t = object(raw);
      long min = Donations.money(t.get("min")),
          max =
              string(t, "max").isBlank() && t.get("max") == null || "".equals(t.get("max"))
                  ? -1
                  : Donations.money(t.get("max"));
      int tickets = Validation.integer(t.get("tickets"), 0, 10000, "Enter a whole ticket quantity");
      Validation.require(
          !open && min > last && (max < 0 || max >= min),
          "捐款區間不可重疊 / Donation bands must not overlap");
      tiers.add(map("minMinor", min, "maxMinor", max < 0 ? null : max, "tickets", tickets));
      last = max;
      open = max < 0;
    }
    Validation.require(!tiers.isEmpty() && tiers.size() <= 30, "Add 1–30 donation bands");
    Validation.require(b.get("published") instanceof Boolean, "Invalid publication state");
    return map(
        "title",
        title,
        "titleEn",
        titleEn,
        "description",
        bounded(b, "description", 6000),
        "descriptionEn",
        bounded(b, "descriptionEn", 6000),
        "venue",
        bounded(b, "venue", 300),
        "eventDate",
        date,
        "cover",
        cover,
        "published",
        b.get("published"),
        "tiers",
        tiers);
  }

  void events(HttpExchange e, String method, Map<String, String> p, Map<String, Object> user)
      throws Exception {
    if (user == null) throw new Failure(401, "Sign in required");
    boolean admin = app.auth.admin(user);
    if (method.equals("GET")) {
      if ("1".equals(p.get("admin"))) app.admin(e, user, false);
      var result = new ArrayList<Map<String, Object>>();
      var donor = app.own(user);
      for (var row : store.all("SELECT * FROM concert_events ORDER BY created_at DESC,id")) {
        var c = data(row);
        if (admin && "1".equals(p.get("admin")) || Boolean.TRUE.equals(c.get("published"))) {
          if (donor != null) {
            c.put("allowance", balance(c, (String) donor.get("id")));
            c.put(
                "responses",
                store.all(
                    "SELECT id,kind,quantity,status,note,created_at,updated_at FROM"
                        + " concert_responses WHERE event_id=? AND donor_id=? ORDER BY created_at"
                        + " DESC",
                    c.get("id"),
                    donor.get("id")));
          }
          result.add(c);
        }
      }
      json(e, 200, map("events", result));
      return;
    }
    if (!method.equals("POST")) throw new Failure(405, "Method not allowed");
    app.admin(e, user, true);
    var b = bodyJson(e);
    var c = validate(b);
    String id = Validation.id(b.get("id"));
    int revision =
        Validation.integer(b.get("revision"), 0, Integer.MAX_VALUE - 1, "Invalid revision");
    String now = Store.now();
    var old = store.one("SELECT * FROM concert_events WHERE id=?", id);
    if (old == null && revision != 0 || old != null && number(old.get("revision")) != revision)
      throw new Failure(409, "Concert changed. Reload before saving.");
    store.transaction(
        () -> {
          if (old == null)
            store.update(
                "INSERT INTO concert_events VALUES (?,?,1,?,?)",
                id,
                JSON.writeValueAsString(c),
                now,
                now);
          else
            store.update(
                "UPDATE concert_events SET data=?,revision=revision+1,updated_at=? WHERE id=? AND"
                    + " revision=?",
                JSON.writeValueAsString(c),
                now,
                id,
                revision);
          return null;
        });
    json(e, 200, map("event", event(id)));
  }

  void responses(HttpExchange e, String method, Map<String, String> p, Map<String, Object> user)
      throws Exception {
    if (user == null) throw new Failure(401, "Sign in required");
    boolean admin = app.auth.admin(user);
    var donor = app.own(user);
    if (method.equals("GET")) {
      var rows =
          admin
              ? store.all(
                  "SELECT r.*,d.english_name,d.chinese_name,d.email,d.phone FROM concert_responses"
                      + " r JOIN donors d ON d.id=r.donor_id ORDER BY r.created_at DESC,r.id LIMIT"
                      + " 51 OFFSET ?",
                  offset(p))
              : store.all(
                  "SELECT * FROM concert_responses WHERE donor_id=? ORDER BY created_at DESC,id"
                      + " LIMIT 51 OFFSET ?",
                  donor.get("id"),
                  offset(p));
      for (var r : rows) {
        var c = event((String) r.get("event_id"));
        r.put("title", c.get("title"));
        r.put("titleEn", c.get("titleEn"));
        r.put(
            "reviews",
            store.all(
                "SELECT status,created_at FROM concert_reviews WHERE response_id=? ORDER BY"
                    + " created_at",
                r.get("id")));
      }
      json(e, 200, map("responses", rows.stream().limit(50).toList(), "hasMore", rows.size() > 50));
      return;
    }
    app.auth.sameOrigin(e);
    var b = bodyJson(e);
    String id = Validation.id(b.get("id"));
    if (method.equals("PATCH")) {
      var old = store.one("SELECT * FROM concert_responses WHERE id=?", id);
      if (old == null) throw new Failure(404, "Response not found");
      String status = string(b, "status"), before = string(old, "status");
      if (!admin
          && (donor == null
              || !donor.get("id").equals(old.get("donor_id"))
              || !status.equals("cancelled"))) throw new Failure(403, "Forbidden");
      if (!status.equals(before)) {
        Validation.require(
            !old.get("kind").equals("decline")
                && (before.equals("pending")
                        && List.of("approved", "rejected", "cancelled").contains(status)
                    || admin && before.equals("approved") && status.equals("complete")),
            "Response changed. Reload before reviewing.");
        String now = Store.now();
        store.transaction(
            () -> {
              store.update(
                  "UPDATE concert_responses SET status=?,updated_at=? WHERE id=? AND status=?",
                  status,
                  now,
                  id,
                  before);
              store.update(
                  "INSERT INTO concert_reviews VALUES (?,?,?,?,?)",
                  UUID.randomUUID().toString(),
                  id,
                  status,
                  user.get("id"),
                  now);
              return null;
            });
      }
      json(e, 200, map("ok", true));
      return;
    }
    if (!method.equals("POST")) throw new Failure(405, "Method not allowed");
    if (donor == null) throw new Failure(403, "Donor sign-in required");
    String eventId = Validation.id(b.get("eventId")),
        kind = string(b, "kind"),
        note = bounded(b, "note", 2000);
    Validation.require(List.of("redeem", "decline", "extra").contains(kind), "Invalid response");
    int qty = Validation.integer(b.get("quantity"), 0, 10000, "Invalid ticket quantity");
    var previous = store.one("SELECT * FROM concert_responses WHERE id=?", id);
    if (previous != null) {
      if (!donor.get("id").equals(previous.get("donor_id"))
          || !eventId.equals(previous.get("event_id"))
          || !kind.equals(previous.get("kind"))
          || number(previous.get("quantity")) != qty
          || !note.equals(previous.get("note")))
        throw new Failure(409, "Response identifier already used");
      json(e, 200, map("response", previous));
      return;
    }
    var c = event(eventId);
    if (!Boolean.TRUE.equals(c.get("published")))
      throw new Failure(409, "此音樂會尚未開放 / Concert is offline");
    String donorId = (String) donor.get("id");
    long remaining = ((Number) balance(c, donorId).get("remaining")).longValue();
    if (kind.equals("extra")) {
      Validation.require(qty >= 1 && qty <= 50, "請填寫額外門票數量（1–50） / Enter 1–50 additional tickets");
      Validation.require(
          store.one(
                  "SELECT id FROM concert_responses WHERE event_id=? AND donor_id=? AND"
                      + " kind='redeem' AND status NOT IN ('rejected','cancelled')",
                  eventId,
                  donorId)
              != null,
          "Redeem your complimentary tickets first");
    } else if (kind.equals("redeem"))
      Validation.require(qty >= 1 && qty <= remaining, "超出可兌換票數 / Not enough tickets available");
    else {
      Validation.require(
          qty == remaining, "票額已更新，請重新載入 / Ticket allowance changed. Reload before declining");
      if (qty == 0
          && store.one(
                  "SELECT id FROM concert_responses WHERE event_id=? AND donor_id=? AND"
                      + " kind='decline'",
                  eventId,
                  donorId)
              != null) throw new Failure(409, "Already declined");
    }
    String now = Store.now(), status = kind.equals("decline") ? "declined" : "pending";
    store.transaction(
        () -> {
          store.update(
              "INSERT INTO concert_responses VALUES (?,?,?,?,?,?,?,?,?)",
              id,
              eventId,
              donorId,
              kind,
              qty,
              status,
              note,
              now,
              now);
          store.update(
              "INSERT INTO concert_reviews VALUES (?,?,?,?,?)",
              UUID.randomUUID().toString(),
              id,
              status,
              user.get("id"),
              now);
          return null;
        });
    json(e, 201, map("response", store.one("SELECT * FROM concert_responses WHERE id=?", id)));
  }
}
