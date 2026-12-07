# HKVC Donation Management System

Bilingual donor and administration portals for HKVC / HKICF. Java 17 provides the HTTP server, authentication and business rules. SQLite and uploaded files are stored on the Railway persistent volume.

## Structure

- `Application.java`: routes, profile management and validated reward submission services.
- `BenefitConfirmation.java`: complete benefit confirmation, atomic writes and retry protection.
- `Donations.java`: donation accounting, rolling monthly eligibility and entitlement history.
- `DonorImport.java`: Excel / CSV preview and import with duplicate-upload protection.
- `Auth.java`: administrator / donor roles, scrypt password hashes and independent tab sessions.
- `Store.java`: database migrations, transactions, savepoints and file storage.
- `Concerts.java`, `StRedemptions.java`, `TreeAdoptions.java`: independent concert rules, ST evidence and individual tree links.
- `Memberships.java`: permanent `HKVC` + 10-digit membership identifiers and sponsor publication.
- `lib/portal.html`, `lib/admin.html`: Traditional Chinese / English views.
- `public/`: campaign assets. Third-party source notices remain with their respective files.

## Donation rules

- **One Off Donor:** each individual payment grants one core allowance per full HK$5,000. Smaller payments are not combined.
- **Monthly Donor:** unconsumed contributions accumulate within a rolling 12 months. Each completed HK$5,000 is counted once; expired unconsumed contributions cannot combine with a later payment. Already-issued benefits and historical records are retained.
- Tree and ST allowances are independent. One ST allowance provides 1,000 ST Points; the server calculates the total and validates the registered account name.
- Certificates are limited to one per donor. Leaf size and production are confirmed by the team; the donor interface does not display a leaf quantity.
- New core benefits require explicit Yes / No confirmation. Previous choices and form details are suggestions only. The final confirmation commits the complete available core-benefit set in one transaction.
- Pending requests can be edited without consuming another allowance. Declining a pending request does not restore the allowance; the decline time is retained.
- Concerts use administrator-defined donation bands and publication settings. Additional gifts use administrator-assigned quantities. Sponsor cards are display-only until offers are supplied; membership identification is not merchant discount validation.

The import template records **this payment**, not a replacement cumulative total. Blank profile cells preserve existing details. Re-uploading the same import does not add money again. Only the latest original donation may be corrected. Earlier entries, corrections, redemptions and declines remain recorded. Monetary values use integer minor units internally.

## Deployment

Repository: `techleave/donation-system`, branch `main`.

Railway project: `c752a01e-f99a-47f8-a101-5a616f000ef7`; service: `18406847-ad2d-425e-9378-ab71e3d77384`; production environment: `41dd874a-d00e-4bb4-8cdc-c11eff1390a7`.

Build with JDK 17+ and Maven 3.9+: `mvn -B package`. Start with `java -XX:MaxRAMPercentage=70 -jar target/donation-system.jar`. Docker builds and runs the executable JAR. Health endpoint: `/health`.

| Variable | Purpose |
| --- | --- |
| `PORT` | HTTP port, normally 8080 |
| `DATA_DIR` | Persistent directory, `/data` on Railway |
| `PUBLIC_URL` | Exact public HTTPS origin for origin validation and secure cookies |
| `ADMIN_EMAIL` | Initial administrator email |
| `INITIAL_ADMIN_PASSWORD` | Initial administrator password, used only when no administrator exists |

Run one replica with the persistent volume mounted at `/data`. The database is `/data/donate.sqlite`; uploaded files are under `/data/objects`. Do not remove the volume when updating code. Keep credentials, runtime databases, backups and uploaded personal data out of source control. Existing credentials and donor records survive migrations and restarts.

## Verification

After building, run the relevant isolated suites:

```sh
python3 tests/audit_regressions.py
python3 tests/donor_experience.py
python3 tests/latest_donation_benefits.py
python3 tests/single_donation_allowances.py
python3 tests/automatic_waiver_habits.py
python3 tests/st_and_manual_rewards.py
python3 tests/concerts.py
python3 tests/tab_sessions.py
python3 tests/login_portals.py
node tests/donor_logic_ui.js
node tests/st_reward_ui.js
node tests/interface_rendering.js
```

`tests/donor_experience_ui.py` verifies the real browser flow using an isolated JVM and database; set `TEST_CHROMIUM` to a local Chromium executable. The suites do not mutate production data. Earlier migration fixtures retain compatibility coverage for the previous database and password formats.
