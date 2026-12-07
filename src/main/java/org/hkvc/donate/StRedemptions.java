package org.hkvc.donate;

import static org.hkvc.donate.Application.*;

import com.sun.net.httpserver.HttpExchange;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Private, versioned evidence of manually fulfilled Smart Traveller redemptions. */
final class StRedemptions {
  final Application app;
  final Store store;

  StRedemptions(Application app) throws Exception {
    this.app = app;
    store = app.store;
    store.exec(
        "CREATE TABLE IF NOT EXISTS st_fulfilments (id TEXT PRIMARY KEY,request_id TEXT NOT NULL"
            + " REFERENCES reward_requests(id) ON DELETE CASCADE,revision INTEGER NOT NULL,note"
            + " TEXT NOT NULL,reference TEXT NOT NULL,mime TEXT NOT NULL,evidence BLOB NOT"
            + " NULL,actor TEXT NOT NULL,created_at TEXT NOT NULL,UNIQUE(request_id,revision))");
  }

  Map<String, Object> request(String id, Map<String, Object> user) throws Exception {
    var r = store.one("SELECT * FROM reward_requests WHERE id=? AND category='airport'", id);
    if (r == null) throw new Failure(404, "ST request not found");
    var d = app.own(user);
    if (!app.auth.admin(user) && (d == null || !d.get("id").equals(r.get("donor_id"))))
      throw new Failure(403, "Forbidden");
    return r;
  }

  List<Map<String, Object>> records(String requestId) throws Exception {
    var rows =
        store.all(
            "SELECT id,revision,note,reference,created_at AS completedAt FROM st_fulfilments WHERE"
                + " request_id=? ORDER BY revision DESC",
            requestId);
    for (var r : rows) r.put("receiptUrl", "/api/st-receipt?id=" + r.get("id"));
    return rows;
  }

  List<Map<String, Object>> profile(Object donorId) throws Exception {
    var out = new ArrayList<Map<String, Object>>();
    for (var r :
        store.all(
            "SELECT id,fields,status,submitted_at FROM reward_requests WHERE donor_id=? AND"
                + " category='airport' AND status<>'forfeited' ORDER BY submitted_at DESC,id",
            donorId)) {
      var f = object(JSON.readValue((String) r.get("fields"), Map.class));
      Object account = f.get("stAccountName");
      String name = account instanceof Map ? string(object(account), "value") : "";
      out.add(
          map(
              "requestId",
              r.get("id"),
              "accountName",
              name,
              "points",
              Donations.quantity(f, "airport") * 1000,
              "status",
              r.get("status"),
              "submittedAt",
              r.get("submitted_at"),
              "fulfilments",
              records((String) r.get("id"))));
    }
    return out;
  }

  void handle(
      HttpExchange e,
      String method,
      Map<String, String> p,
      Map<String, Object> user,
      boolean receipt)
      throws Exception {
    if (user == null) throw new Failure(401, "Sign in required");
    if (receipt) {
      if (!method.equals("GET")) throw new Failure(405, "Method not allowed");
      var r =
          store.one(
              "SELECT request_id,mime,evidence FROM st_fulfilments WHERE id=?",
              Validation.id(p.get("id")));
      if (r == null) throw new Failure(404, "Receipt not found");
      request((String) r.get("request_id"), user);
      e.getResponseHeaders().set("Cache-Control", "private, no-store");
      e.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
      e.getResponseHeaders()
          .set(
              "Content-Disposition",
              "attachment; filename=\"ST-redemption-receipt."
                  + ("application/pdf".equals(r.get("mime"))
                      ? "pdf"
                      : "image/png".equals(r.get("mime")) ? "png" : "jpg")
                  + "\"");
      bytes(e, 200, (byte[]) r.get("evidence"), (String) r.get("mime"));
      return;
    }
    if (method.equals("GET")) {
      String id = Validation.id(p.get("requestId"));
      var r = request(id, user);
      json(
          e,
          200,
          map(
              "requestId",
              id,
              "status",
              r.get("status"),
              "fields",
              JSON.readValue((String) r.get("fields"), Map.class),
              "fulfilments",
              records(id)));
      return;
    }
    if (!method.equals("POST")) throw new Failure(405, "Method not allowed");
    app.admin(e, user, true);
    var parts = multipart(e);
    Validation.require(
        parts.containsKey("requestId") && parts.containsKey("revision"), "Invalid ST request");
    String id = Validation.id(parts.get("requestId").text());
    var r = request(id, user);
    Validation.require(
        List.of("pending", "complete").contains(r.get("status")), "Request is inactive");
    int revision;
    try {
      revision = Integer.parseInt(parts.get("revision").text());
    } catch (Exception ex) {
      throw new Failure(400, "Invalid revision");
    }
    var history = records(id);
    int current = history.isEmpty() ? 0 : number(history.get(0).get("revision"));
    if (revision != current)
      throw new Failure(409, "兌換記錄已更新，請重新開啟 / Redemption updated. Reopen before saving.");
    String note = parts.containsKey("note") ? parts.get("note").text().trim() : "",
        reference = parts.containsKey("reference") ? parts.get("reference").text().trim() : "";
    Validation.require(
        note.length() <= 2000
            && reference.length() <= 200
            && !reference.matches("(?s).*[\\x00-\\x1f].*"),
        "Invalid fulfilment details");
    var file = parts.get("file");
    Validation.require(
        file != null && file.bytes().length > 0 && file.bytes().length <= 10 * 1024 * 1024,
        "請上傳 PNG、JPG 或 PDF 憑證（上限 10 MB） / Upload a PNG, JPG or PDF receipt, up to 10 MB");
    byte[] data = file.bytes();
    String mime;
    if (new String(Arrays.copyOf(data, Math.min(5, data.length)), StandardCharsets.US_ASCII)
        .equals("%PDF-")) mime = "application/pdf";
    else {
      String ext = imageExtension(data, true);
      try {
        Validation.require(
            javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(data)) != null,
            "Invalid receipt image");
      } catch (java.io.IOException ex) {
        throw new Failure(400, "Invalid receipt image");
      }
      mime = ext.equals("png") ? "image/png" : "image/jpeg";
    }
    String recordId = UUID.randomUUID().toString(), now = Store.now(), contentType = mime;
    store.transaction(
        () -> {
          store.update(
              "INSERT INTO st_fulfilments VALUES (?,?,?,?,?,?,?,?,?)",
              recordId,
              id,
              current + 1,
              note,
              reference,
              contentType,
              data,
              user.get("id"),
              now);
          store.update("UPDATE reward_requests SET status='complete' WHERE id=?", id);
          store.update(
              "UPDATE donors SET revision=revision+1,updated_at=? WHERE id=?",
              now,
              r.get("donor_id"));
          return null;
        });
    json(e, 200, map("ok", true, "fulfilments", records(id)));
  }
}
