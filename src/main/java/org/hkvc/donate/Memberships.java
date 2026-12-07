package org.hkvc.donate;

import static org.hkvc.donate.Application.*;

import com.sun.net.httpserver.HttpExchange;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;

/** Stable donor membership identities and independently published partner logos. */
final class Memberships {
  final Application app;
  final Store store;
  final SecureRandom random = new SecureRandom();

  Memberships(Application app) throws Exception {
    this.app = app;
    store = app.store;
    store.exec(
        "CREATE TABLE IF NOT EXISTS donor_memberships (donor_id TEXT PRIMARY KEY REFERENCES"
            + " donors(id) ON DELETE CASCADE,code TEXT NOT NULL UNIQUE CHECK(length(code)=14 AND"
            + " substr(code,1,4)='HKVC'),created_at TEXT NOT NULL)");
    store.exec(
        "CREATE TABLE IF NOT EXISTS sponsor_partners (id TEXT PRIMARY KEY,name TEXT NOT"
            + " NULL,name_en TEXT NOT NULL,logo TEXT NOT NULL,published INTEGER NOT NULL"
            + " CHECK(published IN (0,1)),sort_order INTEGER NOT NULL,revision INTEGER NOT"
            + " NULL,created_at TEXT NOT NULL,updated_at TEXT NOT NULL)");
  }

  String codeIfExists(Object donorId) throws Exception {
    var r = store.one("SELECT code FROM donor_memberships WHERE donor_id=?", donorId);
    return r == null ? "" : (String) r.get("code");
  }

  String code(Object donorId) throws Exception {
    String existing = codeIfExists(donorId);
    if (!existing.isBlank()) return existing;
    for (int attempt = 0; attempt < 100; attempt++) {
      var value = new StringBuilder("HKVC");
      for (int digit = 0; digit < 10; digit++) value.append(random.nextInt(10));
      int inserted =
          store.update(
              "INSERT OR IGNORE INTO donor_memberships VALUES (?,?,?)",
              donorId,
              value.toString(),
              Store.now());
      if (inserted == 1) return value.toString();
      existing = codeIfExists(donorId);
      if (!existing.isBlank()) return existing;
    }
    throw new Failure(503, "暫時未能產生會員碼，請重試 / Unable to generate a membership code. Please retry.");
  }

  Map<String, Object> partner(String id, boolean published) throws Exception {
    var r =
        store.one(
            "SELECT * FROM sponsor_partners WHERE id=?" + (published ? " AND published=1" : ""),
            id);
    if (r == null) throw new Failure(404, "合作伙伴暫未開放 / Partner is not available");
    return partnerData(r);
  }

  Map<String, Object> partnerData(Map<String, Object> r) {
    return map(
        "id",
        r.get("id"),
        "name",
        r.get("name"),
        "nameEn",
        r.get("name_en"),
        "logo",
        r.get("logo"),
        "published",
        number(r.get("published")) == 1,
        "order",
        r.get("sort_order"),
        "revision",
        r.get("revision"));
  }

  void member(
      HttpExchange e, String method, Map<String, String> p, Map<String, Object> user, boolean qr)
      throws Exception {
    if (user == null) throw new Failure(401, "Sign in required");
    if (!method.equals("GET")) throw new Failure(405, "Method not allowed");
    var donor = app.own(user);
    if (donor == null) throw new Failure(403, "請以捐款者帳號登入 / Please sign in with a donor account");
    for (String key : List.of("donorId", "id"))
      if (p.containsKey(key) && !donor.get("id").equals(p.get(key)))
        throw new Failure(403, "Forbidden");
    Map<String, Object> sponsor = null;
    if (p.containsKey("sponsorId")) sponsor = partner(Validation.id(p.get("sponsorId")), true);
    String value = code(donor.get("id"));
    if (qr) {
      e.getResponseHeaders().set("Cache-Control", "private, no-store");
      bytes(
          e,
          200,
          TreeAdoptions.svg(value).getBytes(StandardCharsets.UTF_8),
          "image/svg+xml; charset=utf-8");
      return;
    }
    String name =
        string(donor, "english_name").isBlank()
            ? string(donor, "chinese_name")
            : string(donor, "english_name");
    String title = string(donor, "prefix");
    if (!title.isBlank()) name = title + " " + name;
    json(
        e,
        200,
        map(
            "code",
            value,
            "name",
            name,
            "donorId",
            donor.get("id"),
            "photoUrl",
            donor.get("photo_key") == null
                ? null
                : "/api/donors/photo?id=" + donor.get("id") + "&v=" + donor.get("revision"),
            "sponsor",
            sponsor));
  }

  void sponsors(HttpExchange e, String method, Map<String, String> p, Map<String, Object> user)
      throws Exception {
    if (user == null) throw new Failure(401, "Sign in required");
    if (method.equals("GET")) {
      boolean admin = "1".equals(p.get("admin"));
      if (admin) app.admin(e, user, false);
      var out = new ArrayList<Map<String, Object>>();
      for (var row :
          store.all(
              "SELECT * FROM sponsor_partners"
                  + (admin ? "" : " WHERE published=1")
                  + " ORDER BY sort_order,created_at,id")) out.add(partnerData(row));
      json(e, 200, map("sponsors", out));
      return;
    }
    app.admin(e, user, true);
    var b = bodyJson(e);
    String id = Validation.id(b.get("id"));
    int revision =
        Validation.integer(b.get("revision"), 0, Integer.MAX_VALUE - 1, "Invalid revision");
    if (method.equals("DELETE")) {
      int changed =
          store.update("DELETE FROM sponsor_partners WHERE id=? AND revision=?", id, revision);
      if (changed == 0)
        throw new Failure(409, "合作伙伴資料已更新，請重新載入 / Partner changed. Reload before deleting.");
      json(e, 200, map("ok", true));
      return;
    }
    if (!method.equals("POST")) throw new Failure(405, "Method not allowed");
    String name = string(b, "name").trim(),
        nameEn = string(b, "nameEn").trim(),
        logo = string(b, "logo").trim();
    Validation.require(
        name.length() <= 120
            && nameEn.length() <= 120
            && (!name.isBlank() || !nameEn.isBlank())
            && !name.matches("(?s).*[\\x00-\\x1f].*")
            && !nameEn.matches("(?s).*[\\x00-\\x1f].*"),
        "請填寫合作伙伴名稱 / Enter a partner name");
    Validation.require(logo.isBlank() || Validation.image(logo), "Invalid logo URL");
    Validation.require(b.get("published") instanceof Boolean, "Invalid publication state");
    boolean live = Boolean.TRUE.equals(b.get("published"));
    Validation.require(!live || !logo.isBlank(), "上線前請上傳 Logo / Upload a logo before publishing");
    int order = Validation.integer(b.get("order"), 0, 9999, "Invalid partner order");
    var old = store.one("SELECT revision FROM sponsor_partners WHERE id=?", id);
    if (old == null && revision != 0 || old != null && number(old.get("revision")) != revision)
      throw new Failure(409, "合作伙伴資料已更新，請重新載入 / Partner changed. Reload before saving.");
    String now = Store.now();
    if (old == null) {
      Validation.require(
          ((Number) store.one("SELECT COUNT(*) AS count FROM sponsor_partners").get("count"))
                  .longValue()
              < 100,
          "最多可新增 100 個合作伙伴 / Up to 100 partners");
      store.update(
          "INSERT INTO sponsor_partners VALUES (?,?,?,?,?,?,1,?,?)",
          id,
          name,
          nameEn,
          logo,
          live ? 1 : 0,
          order,
          now,
          now);
    } else
      store.update(
          "UPDATE sponsor_partners SET"
              + " name=?,name_en=?,logo=?,published=?,sort_order=?,revision=revision+1,updated_at=?"
              + " WHERE id=? AND revision=?",
          name,
          nameEn,
          logo,
          live ? 1 : 0,
          order,
          now,
          id,
          revision);
    json(e, 200, map("sponsor", partner(id, false)));
  }
}
