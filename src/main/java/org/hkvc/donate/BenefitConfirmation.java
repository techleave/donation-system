package org.hkvc.donate;

import static org.hkvc.donate.Application.*;

import java.util.*;

/** Commits a complete donor choice set atomically and makes retries safe. */
final class BenefitConfirmation {
  private final Application app;
  private final Store store;

  BenefitConfirmation(Application app) throws Exception {
    this.app = app;
    this.store = app.store;
    store.exec(
        "CREATE TABLE IF NOT EXISTS benefit_confirmations (id TEXT PRIMARY KEY, donor_id TEXT NOT"
            + " NULL REFERENCES donors(id) ON DELETE CASCADE, fingerprint TEXT NOT NULL, created_at"
            + " TEXT NOT NULL)");
  }

  Map<String, Object> confirm(Map<String, Object> user, Map<String, Object> body) throws Exception {
    if (user == null) throw new Failure(401, "Sign in required");
    var donor = app.own(user);
    if (donor == null) throw new Failure(403, "Donor sign-in required");
    String donorId = (String) donor.get("id");
    String operation = Validation.id(body.get("operationId"));
    String fingerprint = Auth.digest(JSON.writeValueAsString(body));
    return store.transaction(
        () -> {
          var previous = store.one("SELECT * FROM benefit_confirmations WHERE id=?", operation);
          if (previous != null) {
            if (!donorId.equals(previous.get("donor_id"))
                || !fingerprint.equals(previous.get("fingerprint"))) {
              throw new Failure(409, "Confirmation identifier already used");
            }
            return map(
                "confirmationId", operation, "donor", app.publicDonor(app.donorById(donorId)));
          }
          var config = object(app.getContent().get("published"));
          var order =
              list(config.get("categories")).stream()
                  .map(Application::object)
                  .filter(
                      c ->
                          Donations.guidedCategory(string(c, "id"))
                              && Boolean.TRUE.equals(c.get("enabled"))
                              && !Boolean.TRUE.equals(c.get("archived")))
                  .sorted(Comparator.comparingInt(c -> number(c.get("order"))))
                  .toList();
          var entitlements = object(app.donations.summary(donorId).get("entitlements"));
          var expected = new LinkedHashMap<String, Integer>();
          for (var category : order) {
            String id = string(category, "id");
            int remaining = number(object(entitlements.get(id)).get("remaining"));
            if (remaining > 0) expected.put(id, remaining);
          }
          var choices = new LinkedHashMap<String, Map<String, Object>>();
          var requestIds = new HashSet<String>();
          var submitted = list(body.get("selections"));
          Validation.require(
              !submitted.isEmpty() && submitted.size() <= 4, "Confirm each available benefit");
          for (Object raw : submitted) {
            var choice = object(raw);
            String category = string(choice, "category");
            String requestId = Validation.id(choice.get("requestId"));
            Validation.require(
                !choices.containsKey(category) && requestIds.add(requestId),
                "Duplicate benefit choice");
            Validation.require(
                List.of("yes", "no").contains(string(choice, "choice")),
                "Choose Yes or No for each benefit");
            choices.put(category, choice);
          }
          if (!choices.keySet().equals(expected.keySet())) {
            throw new Failure(409, "權益已更新，請確認四項選擇 / Benefits changed. Review all four choices.");
          }
          String initialAddress = string(donor, "address");
          for (var entry : expected.entrySet()) {
            String category = entry.getKey();
            int quantity = entry.getValue();
            var choice = choices.get(category);
            String requestId = string(choice, "requestId");
            if (store.one("SELECT id FROM reward_requests WHERE id=?", requestId) != null) {
              throw new Failure(409, "Request identifier already used");
            }
            if ("no".equals(choice.get("choice"))) {
              Validation.require(
                  number(choice.get("quantity")) == quantity, "Confirm all remaining allowances");
              app.forfeitReward(
                  user,
                  map(
                      "requestId",
                      requestId,
                      "category",
                      category,
                      "quantity",
                      quantity,
                      "all",
                      true));
            } else {
              var fields = object(choice.get("fields"));
              if (category.equals("tree")) {
                Validation.require(
                    String.valueOf(quantity).equals(string(fields, "leaves")),
                    "Confirm all available trees");
              }
              if (category.equals("airport")) {
                Validation.require(
                    String.valueOf(quantity).equals(string(fields, "stQuantity")),
                    "Confirm all available ST Points");
              }
              String baseline = string(choice, "addressBaseline");
              if (baseline.equals(initialAddress))
                baseline = string(app.donorById(donorId), "address");
              app.submitReward(
                  user,
                  map(
                      "requestId",
                      requestId,
                      "category",
                      category,
                      "itemId",
                      choice.get("itemId"),
                      "fields",
                      fields,
                      "addressAction",
                      choice.get("addressAction"),
                      "addressBaseline",
                      baseline));
            }
          }
          store.update(
              "INSERT INTO benefit_confirmations VALUES (?,?,?,?)",
              operation,
              donorId,
              fingerprint,
              Store.now());
          return map("confirmationId", operation, "donor", app.publicDonor(app.donorById(donorId)));
        });
  }
}
