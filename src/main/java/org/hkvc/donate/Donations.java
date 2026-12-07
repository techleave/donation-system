package org.hkvc.donate;

import static org.hkvc.donate.Application.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Donations are money; each reward has its own lifetime allowance and usage. */
final class Donations {
  final Store store;

  Donations(Store store) throws Exception {
    this.store = store;
    if (store.all("PRAGMA table_info(donors)").stream()
        .noneMatch(c -> "donor_type".equals(c.get("name"))))
      store.exec("ALTER TABLE donors ADD COLUMN donor_type TEXT NOT NULL DEFAULT 'one_off'");
    store.exec(
        "CREATE TABLE IF NOT EXISTS donation_entry_corrections (entry_id TEXT PRIMARY KEY"
            + " REFERENCES donation_entries(id) ON DELETE CASCADE,amount_minor INTEGER NOT"
            + " NULL,updated_at TEXT NOT NULL)");
    store.exec(
        "CREATE TABLE IF NOT EXISTS donation_correction_history (id TEXT PRIMARY KEY,donor_id TEXT"
            + " NOT NULL REFERENCES donors(id) ON DELETE CASCADE,entry_id TEXT NOT"
            + " NULL,before_minor INTEGER NOT NULL,after_minor INTEGER NOT NULL,actor TEXT NOT"
            + " NULL,created_at TEXT NOT NULL)");
    store.exec(
        "CREATE TABLE IF NOT EXISTS manual_reward_allowances (donor_id TEXT NOT NULL REFERENCES"
            + " donors(id) ON DELETE CASCADE,category TEXT NOT NULL,total INTEGER NOT NULL"
            + " CHECK(total>=0),updated_at TEXT NOT NULL,PRIMARY KEY(donor_id,category))");
    store.exec(
        "CREATE TABLE IF NOT EXISTS reward_forfeitures (id TEXT PRIMARY KEY,donor_id TEXT NOT NULL"
            + " REFERENCES donors(id) ON DELETE CASCADE,category TEXT NOT NULL,quantity INTEGER NOT"
            + " NULL CHECK(quantity>0),created_at TEXT NOT NULL)");
    store.exec(
        "CREATE INDEX IF NOT EXISTS reward_forfeitures_owner ON"
            + " reward_forfeitures(donor_id,category,created_at)");
    if (store.all("PRAGMA table_info(reward_requests)").stream()
        .noneMatch(c -> "benefit_version".equals(c.get("name"))))
      store.exec(
          "ALTER TABLE reward_requests ADD COLUMN benefit_version INTEGER NOT NULL DEFAULT 0");
    store.exec(
        "CREATE TABLE IF NOT EXISTS donation_reward_basis (entry_id TEXT PRIMARY KEY REFERENCES"
            + " donation_entries(id) ON DELETE CASCADE,basis_minor INTEGER NOT NULL,highest_step"
            + " INTEGER NOT NULL)");
    store.exec(
        "CREATE TABLE IF NOT EXISTS donation_reward_grants (operation_id TEXT PRIMARY KEY"
            + " REFERENCES donation_correction_history(id) ON DELETE CASCADE,donor_id TEXT NOT NULL"
            + " REFERENCES donors(id) ON DELETE CASCADE,units INTEGER NOT NULL"
            + " CHECK(units>0),created_at TEXT NOT NULL)");
    store.exec(
        "CREATE TABLE IF NOT EXISTS reward_automatic_waivers (request_id TEXT PRIMARY KEY"
            + " REFERENCES reward_requests(id) ON DELETE CASCADE,donation_entry_id TEXT NOT NULL"
            + " REFERENCES donation_entries(id) ON DELETE CASCADE,preference_id TEXT NOT NULL"
            + " REFERENCES reward_forfeitures(id),created_at TEXT NOT NULL)");
    if (store.one("SELECT name FROM runtime_migrations WHERE name='donation-entitlements-v1'")
        != null) {
      initMonthlyWindow();
      initMonthlyCorrectionPolicy();
      return;
    }
    // Keep a recoverable copy before introducing the new accounting tables.
    var backup =
        store.root.resolve("before-donation-entitlements-" + UUID.randomUUID() + ".sqlite");
    store.exec("VACUUM INTO '" + backup.toString().replace("'", "''") + "'");
    store.transaction(
        () -> {
          store.exec(
              "CREATE TABLE donation_balances (donor_id TEXT PRIMARY KEY REFERENCES donors(id) ON"
                  + " DELETE CASCADE,total_minor INTEGER NOT NULL CHECK(total_minor>=0))");
          store.exec(
              "CREATE TABLE donation_entries (id TEXT PRIMARY KEY,donor_id TEXT NOT NULL REFERENCES"
                  + " donors(id) ON DELETE CASCADE,amount_minor INTEGER NOT NULL,delta_minor"
                  + " INTEGER NOT NULL,total_minor INTEGER NOT NULL,donated_on TEXT NOT"
                  + " NULL,created_at TEXT NOT NULL,source TEXT NOT NULL)");
          store.exec(
              "CREATE INDEX donation_entries_donor ON donation_entries(donor_id,created_at)");
          store.exec(
              "CREATE INDEX IF NOT EXISTS reward_requests_donor ON reward_requests(donor_id)");
          store.update(
              "INSERT INTO runtime_migrations VALUES ('donation-entitlements-v1',?)", Store.now());
          return null;
        });
    initMonthlyWindow();
    initMonthlyCorrectionPolicy();
  }

  void initMonthlyWindow() throws Exception {
    store.exec(
        "CREATE TABLE IF NOT EXISTS monthly_window_carry (donor_id TEXT PRIMARY KEY REFERENCES"
            + " donors(id) ON DELETE CASCADE,legacy_units INTEGER NOT NULL,replayed_units INTEGER"
            + " NOT NULL)");
    if (store.one("SELECT name FROM runtime_migrations WHERE name='monthly-window-12-v1'") != null)
      return;
    store.transaction(
        () -> {
          for (var d : store.all("SELECT id FROM donors WHERE donor_type='monthly'")) {
            var id = d.get("id");
            long legacy =
                ((Number)
                            store
                                .one(
                                    "SELECT COALESCE(SUM(CASE WHEN e.source='manual-total-only'"
                                        + " THEN 0 ELSE"
                                        + " COALESCE(b.basis_minor,c.amount_minor,e.delta_minor)"
                                        + " END),0) AS total FROM donation_entries e LEFT JOIN"
                                        + " donation_reward_basis b ON b.entry_id=e.id LEFT JOIN"
                                        + " donation_entry_corrections c ON c.entry_id=e.id WHERE"
                                        + " e.donor_id=? AND e.source<>'admin-correction'",
                                    id)
                                .get("total"))
                        .longValue()
                    / 500000;
            store.update(
                "INSERT OR IGNORE INTO monthly_window_carry VALUES (?,?,?)",
                id,
                legacy,
                monthlyReplay(id, 0, LocalDate.now(java.time.ZoneId.of("Asia/Hong_Kong"))));
          }
          store.update(
              "INSERT INTO runtime_migrations VALUES ('monthly-window-12-v1',?)", Store.now());
          return null;
        });
  }

  void initMonthlyCorrectionPolicy() throws Exception {
    store.exec(
        "CREATE TABLE IF NOT EXISTS monthly_correction_carry (donor_id TEXT PRIMARY KEY REFERENCES"
            + " donors(id) ON DELETE CASCADE,issued_units INTEGER NOT NULL,replayed_units INTEGER"
            + " NOT NULL)");
    store.exec(
        "CREATE TABLE IF NOT EXISTS monthly_earned_high_water (donor_id TEXT PRIMARY KEY REFERENCES"
            + " donors(id) ON DELETE CASCADE,units INTEGER NOT NULL)");
    if (store.one("SELECT name FROM runtime_migrations WHERE name='monthly-corrections-v2'")
        != null) return;
    store.transaction(
        () -> {
          for (var d : store.all("SELECT id FROM donors WHERE donor_type='monthly'")) {
            var id = d.get("id");
            long legacy = monthlyReplay(id, 0, today(), false);
            var carry = store.one("SELECT * FROM monthly_window_carry WHERE donor_id=?", id);
            if (carry != null)
              legacy =
                  ((Number) carry.get("legacy_units")).longValue()
                      + Math.max(0, legacy - ((Number) carry.get("replayed_units")).longValue());
            legacy += grantUnits(id);
            store.update(
                "INSERT OR IGNORE INTO monthly_correction_carry VALUES (?,?,?)",
                id,
                legacy,
                monthlyReplay(id, 0, today(), true));
            store.update(
                "INSERT OR IGNORE INTO monthly_earned_high_water VALUES (?,?)", id, legacy);
          }
          store.update(
              "INSERT INTO runtime_migrations VALUES ('monthly-corrections-v2',?)", Store.now());
          return null;
        });
  }

  static LocalDate today() {
    return LocalDate.now(java.time.ZoneId.of("Asia/Hong_Kong"));
  }

  // Consume each HK$5,000 once. Unused money expires after 12 months; issued benefits never expire.
  long monthlyReplay(Object id, long additional, LocalDate additionalDate) throws Exception {
    return monthlyReplay(id, additional, additionalDate, false);
  }

  long monthlyReplay(Object id, long additional, LocalDate additionalDate, boolean effective)
      throws Exception {
    var rows =
        store.all(
            "SELECT "
                + (effective
                    ? "COALESCE(c.amount_minor,e.delta_minor)"
                    : "COALESCE(b.basis_minor,c.amount_minor,e.delta_minor)")
                + " AS amount,CASE WHEN length(e.donated_on)=10 THEN e.donated_on ELSE"
                + " substr(e.created_at,1,10) END AS day FROM donation_entries e LEFT JOIN"
                + " donation_reward_basis b ON b.entry_id=e.id LEFT JOIN donation_entry_corrections"
                + " c ON c.entry_id=e.id WHERE e.donor_id=? AND e.source NOT IN"
                + " ('admin-correction','manual-total-only') ORDER BY day,e.created_at,e.rowid",
            id);
    if (additional > 0) rows.add(map("amount", additional, "day", additionalDate.toString()));
    rows.sort(java.util.Comparator.comparing(r -> String.valueOf(r.get("day"))));
    var dates = new ArrayDeque<LocalDate>();
    var amounts = new ArrayDeque<Long>();
    long remainder = 0, earned = 0;
    for (var r : rows) {
      LocalDate day = LocalDate.parse(String.valueOf(r.get("day")));
      if (effective && day.isAfter(today())) continue;
      while (!dates.isEmpty() && !dates.peekFirst().isAfter(day.minusMonths(12))) {
        dates.removeFirst();
        remainder -= amounts.removeFirst();
      }
      long amount = Math.max(0, ((Number) r.get("amount")).longValue());
      if (amount == 0) continue;
      dates.addLast(day);
      amounts.addLast(amount);
      remainder += amount;
      long units = remainder / 500000;
      earned += units;
      long consume = units * 500000;
      remainder -= consume;
      while (consume > 0) {
        long first = amounts.removeFirst();
        if (first <= consume) {
          dates.removeFirst();
          consume -= first;
        } else {
          amounts.addFirst(first - consume);
          consume = 0;
        }
      }
    }
    return earned;
  }

  Map<String, Object> templates(Object id) throws Exception {
    var out = new LinkedHashMap<String, Object>();
    for (var r :
        store.all(
            "SELECT category,fields FROM reward_requests WHERE donor_id=? AND status NOT IN"
                + " ('cancelled','rejected') ORDER BY submitted_at,rowid",
            id)) {
      var fields = object(JSON.readValue((String) r.get("fields"), Map.class));
      if (fields.keySet().stream()
          .anyMatch(
              k ->
                  !List.of(
                          "quantity",
                          "waiverMethod",
                          "donationAmount",
                          "donationDate",
                          "stPointsDeclined")
                      .contains(k))) out.put((String) r.get("category"), fields);
    }
    return out;
  }

  static long money(Object value) {
    try {
      String text = String.valueOf(value).trim();
      Validation.require(
          !text.contains(",") || text.matches("[0-9]{1,3}(,[0-9]{3})+(\\.[0-9]{1,2})?"),
          "Invalid thousands separators in donation amount");
      var n = new BigDecimal(text.replace(",", "")).setScale(2, RoundingMode.UNNECESSARY);
      Validation.require(
          n.signum() >= 0 && n.compareTo(new BigDecimal("1000000000")) <= 0,
          "Enter an HKD amount between 0 and 1,000,000,000, with at most two decimal places");
      return n.movePointRight(2).longValueExact();
    } catch (Failure f) {
      throw f;
    } catch (Exception e) {
      throw new Failure(400, "Invalid donation amount");
    }
  }

  static String date(Object value) {
    String s = String.valueOf(value).trim();
    for (var format :
        List.of(
            DateTimeFormatter.ISO_LOCAL_DATE,
            DateTimeFormatter.ofPattern("d/M/uuuu")
                .withResolverStyle(java.time.format.ResolverStyle.STRICT)))
      try {
        LocalDate parsed = LocalDate.parse(s, format);
        Validation.require(
            !parsed.isAfter(today()), "捐款日期不可晚於今天 / Donation date cannot be in the future");
        return parsed.toString();
      } catch (java.time.format.DateTimeParseException ignored) {
      }
    throw new Failure(400, "Donation date must be YYYY-MM-DD or DD/MM/YYYY");
  }

  long total(Object id) throws Exception {
    var row = store.one("SELECT total_minor FROM donation_balances WHERE donor_id=?", id);
    return row == null ? 0 : ((Number) row.get("total_minor")).longValue();
  }

  static long quantity(Map<String, Object> fields, String category) {
    Object raw = fields.get(category.equals("tree") ? "leaves" : "quantity");
    if (raw instanceof Map<?, ?> f) raw = f.get("value");
    try {
      long n = new BigDecimal(String.valueOf(raw)).longValueExact();
      if (n >= 1 && n <= 10000000) return n;
    } catch (Exception ignored) {
    }
    return 1; // Historical requests without a quantity represent one redemption.
  }

  Map<String, Object> summary(Object id) throws Exception {
    long total = total(id);
    boolean monthly = monthly(id);
    long qualifyingDonations = qualifyingUnits(id, monthly, 0);
    boolean eligible = qualifyingDonations > 0;
    var donor = store.one("SELECT points FROM donors WHERE id=?", id);
    long awarded = donor == null ? 0 : Math.max(0, ((Number) donor.get("points")).longValue());
    long points = total / 500000 * 1000 + awarded, units = points / 1000;
    var used = new HashMap<String, Long>();
    var redeemedCounts = new HashMap<String, Long>();
    for (var r :
        store.all(
            "SELECT category,fields,status FROM reward_requests WHERE donor_id=? AND status NOT IN"
                + " ('cancelled','rejected','forfeited')",
            id)) {
      String category = (String) r.get("category");
      var fields = object(JSON.readValue((String) r.get("fields"), Map.class));
      used.merge(category, quantity(fields, category), Long::sum);
      if (List.of("approved", "complete").contains(r.get("status")))
        redeemedCounts.merge(category, quantity(fields, category), Long::sum);
    }
    var rewards = new LinkedHashMap<String, Object>();
    var categoryIds = new LinkedHashSet<String>(Validation.CATEGORIES);
    var content = store.one("SELECT published FROM site_content WHERE id=1");
    if (content != null) {
      var config = object(JSON.readValue((String) content.get("published"), Map.class));
      for (Object raw : list(config.get("categories"))) {
        String category = string(object(raw), "id");
        if (Validation.validCategory(category)) categoryIds.add(category);
      }
    }
    categoryIds.addAll(used.keySet());
    for (var f :
        store.all(
            "SELECT category,SUM(quantity) AS quantity FROM reward_forfeitures WHERE donor_id=?"
                + " GROUP BY category",
            id))
      used.merge((String) f.get("category"), ((Number) f.get("quantity")).longValue(), Long::sum);
    for (String category : categoryIds) {
      long earned = category.equals("ticket") ? (points >= 10000 ? 2 : 1) : units;
      if (guidedCategory(category))
        earned = category.equals("card") ? Math.min(1, qualifyingDonations) : qualifyingDonations;
      if (manualCategory(category)) {
        var grant =
            store.one(
                "SELECT total FROM manual_reward_allowances WHERE donor_id=? AND category=?",
                id,
                category);
        earned = grant == null ? 0 : ((Number) grant.get("total")).longValue();
      }
      if (guidedCategory(category) && !eligible) earned = 0;
      long redeemed = used.getOrDefault(category, 0L);
      rewards.put(
          category,
          map(
              "earned",
              earned,
              "used",
              redeemed,
              "redeemed",
              redeemedCounts.getOrDefault(category, 0L),
              "remaining",
              Math.max(0, earned - redeemed)));
    }
    return map(
        "benefitGrantVersion",
        grantUnits(id),
        "donorType",
        monthly ? "monthly" : "one_off",
        "benefitEligible",
        eligible,
        "benefitLogic",
        eligible ? 2 : 1,
        "benefitChoices",
        choices(id),
        "benefitTemplates",
        templates(id),
        "qualifyingDonations",
        qualifyingDonations,
        "cumulativeDonation",
        BigDecimal.valueOf(total, 2),
        "cumulativePoints",
        points,
        "awardedPoints",
        awarded,
        "entitlements",
        rewards);
  }

  static String donorType(Object raw) {
    String type = raw == null ? "one_off" : String.valueOf(raw);
    Validation.require(List.of("one_off", "monthly").contains(type), "Invalid donor type");
    return type;
  }

  boolean monthly(Object id) throws Exception {
    var row = store.one("SELECT donor_type FROM donors WHERE id=?", id);
    return row != null && "monthly".equals(row.get("donor_type"));
  }

  long grantUnits(Object id) throws Exception {
    return ((Number)
            store
                .one(
                    "SELECT COALESCE(SUM(units),0) AS units FROM donation_reward_grants WHERE"
                        + " donor_id=?",
                    id)
                .get("units"))
        .longValue();
  }

  // Keep historical total-only entries excluded; new donations follow the existing eligibility
  // rules.
  long qualifyingUnits(Object id, boolean monthly, long additional) throws Exception {
    return qualifyingUnits(
        id, monthly, additional, LocalDate.now(java.time.ZoneId.of("Asia/Hong_Kong")).toString());
  }

  long qualifyingUnits(Object id, boolean monthly, long additional, String date) throws Exception {
    if (monthly) {
      long units =
          monthlyReplay(
              id,
              additional,
              date == null || date.isBlank() ? today() : LocalDate.parse(date),
              true);
      var carry = store.one("SELECT * FROM monthly_correction_carry WHERE donor_id=?", id);
      if (carry != null)
        units =
            ((Number) carry.get("issued_units")).longValue()
                + Math.max(0, units - ((Number) carry.get("replayed_units")).longValue());
      var high = store.one("SELECT units FROM monthly_earned_high_water WHERE donor_id=?", id);
      long issued = high == null ? 0 : ((Number) high.get("units")).longValue();
      units = Math.max(issued, units);
      if (additional == 0 && units > issued)
        store.update(
            "INSERT INTO monthly_earned_high_water VALUES (?,?) ON CONFLICT(donor_id) DO UPDATE SET"
                + " units=MAX(units,excluded.units)",
            id,
            units);
      return units;
    }
    var row =
        store.one(
            "SELECT COALESCE(SUM(CASE WHEN e.source='manual-total-only' THEN 0 ELSE"
                + " COALESCE(b.basis_minor,c.amount_minor,e.delta_minor) END),0) AS"
                + " basis,COALESCE(SUM(CASE WHEN e.source<>'manual-total-only' THEN"
                + " MAX(0,COALESCE(b.basis_minor,c.amount_minor,e.delta_minor))/500000 ELSE 0"
                + " END),0) AS count FROM donation_entries e LEFT JOIN donation_entry_corrections c"
                + " ON c.entry_id=e.id LEFT JOIN donation_reward_basis b ON b.entry_id=e.id WHERE"
                + " e.donor_id=? AND e.source<>'admin-correction'",
            id);
    return (monthly
            ? Math.max(0, ((Number) row.get("basis")).longValue() + additional) / 500000
            : ((Number) row.get("count")).longValue() + Math.max(0, additional) / 500000)
        + grantUnits(id);
  }

  long qualifyingCount(Object id) throws Exception {
    return qualifyingUnits(id, false, 0);
  }

  long recalculateTotal(Object id) throws Exception {
    long total =
        ((Number)
                store
                    .one(
                        "SELECT COALESCE(SUM(COALESCE(c.amount_minor,e.delta_minor)),0) AS total"
                            + " FROM donation_entries e LEFT JOIN donation_entry_corrections c ON"
                            + " c.entry_id=e.id WHERE e.donor_id=? AND"
                            + " e.source<>'admin-correction'",
                        id)
                    .get("total"))
            .longValue();
    Validation.require(total >= 0 && total <= 100000000000L, "Invalid resulting donation total");
    store.update(
        "INSERT INTO donation_balances VALUES (?,?) ON CONFLICT(donor_id) DO UPDATE SET"
            + " total_minor=excluded.total_minor",
        id,
        total);
    return total;
  }

  Map<String, Object> choices(Object id) throws Exception {
    var choices = new LinkedHashMap<String, Object>();
    // Existing submitted and declined choices remain valid across upgrades and restarts.
    for (var r :
        store.all(
            "SELECT r.category,r.fields,r.status,r.submitted_at,r.benefit_version FROM"
                + " reward_requests r LEFT JOIN reward_automatic_waivers a ON a.request_id=r.id"
                + " WHERE r.donor_id=? AND r.status NOT IN ('cancelled','rejected') AND"
                + " a.request_id IS NULL ORDER BY r.submitted_at,r.rowid",
            id)) {
      String category = (String) r.get("category");
      if (!guidedCategory(category)) continue;
      choices.put(
          category,
          map(
              "grantVersion",
              r.get("benefit_version"),
              "choice",
              "forfeited".equals(r.get("status")) ? "no" : "yes",
              "savedAt",
              r.get("submitted_at"),
              "fields",
              JSON.readValue((String) r.get("fields"), Map.class)));
    }
    return choices;
  }

  void correct(String operation, String donorId, String entryId, long amount, String actor)
      throws Exception {
    var repeated = store.one("SELECT * FROM donation_correction_history WHERE id=?", operation);
    if (repeated != null) {
      if (!donorId.equals(repeated.get("donor_id"))
          || !entryId.equals(repeated.get("entry_id"))
          || amount != ((Number) repeated.get("after_minor")).longValue())
        throw new Failure(409, "Donation operation identifier already used");
      return;
    }
    var entry =
        store.one(
            "SELECT e.*,COALESCE(c.amount_minor,e.delta_minor) AS effective_minor FROM"
                + " donation_entries e LEFT JOIN donation_entry_corrections c ON c.entry_id=e.id"
                + " WHERE e.id=? AND e.donor_id=?",
            entryId,
            donorId);
    if (entry == null) throw new Failure(404, "Donation record not found");
    Validation.require(
        !"admin-correction".equals(entry.get("source"))
            && ((Number) entry.get("delta_minor")).longValue() >= 0,
        "Choose an original donation record to correct");
    var latest = latestEntry(donorId);
    if (latest == null || !entryId.equals(latest.get("id")))
      throw new Failure(409, "只可修改最新一筆捐款，較早的記錄不可修改 / Only the latest donation can be edited");
    boolean isMonthly = monthly(donorId);
    long earnedBefore = isMonthly ? qualifyingUnits(donorId, true, 0) : 0;
    long before = ((Number) entry.get("effective_minor")).longValue(),
        after = total(donorId) + amount - before;
    Validation.require(after >= 0 && after <= 100000000000L, "Invalid resulting donation total");
    String now = Store.now();
    // Freeze the prior eligibility basis and grant only thresholds never reached before.
    var basis = store.one("SELECT * FROM donation_reward_basis WHERE entry_id=?", entryId);
    long
        highest =
            basis == null ? before / 500000 : ((Number) basis.get("highest_step")).longValue(),
        step = amount / 500000,
        added = Math.max(0, step - highest);
    store.update(
        "INSERT INTO donation_correction_history VALUES (?,?,?,?,?,?,?)",
        operation,
        donorId,
        entryId,
        before,
        amount,
        actor,
        now);
    if (basis == null)
      store.update(
          "INSERT INTO donation_reward_basis VALUES (?,?,?)",
          entryId,
          "manual-total-only".equals(entry.get("source")) ? 0 : before,
          Math.max(highest, step));
    else
      store.update(
          "UPDATE donation_reward_basis SET highest_step=? WHERE entry_id=?",
          Math.max(highest, step),
          entryId);

    store.update(
        "INSERT INTO donation_entry_corrections VALUES (?,?,?) ON CONFLICT(entry_id) DO UPDATE SET"
            + " amount_minor=excluded.amount_minor,updated_at=excluded.updated_at",
        entryId,
        amount,
        now);
    store.update(
        "INSERT INTO donation_entries VALUES (?,?,?,?,?,?,?,?)",
        operation,
        donorId,
        after,
        amount - before,
        after,
        entry.get("donated_on"),
        now,
        "admin-correction");
    store.update(
        "INSERT INTO donation_balances VALUES (?,?) ON CONFLICT(donor_id) DO UPDATE SET"
            + " total_minor=excluded.total_minor",
        donorId,
        after);
    recalculateTotal(donorId);
    if (isMonthly) added = Math.max(0, qualifyingUnits(donorId, true, 0) - earnedBefore);
    if (added > 0)
      store.update(
          "INSERT INTO donation_reward_grants VALUES (?,?,?,?)", operation, donorId, added, now);
    store.update("UPDATE donors SET revision=revision+1,updated_at=? WHERE id=?", now, donorId);
  }

  Map<String, Object> latestEntry(Object donorId) throws Exception {
    return store.one(
        "SELECT id FROM donation_entries WHERE donor_id=? AND source<>'admin-correction' ORDER BY"
            + " created_at DESC,rowid DESC LIMIT 1",
        donorId);
  }

  static boolean guidedCategory(String category) {
    return List.of("tree", "airport", "card", "gift66e7d1f75cda4ddd93ef092ecfa59178")
        .contains(category);
  }

  static boolean manualCategory(String category) {
    return Validation.validCategory(category)
        && !guidedCategory(category)
        && !category.equals("ticket");
  }

  void reserve(Object donorId, String category, int quantity) throws Exception {
    var summary = summary(donorId);
    var reward = object(object(summary.get("entitlements")).get(category));
    if (((Number) reward.get("remaining")).longValue() < quantity)
      throw new Failure(
          409, "此項權益剩餘次數不足 / No remaining allowance for this reward. Reload your profile.");
  }

  /** Set a cumulative snapshot, never add the snapshot to a previous total. */
  boolean snapshot(
      String id, String donorId, long amount, String date, String source, boolean allowDecrease)
      throws Exception {
    var previous = store.one("SELECT * FROM donation_entries WHERE id=?", id);
    if (previous != null) {
      if (!donorId.equals(previous.get("donor_id"))
          || ((Number) previous.get("amount_minor")).longValue() != amount
          || !date.equals(previous.get("donated_on")))
        throw new Failure(409, "Donation operation identifier already used");
      return false;
    }
    long before = total(donorId);
    if (amount == before) return false;
    if (amount < before && !allowDecrease) return false;
    store.update(
        "INSERT INTO donation_entries VALUES (?,?,?,?,?,?,?,?)",
        id,
        donorId,
        amount,
        amount - before,
        amount,
        date,
        Store.now(),
        source);
    store.update(
        "INSERT INTO donation_balances VALUES (?,?) ON CONFLICT(donor_id) DO UPDATE SET"
            + " total_minor=excluded.total_minor",
        donorId,
        amount);
    recalculateTotal(donorId);
    // New benefits require an explicit choice; historical preferences only prefill the form.
    store.update(
        "UPDATE donors SET revision=revision+1,updated_at=? WHERE id=?", Store.now(), donorId);
    return true;
  }

  static List<Map<String, Object>> csv(String text) {
    var rows = Validation.donorCsv(text);
    var raw = Validation.csv(text);
    var headers = raw.get(0);
    int amount = -1, date = -1;
    for (int i = 0; i < headers.size(); i++) {
      String h = headers.get(i).trim().toLowerCase(Locale.ROOT).replaceAll("[\\s_\\-().]", "");
      if (List.of(
              "cumulativedonation",
              "totaldonated",
              "totaldonation",
              "cumulativedonationhkd",
              "累計捐款",
              "累计捐款",
              "累計捐款總額",
              "累计捐款总额")
          .contains(h)) {
        Validation.require(amount < 0, "Duplicate cumulative donation column");
        amount = i;
      }
      if (List.of("donationdate", "donatedon", "date", "捐款日期").contains(h)) {
        Validation.require(date < 0, "Duplicate donation date column");
        date = i;
      }
    }
    Validation.require(
        amount < 0 || date >= 0, "Include Donation Date when importing Cumulative Donation");
    for (int i = 0; i < rows.size(); i++) {
      var row = rows.get(i);
      if (amount >= 0) {
        String v = raw.get(i + 1).get(amount).trim();
        Validation.require(
            !v.isEmpty(), "CSV row " + (i + 2) + ": cumulative donation is required");
        row.put("donationMinor", money(v));
        row.put("donationDate", date(raw.get(i + 1).get(date)));
      }
    }
    return rows;
  }
}
