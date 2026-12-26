# Expense Tracking, Stage 1 (Receipts) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Shoppers submit receipts with a photo and a split, each fund's treasurer reviews and repays their own part, and the procurement lead can see the team's receipts.

**Architecture:** A new `com.acme.rsvp.finance.expense` package beside the existing finance code, reusing its departments (funds), years, `FinanceAccess` and audit log. A receipt has files and one or more expense lines; each line belongs to one fund and carries its own status. Shopper endpoints live under `/api/expenses`, treasurer endpoints under `/api/finance/{dept}/expenses`. Files are kept on disk in a Docker volume.

**Tech Stack:** Java 21, Spring Boot 3.5, Spring Data JPA, Flyway, Postgres 16, JUnit 5 with Testcontainers and MockMvc; React 18, TypeScript, Vite, Tailwind, TanStack Query.

**Spec:** `docs/superpowers/specs/2026-12-24-expense-tracking-design.md`. Screens: https://claude.ai/artifact/JD6LQwJy3Gr6ckg71kYxHN. This plan covers stage 1 only; stages 2 to 4 get their own plans.

## Global Constraints

- Branch `feature/expense-tracking`. One commit per task. End every commit message with `Co-Authored-By: Claude Fable 5.2 <noreply@anthropic.com>`.
- Next migration is `V44`. No existing migration may be changed.
- Every `/api/finance/**` and `/api/expenses/**` endpoint is closed to `ADMIN`. Every new endpoint gets a row in `server/src/test/java/com/acme/rsvp/config/EndpointAccessTest.java`.
- A secretary (`FMB_SECRETARY`, `NIYAZ_SECRETARY`) is refused on every income endpoint.
- Amounts never appear in logs or email subjects. No real names or amounts in tests.
- Every create, change, approve, send back, payout and void is written with `FinanceAuditService.record(...)`.
- Money is `NUMERIC(10,2)` / `BigDecimal` at scale 2. An amount with more than two decimals is refused, never rounded.
- Files: at most 3 per receipt; JPEG, PNG, WebP or PDF; 5 MB each.
- Wording on screen: "Category" on forms, "Expense categories" as a screen name, "Ingredient categories" for the existing Catalog item. Statuses read "Waiting", "Approved", "Sent back", "Paid", "Approved, nothing to repay".
- The "changed your password" rule applies to `/api/finance/**` as today and **not** to `/api/expenses/**`.
- Spring Data repositories must be top-level interfaces (nested ones are not picked up in this project).
- Backend tests extend `PostgresIntegrationTest` and call the real HTTP layer, in the style of `finance/FinanceTest.java` (helpers `who(roles...)`, `call(...)`, `status(...)`).
- The frontend has no test runner. Frontend tasks are verified by `npm run build`, by `npx tsc --noEmit` showing only the 13 errors already on `main`, and by the click-through listed in the task.
- Frontend screens reuse `web/src/pages/admin/finance/ui.tsx` (`card`, `btn`, `field`, `label`, `table`, `StatusPill`, `Notice`, `Avatar`, `Segmented`, `CountBadge`) and follow the mockups for layout and wording.

## Review Focus

1. **Cents.** Three parts of 33.33, 33.33 and 33.34 on a 100.00 receipt are accepted; 33.33 × 3 is refused; `12.345` is refused. (Task 4.)
2. **A file that is not what it says.** An iPhone HEIC photo, or any other file renamed `.jpg`, is refused with "That file type is not supported. Use a photo (JPEG or PNG) or a PDF." and nothing is stored. (Task 2.)
3. **Doing it twice.** A second payout that includes a line already paid is refused with 409 and pays nothing. Approving a receipt that is already approved changes nothing. (Tasks 5 and 6.)
4. **Someone else's receipt.** A shopper asking for another shopper's receipt or file by id gets 404, not 403 and not the data. (Task 4.)
5. **An event that goes away.** Deleting a thaali or niyaz that has expense lines is refused with 409 "This event has expenses recorded against it." (Task 5.)

## File Structure

```
server/src/main/resources/db/migration/V44__expense_foundation.sql
server/src/main/java/com/acme/rsvp/finance/
  FinanceAccess.java                 (modify: expense capabilities)
  FinanceDepartment.java, FinanceDtos.java, FinanceService.java (modify)
  FinanceUmoor.java                  (new)
  expense/
    ExpenseCategory.java, ExpenseCategoryRepository.java, ExpenseCategoryService.java
    Receipt.java, ReceiptFile.java, ExpenseLine.java, Payout.java  (+ one repository each)
    ExpenseDtos.java                 all request/response records
    ReceiptFileStore.java            disk storage and type checking
    ReceiptService.java              shopper: options, submit, fix, withdraw, mine, team, file access
    ExpenseReviewService.java        treasurer: queue, re-split, approve, send back, reopen
    PayoutService.java               to pay, payout, void, fund-paid, lists, counts
    ExpenseController.java           /api/expenses
    FinanceExpenseController.java    /api/finance/{dept}/expenses, /expense-categories
server/src/test/java/com/acme/rsvp/finance/expense/
  ExpenseAccessTest, ReceiptFileStoreTest, ExpenseCategoryTest, ReceiptSubmitTest,
  ExpenseReviewTest, ExpensePayoutTest
web/src/lib/expenses.ts
web/src/pages/expenses/              MyExpenses, AddReceipt, TeamReceipts, ReceiptCard, PartsEditor
web/src/pages/admin/finance/expenses/ ExpenseShell, ExpenseReview, ExpensePay, ExpenseList,
                                      ExpenseCategories, FundPaidForm
```

---

### Task 1: Schema, roles and access

**Files:**
- Create: `server/src/main/resources/db/migration/V44__expense_foundation.sql`, `finance/FinanceUmoor.java`, the entities and repositories under `finance/expense/` listed above
- Modify: `finance/FinanceAccess.java`, `finance/FinanceDepartment.java`, `finance/FinanceDtos.java`, `finance/FinanceService.java`, `config/WebSecurityConfig.java`
- Test: `finance/expense/ExpenseAccessTest.java`, `config/EndpointAccessTest.java`

**Interfaces — Produces:**

Tables (all ids `BIGSERIAL`, all money `NUMERIC(10,2) CHECK (> 0)`):

| Table | Columns |
|---|---|
| `finance_umoors` | `code` unique, `name`, `active`. Seed `('FAIZ_AL_MAWAID', 'Umoor Faiz al-Mawaid al-Burhaniyah')` |
| `finance_departments` (alter) | add `umoor_id` NOT NULL FK (backfilled), `secretary_role VARCHAR(50)`, `viewer_role VARCHAR(50)`; `pledge_role` becomes nullable. FMB: `secretary_role='FMB_SECRETARY'`. Insert `('NIYAZ', 'Niyaz', pledge NULL, collect 'NIYAZ_TREASURER', secretary 'NIYAZ_SECRETARY', viewer 'FMB_TAKHMEEN')` |
| `roles` (insert) | `SHOPPER` (not protected, "Submits own receipts for repayment"); `FMB_SECRETARY`, `NIYAZ_TREASURER`, `NIYAZ_SECRETARY` (`protected_role = TRUE`) |
| `finance_expense_categories` | `department_id`, `name VARCHAR(60)`, `system_code VARCHAR(20)` null or `OTHER`/`CATERING`/`CLEANING`, `active`, unique on `(department_id, lower(name))`. Seed per fund: Groceries, Kitchen supplies, Thaali containers (FMB) or Containers (Niyaz), Maintenance, Other (`OTHER`), Catering (`CATERING`), Cleaning (`CLEANING`) |
| `finance_receipts` | `submitted_by` FK persons, `store_id` FK `ingredient_stores` null, `store_name VARCHAR(100)` NOT NULL, `purchased_on DATE`, `total`, `note VARCHAR(500)`, `no_repayment BOOLEAN`, `fund_paid BOOLEAN`, `created_at`, `updated_at` |
| `finance_receipt_files` | `receipt_id` FK cascade, `storage_key VARCHAR(100)` unique, `content_type`, `size_bytes`, `original_name VARCHAR(200)` |
| `finance_expense_lines` | `department_id`, `receipt_id` null FK cascade, `source` (`RECEIPT`,`CHARGE`), `event_id` null FK `events` **ON DELETE RESTRICT**, `category_id`, `description VARCHAR(200)`, `amount`, `status` (`WAITING`,`APPROVED`,`SENT_BACK`,`PAID`,`SETTLED`), `payee_person_id` null, `year_id` null, `expense_date DATE` NOT NULL, `sent_back_reason VARCHAR(300)`, `reviewed_by`, `reviewed_at`, `payout_id` null |
| `finance_payouts` | `department_id`, `payee_person_id`, `paid_on`, `method` (`CHECK`,`ZELLE`,`CASH`), `reference VARCHAR(100)`, `amount`, `recorded_by`, `created_at`, `voided_at`, `voided_by`, `void_reason VARCHAR(300)` |

`SETTLED` means approved with nothing to repay (shopper's contribution, or paid from the fund).

```java
// FinanceAccess.Capability gains:
EXPENSE_READ,    // pledge, collect, secretary or viewer role
EXPENSE_REVIEW,  // collect role: review, pay, fund-paid
EXPENSE_CHARGE,  // secretary role (used in stage 2)
EXPENSE_SETUP    // collect or secretary role: categories
// Super Admin has all. READ, PLEDGE, COLLECT, MANAGE keep today's meaning.
// departmentsFor(actor) now returns departments where the actor has READ or EXPENSE_READ.

public record DepartmentDto(String code, String name, boolean canPledge, boolean canCollect, boolean canManage,
    boolean hasIncome, boolean canSeeIncome, boolean canReviewExpenses, boolean canChargeExpenses, boolean canSetupExpenses) {}
// hasIncome = pledge_role is not null. canSeeIncome = has(READ).
```

`FinanceService.years(actor, dept)` requires `EXPENSE_READ` instead of `READ` (a secretary needs the year list; every other income method keeps `READ`).

`WebSecurityConfig`, placed before the `/api/**` ADMIN default:
- `/api/finance/**` → `SUPER_ADMIN, FMB_TAKHMEEN, FMB_TREASURER, FMB_SECRETARY, NIYAZ_TREASURER, NIYAZ_SECRETARY`
- `/api/expenses/files/**` → those six plus `SHOPPER, SHOPPING_COORDINATOR`
- `/api/expenses/**` → `SUPER_ADMIN, SHOPPER, SHOPPING_COORDINATOR`

- [ ] **Step 1: Write the failing tests** in `ExpenseAccessTest`:

```java
@Test void migrationSeedsNiyazFundRolesAndCategories()
// departments.findByCode("NIYAZ") present, pledgeRole null, collectRole "NIYAZ_TREASURER", viewerRole "FMB_TAKHMEEN"
// roles: SHOPPER protected=false; FMB_SECRETARY, NIYAZ_TREASURER, NIYAZ_SECRETARY protected=true
// 7 active categories for FMB, 7 for NIYAZ; exactly one OTHER, one CATERING, one CLEANING each

@Test void secretarySeesTheFundButNoIncome()
// who("FMB_SECRETARY"): GET /departments → 200, lists FMB with canSeeIncome=false, canChargeExpenses=true
// GET /FMB/years → 200;  GET /FMB/years/{id}/families → 403;  GET /FMB/years/{id}/summary → 403
// GET /FMB/years/{id}/checks → 403;  GET /FMB/years/{id}/reminders/preview → 403

@Test void niyazTreasurerSeesOnlyNiyaz()
// who("NIYAZ_TREASURER"): /departments lists NIYAZ only; GET /FMB/years → 403

@Test void janabMayViewNiyazExpensesOnly()
// who("FMB_TAKHMEEN"): access.has(p, niyaz, EXPENSE_READ) true; EXPENSE_REVIEW false; READ (income) false

@Test void adminIsRefusedEverywhereInFinanceAndExpenses()
// who("ADMIN"): GET /api/finance/departments → 403; GET /api/expenses/mine → 403
```

In `EndpointAccessTest` add identities `SHOPPER`, `FMB_SECRETARY`, `NIYAZ_TREASURER`, `NIYAZ_SECRETARY` to `EVERY_IDENTITY` and to `FINANCE` (the last three), treating them as an ordinary member outside finance in `isAllowed`.

- [ ] **Step 2: Run** `cd server && ./gradlew test --tests '*ExpenseAccessTest' --tests '*EndpointAccessTest'`. Expected: FAIL (no NIYAZ department, unknown roles).
- [ ] **Step 3: Write `V44__expense_foundation.sql`**, the entities and repositories, and the `FinanceAccess`, `DepartmentDto`, `FinanceService.years` and `WebSecurityConfig` changes above. Frontend type `FinanceDepartment` is updated in Task 7.
- [ ] **Step 4: Run** `./gradlew test`. Expected: all pass, including the 148 existing tests.
- [ ] **Step 5: Commit** `feat(expenses): schema, Niyaz fund, roles and access rules`.

---

### Task 2: Receipt file storage and deployment plumbing

**Files:**
- Create: `finance/expense/ReceiptFileStore.java`
- Modify: `server/src/main/resources/application.yml`, `web/nginx.conf`, `web/nginx.qa.conf`, `docker-compose.yml`, `docker-compose.dev.yml`, `scripts/backup-prod-db.sh`, `DEPLOYMENT.md`
- Test: `finance/expense/ReceiptFileStoreTest.java` (plain unit test with `@TempDir`)

**Interfaces — Produces:**

```java
@Component
public class ReceiptFileStore {
  public static final long MAX_BYTES = 5L * 1024 * 1024;
  public record Stored(String storageKey, String contentType, long sizeBytes) {}
  /** Checks size and real type (first bytes, not the name), writes the file, returns its key. */
  public Stored save(byte[] bytes) throws IllegalArgumentException;
  public byte[] read(String storageKey);          // NotFoundException if missing
  public void delete(String storageKey);          // no error if already gone
}
```

- Directory from `app.receipts.dir` (env `RECEIPTS_DIR`, default `./data/receipts`). Keys look like `2026/12/<uuid>.jpg`; the extension comes from the detected type.
- Accepted first bytes: JPEG `FF D8 FF`, PNG `89 50 4E 47`, WebP `RIFF....WEBP`, PDF `%PDF`.
- Messages: too large → "That file is larger than 5 MB."; wrong type → "That file type is not supported. Use a photo (JPEG or PNG) or a PDF."
- `application.yml`: `spring.servlet.multipart.max-file-size: 5MB`, `max-request-size: 16MB`. Both nginx files: `client_max_body_size 16m;` in the server block that proxies `/api`.
- Compose: named volume `receipts` mounted at `/data/receipts` on `server`, with `RECEIPTS_DIR=/data/receipts` (production and dev files; QA extends dev).
- `backup-prod-db.sh`: after the database dump, `docker cp rsvp-prod-server-1:/data/receipts - | gzip > "${BACKUP_DIR}/rsvp_prod_receipts_${TIMESTAMP}.tar.gz"`, with the same 30-day cleanup. No extra image is pulled, because Docker Hub is unreachable from the server.
- `DEPLOYMENT.md`: a short "Receipt files" section (where they live, that the backup now covers them, how to restore), and a pre-deploy check: `df -h /` must show at least 5 GB free.

- [ ] **Step 1: Write the failing tests:**

```java
@Test void savesAndReadsBackAJpeg()        // key matches \d{4}/\d{2}/[0-9a-f-]{36}\.jpg; read() equals input
@Test void detectsPngWebpAndPdf()          // extensions .png .webp .pdf, content types image/png image/webp application/pdf
@Test void refusesHeicAndRenamedFiles()    // bytes starting "....ftypheic" and "MZ" → IllegalArgumentException with the wrong-type message; directory stays empty
@Test void refusesOverFiveMegabytes()      // 5 MB + 1 byte → "That file is larger than 5 MB."
@Test void readRefusesKeysOutsideTheDirectory()  // read("../../etc/passwd") → NotFoundException
@Test void deleteIsQuietWhenMissing()
```

- [ ] **Step 2: Run** `./gradlew test --tests '*ReceiptFileStoreTest'`. Expected: FAIL (class missing).
- [ ] **Step 3: Implement `ReceiptFileStore`** and make the configuration, compose, nginx, backup and documentation changes above.
- [ ] **Step 4: Run** `./gradlew test --tests '*ReceiptFileStoreTest'` → PASS. Run `docker compose --env-file ./.env.dev -f docker-compose.dev.yml config >/dev/null` and `docker compose -f docker-compose.yml config >/dev/null` with dummy env values → both exit 0.
- [ ] **Step 5: Commit** `feat(expenses): receipt file storage, upload limits and backup`.

---

### Task 3: Expense categories

**Files:**
- Create: `finance/expense/ExpenseCategoryService.java`, `finance/expense/ExpenseDtos.java`, `finance/expense/FinanceExpenseController.java`
- Test: `finance/expense/ExpenseCategoryTest.java`; rows in `EndpointAccessTest`

**Interfaces — Produces:**

```java
public record CategoryDto(Long id, String name, boolean active, boolean system, boolean other, long uses) {}
public record SaveCategoryRequest(@NotBlank @Size(max = 60) String name, Boolean active) {}

// FinanceExpenseController, base /api/finance
GET    /{dept}/expense-categories            -> List<CategoryDto>   (EXPENSE_READ; all, active first, most used first)
POST   /{dept}/expense-categories            -> CategoryDto         (EXPENSE_SETUP)
PUT    /{dept}/expense-categories/{id}       -> CategoryDto         (EXPENSE_SETUP; rename and/or retire)
DELETE /{dept}/expense-categories/{id}       -> 204                 (EXPENSE_SETUP)

// ExpenseCategoryService, used by later tasks
ExpenseCategory requireUsable(FinanceDepartment d, Long categoryId);  // active, same fund, not CATERING/CLEANING; else IllegalArgumentException
```

Rules: a name already used in the fund (ignoring case) → 400 "A category called X already exists."; a system category cannot be renamed, retired or deleted → 409; a used category cannot be deleted → 409 "This category has been used. Retire it instead."; audit entity `CATEGORY`.

- [ ] **Step 1: Write the failing tests:**

```java
@Test void treasurerAndSecretaryManage_janabOnlyReads()   // POST as FMB_TREASURER 200, FMB_SECRETARY 200, FMB_TAKHMEEN 403; GET as FMB_TAKHMEEN 200
@Test void namesAreUniquePerFundIgnoringCase()            // "groceries" in FMB → 400; "Propane" in FMB then in NIYAZ → both 200
@Test void systemCategoriesAreFixed()                     // PUT and DELETE on Other, Catering, Cleaning → 409
@Test void aUsedCategoryIsRetiredNotDeleted()             // insert one expense line by JDBC; DELETE → 409; PUT active=false → 200
@Test void aFundsCategoriesAreClosedToTheOtherFund()      // NIYAZ_TREASURER on /FMB/expense-categories → 403
```

- [ ] **Step 2: Run** `./gradlew test --tests '*ExpenseCategoryTest'`. Expected: FAIL (404).
- [ ] **Step 3: Implement** the service and the four endpoints.
- [ ] **Step 4: Run** `./gradlew test --tests '*ExpenseCategoryTest' --tests '*EndpointAccessTest'` → PASS.
- [ ] **Step 5: Commit** `feat(expenses): expense categories per fund`.

---

### Task 4: Shopper submits, sees, fixes and withdraws receipts

**Files:**
- Create: `finance/expense/ReceiptService.java`, `finance/expense/ExpenseController.java`
- Modify: `finance/expense/ExpenseDtos.java`
- Test: `finance/expense/ReceiptSubmitTest.java`; rows in `EndpointAccessTest`

**Interfaces — Produces:**

```java
public record PartRequest(String fundCode, Long eventId, @NotNull Long categoryId,
    @Size(max = 200) String description, @NotNull BigDecimal amount) {}
// fundCode is required when eventId is null; with an event the fund follows the event type (THAALI → FMB, NIYAZ → NIYAZ).
public record SaveReceiptRequest(Long storeId, @Size(max = 100) String storeName, @NotNull LocalDate purchasedOn,
    @NotNull BigDecimal total, @Size(max = 500) String note, boolean noRepayment,
    @NotEmpty List<@Valid PartRequest> parts, List<Long> keepFileIds) {}

public record LineDto(Long id, String fundCode, String fundName, Long eventId, String eventLabel, boolean eventCancelled,
    Long categoryId, String categoryName, String description, BigDecimal amount, String status,
    String sentBackReason, LocalDate paidOn) {}
public record FileDto(Long id, String contentType, long sizeBytes) {}
public record ReceiptDto(Long id, Long shopperId, String shopperName, String storeName, LocalDate purchasedOn,
    BigDecimal total, String note, boolean noRepayment, boolean fundPaid, boolean locked,
    List<LineDto> lines, List<FileDto> files, Instant createdAt) {}
public record MineDto(BigDecimal waiting, BigDecimal approved, List<ReceiptDto> open, List<ReceiptDto> done) {}
public record OptionsDto(List<StoreOption> stores, List<FundOption> funds, List<EventOption> events) {}
public record StoreOption(Long id, String name) {}
public record FundOption(String code, String name, List<CategoryDto> categories) {}   // active, not CATERING/CLEANING, most used first
public record EventOption(Long id, String type, String label, LocalDate date, boolean cancelled, String fundCode) {}

// ExpenseController, base /api/expenses
GET    /options?older=               -> OptionsDto       (SHOPPER; older=true reaches 365 days back)
GET    /mine                          -> MineDto          (SHOPPER)
POST   /receipts   multipart: "data" (JSON SaveReceiptRequest) + "files" (1..3)   -> ReceiptDto
PUT    /receipts/{id}   multipart: "data" + optional "files"                      -> ReceiptDto
DELETE /receipts/{id}                 -> 204              (withdraw)
GET    /team?status=&shopperId=       -> List<ReceiptDto> (SHOPPING_COORDINATOR; read only)
GET    /files/{fileId}                -> bytes with Content-Type, Cache-Control: private

// ReceiptService, used by Tasks 5 and 6
ReceiptDto toDto(Receipt r);
boolean maySee(Person actor, Receipt r);   // submitter, coordinator, Super Admin, or EXPENSE_READ on a fund with a line on it
```

Rules:
- `events` in options: thaali and niyaz events with status other than `DRAFT`, dated from 30 days ago (365 with `older=true`) to 14 days ahead, newest first; label like "Thaali · Sat, Dec 19".
- Total > 0; `purchasedOn` not after today plus one day; store from `storeId` (name copied to `store_name`) or a typed `storeName`; parts add up exactly to the total; every amount at most two decimals; category belongs to the part's fund and passes `requireUsable`; category `OTHER` needs a description.
- New lines are `WAITING`, `source = RECEIPT`, `payee_person_id` = the shopper, `expense_date` = the event's date or `purchasedOn`.
- `locked` is true once any line is `APPROVED`, `SETTLED` or `PAID`. `PUT` on a locked receipt may change only its `SENT_BACK` lines: the new parts replace them and must add up to the total minus the locked lines; total, store, date and files must be unchanged. `PUT` on an unlocked receipt may change everything. Saved lines become `WAITING`. `PUT` is refused with 409 when the receipt has no `SENT_BACK` line and is locked.
- Withdraw only while every line is `WAITING` or `SENT_BACK`; files are deleted from disk.
- `open` holds receipts with any line not `PAID`/`SETTLED`; `waiting` and `approved` total the shopper's `WAITING` and `APPROVED` lines.
- A receipt or file the caller may not see answers 404.
- Audit entity `RECEIPT`, actions `CREATE`, `UPDATE`, `WITHDRAW`.

- [ ] **Step 1: Write the failing tests** (helper `submit(actor, json, files...)` builds the multipart call; a tiny valid JPEG and PDF as byte arrays):

```java
@Test void aShopperSubmitsAOnePartReceipt()         // 200; one line WAITING, fund FMB from the thaali event; /mine waiting = total
@Test void aMixedReceiptSplitsAcrossFunds()         // parts: thaali event 96.10, "NIYAZ" general 46.20, total 142.30 → 2 lines, funds FMB and NIYAZ
@Test void partsMustAddUpToTheCent()                // 33.33+33.33+33.34 = 100.00 → 200; 33.33×3 → 400 "The parts add up to $99.99, not $100.00."; amount 12.345 → 400
@Test void aReceiptNeedsAFile_aStoreAndASaneDate()  // no file → 400; neither storeId nor storeName → 400; purchasedOn 3 days ahead → 400; 4 files → 400
@Test void otherNeedsADescription_andCateringIsNotOffered()   // OTHER without description → 400; CATERING id → 400; options exclude CATERING and CLEANING
@Test void optionsOfferRecentEventsOfBothKinds()    // event 10 days ago and 5 days ahead listed; 40 days ago and DRAFT not; cancelled listed with cancelled=true; older=true lists the one 40 days ago
@Test void onlyShoppersSubmit_andAdminsAreRefused() // USER → 403; ADMIN → 403; SHOPPING_COORDINATOR without SHOPPER → POST 403, GET /team 200
@Test void aShopperCannotReachAnotherShoppersReceiptOrFile()  // PUT, DELETE, GET /files/{id} as another SHOPPER → 404
@Test void theLeadSeesEveryonesReceipts()           // two shoppers submit; /team as SHOPPING_COORDINATOR lists both; as SHOPPER → 403
@Test void withdrawRemovesTheReceiptAndItsFiles()   // DELETE → 204; file gone from disk; /mine empty
@Test void aWrongFileTypeStoresNothing()            // HEIC bytes → 400 with the wrong-type message; no receipt row
@Test void noPasswordChangeIsNeededForMyExpenses()  // SHOPPER with passwordChangedAt null → GET /mine 200
```

- [ ] **Step 2: Run** `./gradlew test --tests '*ReceiptSubmitTest'`. Expected: FAIL (404).
- [ ] **Step 3: Implement** `ReceiptService` and `ExpenseController`. Files are saved before the database rows and deleted again if the transaction fails.
- [ ] **Step 4: Run** `./gradlew test --tests '*ReceiptSubmitTest' --tests '*EndpointAccessTest'` → PASS.
- [ ] **Step 5: Commit** `feat(expenses): shoppers submit, fix and withdraw receipts`.

---

### Task 5: Treasurer review

**Files:**
- Create: `finance/expense/ExpenseReviewService.java`
- Modify: `finance/expense/FinanceExpenseController.java`, `finance/expense/ExpenseDtos.java`, `service/EventService.java` (or wherever events are deleted) and `web/GlobalExceptionHandler.java` for the event-delete message
- Test: `finance/expense/ExpenseReviewTest.java`; rows in `EndpointAccessTest`

**Interfaces — Produces:**

```java
public record ReviewReceiptDto(ReceiptDto receipt, BigDecimal fundShare, boolean hasOtherFunds) {}
// receipt.lines holds every line; the screen greys those whose fundCode differs from {dept}.
public record ResplitRequest(@NotEmpty List<@Valid PartRequest> parts) {}
public record ApproveRequest(boolean useOpenYear) {}
public record SendBackRequest(@NotBlank @Size(max = 300) String reason, boolean wrongShare) {}

// FinanceExpenseController
GET  /{dept}/expenses/review                          -> List<ReviewReceiptDto>   (EXPENSE_READ; receipts with a WAITING line in this fund, oldest first)
GET  /{dept}/expenses/receipts/{id}                   -> ReviewReceiptDto         (EXPENSE_READ)
PUT  /{dept}/expenses/receipts/{id}/lines             -> ReviewReceiptDto         (EXPENSE_REVIEW; ResplitRequest)
POST /{dept}/expenses/receipts/{id}/approve           -> ReviewReceiptDto         (EXPENSE_REVIEW; ApproveRequest)
POST /{dept}/expenses/receipts/{id}/send-back         -> ReviewReceiptDto         (EXPENSE_REVIEW; SendBackRequest)
POST /{dept}/expenses/receipts/{id}/reopen            -> ReviewReceiptDto         (EXPENSE_REVIEW)

// ExpenseReviewService, used by Task 6
FinanceYear yearFor(FinanceDepartment d, LocalDate date, boolean useOpenYear);   // ConflictException when none
```

Rules:
- **Re-split:** replaces this fund's `WAITING` lines; the new parts must all be in this fund and add up to this fund's current share.
- **Approve:** this fund's `WAITING` lines become `APPROVED`, or `SETTLED` when the receipt is `no_repayment`; sets `year_id`, `reviewed_by`, `reviewed_at`. Nothing waiting → 200 with no change.
- **Year:** the fund's year whose range contains the line's `expense_date`, which must be `OPEN`. Otherwise 409 "No open Niyaz year covers Dec 19, 2026. You can count it in the current open year instead." With `useOpenYear` the fund's `OPEN` year with the latest start is used; none open → 409 "This fund has no open year. Ask the Super Admin to open one."
- **Send back:** this fund's `WAITING` lines become `SENT_BACK` with the reason. With `wrongShare`, every other line of the receipt that is not `PAID` also becomes `SENT_BACK` with the same reason and loses its year.
- **Reopen:** this fund's `APPROVED` and `SETTLED` lines go back to `WAITING` and lose their year. Refused with 409 if the receipt was paid from the fund.
- A treasurer may review their own receipts.
- **Event deletion:** deleting an event that has expense lines answers 409 "This event has expenses recorded against it."
- Audit entity `EXPENSE`, actions `RESPLIT`, `APPROVE`, `SEND_BACK`, `REOPEN`, one row per receipt per action.

- [ ] **Step 1: Write the failing tests:**

```java
@Test void theQueueShowsOnlyThisFundsWaitingReceipts_oldestFirst()
@Test void approvingSetsTheYearAndLeavesTheOtherFundWaiting()   // mixed receipt; FMB_TREASURER approves → FMB line APPROVED with year, NIYAZ line WAITING
@Test void approvingTwiceChangesNothing()                       // second call 200; one APPROVE audit row
@Test void aContributionBecomesSettledNotApproved()             // noRepayment=true → SETTLED; shopper's /mine approved = 0
@Test void noOpenYearForTheDateIsRefusedWithAWayOut()           // event dated outside every year → 409 with the message; useOpenYear=true → 200 in the open year
@Test void aFundWithNoOpenYearCannotApprove()                   // NIYAZ has no year → 409 "This fund has no open year. ..."
@Test void theTreasurerMayResplitTheirOwnShareOnly()            // 96.10 → 60.00 + 36.10 → 200; → 60.00 + 30.00 → 400; a NIYAZ fundCode in the parts → 400
@Test void sendBackNeedsAReason_andTheShopperFixesAndResubmits() // blank → 400; then PUT by the shopper → lines WAITING again
@Test void aWrongShareSendsBackEveryUnpaidPart()                // NIYAZ approved, FMB sends back wrongShare → both SENT_BACK; shopper re-splits 100/42.30 → both WAITING
@Test void aPaidPartStaysFixedWhenTheRestIsSentBack()           // NIYAZ line PAID (by JDBC); FMB wrongShare → only FMB SENT_BACK; shopper cannot change total; new FMB parts must equal the FMB share
@Test void reopenUndoesAnUnpaidApproval()                       // APPROVED → WAITING, year null
@Test void onlyTheFundsTreasurerReviews()                       // FMB_SECRETARY, FMB_TAKHMEEN: GET review 200, POST approve 403; NIYAZ_TREASURER on /FMB → 403
@Test void aTreasurerMayApproveTheirOwnReceipt()                // who("FMB_TREASURER","SHOPPER") submits and approves → 200
@Test void anEventWithExpensesCannotBeDeleted()                 // DELETE the event as ADMIN → 409 with the message
```

- [ ] **Step 2: Run** `./gradlew test --tests '*ExpenseReviewTest'`. Expected: FAIL (404).
- [ ] **Step 3: Implement** `ExpenseReviewService`, the six endpoints and the event-delete guard.
- [ ] **Step 4: Run** `./gradlew test --tests '*ExpenseReviewTest' --tests '*ReceiptSubmitTest' --tests '*EndpointAccessTest'` → PASS.
- [ ] **Step 5: Commit** `feat(expenses): treasurer review, send back and reopen`.

---

### Task 6: Paying, fund-paid expenses, lists and counts

**Files:**
- Create: `finance/expense/PayoutService.java`
- Modify: `finance/expense/FinanceExpenseController.java`, `finance/expense/ExpenseDtos.java`, `finance/FinanceService.java` (year close guard)
- Test: `finance/expense/ExpensePayoutTest.java`; rows in `EndpointAccessTest`

**Interfaces — Produces:**

```java
public record PayeeDto(Long personId, String name, BigDecimal total, int receiptCount, LocalDate oldest, List<ExpenseRowDto> lines) {}
public record ExpenseRowDto(Long lineId, Long receiptId, String shopperName, String storeName, LocalDate expenseDate,
    String eventLabel, String categoryName, String description, BigDecimal amount, String status,
    String yearLabel, LocalDate paidOn, boolean noRepayment, boolean fundPaid) {}
public record PayoutRequest(@NotNull Long payeePersonId, @NotEmpty List<Long> lineIds, @NotNull LocalDate paidOn,
    @NotNull String method, @Size(max = 100) String reference) {}
public record PayoutDto(Long id, String payeeName, LocalDate paidOn, String method, String reference,
    BigDecimal amount, boolean voided, String voidReason) {}
public record VoidRequest(@NotBlank @Size(max = 300) String reason) {}
public record CountsDto(long toReview, long toPay) {}
public record FundPaidRequest(Long storeId, String storeName, @NotNull LocalDate purchasedOn, @NotNull BigDecimal total,
    String note, boolean useOpenYear, @NotEmpty List<@Valid PartRequest> parts) {}

// FinanceExpenseController
GET  /{dept}/expenses/to-pay                 -> List<PayeeDto>      (EXPENSE_READ; APPROVED lines by payee, largest total first)
POST /{dept}/expenses/payouts                -> PayoutDto           (EXPENSE_REVIEW)
GET  /{dept}/expenses/payouts?yearId=        -> List<PayoutDto>     (EXPENSE_READ)
POST /{dept}/expenses/payouts/{id}/void      -> PayoutDto           (EXPENSE_REVIEW)
POST /{dept}/expenses/fund-paid  multipart "data" + "files" (0..3) -> ReceiptDto   (EXPENSE_REVIEW)
GET  /{dept}/expenses?yearId=&status=&categoryId=&q=   -> List<ExpenseRowDto>      (EXPENSE_READ; q matches shopper, store, description)
GET  /{dept}/expenses/counts                 -> CountsDto           (EXPENSE_READ; receipts waiting, people to pay)
```

Rules:
- **Payout:** every line must be `APPROVED`, in this fund, with this payee; otherwise 409 "One of these has already been paid or changed. Refresh and try again." and nothing is saved. Amount = sum of the lines. `paidOn` not after today plus one day. Every line's year must be `OPEN`. Lines become `PAID`. Lines are locked for update while the payout is written.
- **Void:** needs a reason; lines go back to `APPROVED`; voiding twice → 409; the years involved must be `OPEN`.
- **Fund-paid:** creates a receipt with `fund_paid = true`, submitted by the treasurer, parts all in this fund, lines `SETTLED` at once using the year rule from Task 5. A file is optional.
- **Year close:** `FinanceService.setYearStatus(..., CLOSED)` is refused with 409 "N approved expenses in this year are not paid yet." while the year has `APPROVED` lines.
- Audit entity `PAYOUT`, actions `CREATE`, `VOID`; fund-paid uses `RECEIPT` / `FUND_PAID`. Audit rows hold ids and counts, never names beside amounts in a log line.

- [ ] **Step 1: Write the failing tests:**

```java
@Test void toPayGroupsApprovedLinesByShopper()               // two shoppers, three approved lines → two payees with correct totals; WAITING and SETTLED lines absent
@Test void onePayoutCoversManyReceipts_andTheShopperSeesPaid() // payout of 3 lines → amount = sum; lines PAID; shopper's /mine moves them to done with paidOn
@Test void payingALineTwiceIsRefusedAndPaysNothing()         // second payout including one PAID line → 409; payout count still 1
@Test void aPayoutCannotMixPayeesOrFunds()                   // a line of another shopper → 409; a NIYAZ line through /FMB → 409
@Test void voidingReturnsTheLinesToApproved()                // void → lines APPROVED, to-pay lists them again; void again → 409; blank reason → 400
@Test void payingNeedsTheYearOpen()                          // close guard: approved line → closing the year 409 with the count; after payout → close 200; payout in a CLOSED year → 409
@Test void aFundPaidExpenseIsSettledAndOwedToNobody()        // POST fund-paid → lines SETTLED; to-pay unchanged; listed in /expenses with fundPaid=true
@Test void aContributionNeverAppearsUnderToPay()             // noRepayment receipt approved → not in to-pay; in /expenses with noRepayment=true
@Test void theListFiltersByYearStatusCategoryAndText()
@Test void countsFeedTheBadges()                             // 2 receipts waiting, 1 person to pay → {2,1}
@Test void secretaryAndJanabReadButDoNotPay()                // GET to-pay 200; POST payouts 403; POST fund-paid 403
@Test void auditRowsAreWritten()                             // finance_audit_log has PAYOUT/CREATE and PAYOUT/VOID for the fund
```

- [ ] **Step 2: Run** `./gradlew test --tests '*ExpensePayoutTest'`. Expected: FAIL (404).
- [ ] **Step 3: Implement** `PayoutService`, the endpoints and the year close guard.
- [ ] **Step 4: Run** `./gradlew test`. Expected: every test passes (148 existing plus the new ones).
- [ ] **Step 5: Commit** `feat(expenses): payouts, fund-paid expenses, lists and counts`.

---

### Task 7: Frontend for shoppers and the lead

**Files:**
- Create: `web/src/lib/expenses.ts`, `web/src/pages/expenses/MyExpenses.tsx`, `AddReceipt.tsx`, `TeamReceipts.tsx`, `ReceiptCard.tsx`, `PartsEditor.tsx`
- Modify: `web/src/App.tsx` (routes and header link), `web/src/lib/finance.ts` (`FinanceDepartment` gains the five new flags)

**Interfaces — Consumes:** `/api/expenses/*` from Task 4. **Produces:**

```ts
// lib/expenses.ts
export type LineStatus = 'WAITING' | 'APPROVED' | 'SENT_BACK' | 'PAID' | 'SETTLED';
export const LINE_TEXT: Record<LineStatus, string>;   // Waiting, Approved, Sent back, Paid, Approved, nothing to repay
export const LINE_TONE: Record<LineStatus, 'amber' | 'green' | 'red' | 'gray'>;
export type Part = { fundCode: string | null; eventId: number | null; categoryId: number | null; description: string; amount: string };
export type Receipt, Line, ReceiptFile, ExpenseOptions, Mine;   // mirror the DTOs of Task 4
export function useExpenseOptions(); export function useMine(); export function useTeam(filters);
export async function shrinkImage(file: File): Promise<File>;   // PDFs and files under 400 KB returned as they are; otherwise canvas, longest side 1600 px, JPEG quality 0.8
export function partsTotal(parts: Part[]): number;              // in cents, to avoid float drift
export function receiptForm(data: object, files: File[]): FormData;   // "data" as a JSON blob, "files" repeated

// PartsEditor.tsx, reused by FundPaidForm in Task 9
export default function PartsEditor(props: { options: ExpenseOptions; total: string; parts: Part[];
  onChange: (p: Part[]) => void; fundCode?: string });   // fundCode limits "For" to one fund
```

Routes: `/expenses` (My expenses), `/expenses/new`, `/expenses/:id/edit`, `/expenses/team`. The header shows "My expenses" to holders of `SHOPPER`, and "Team receipts" to `SHOPPING_COORDINATOR`.

Behaviour, following mockups 1 and 2:
- My expenses: "You are owed" with Waiting and Approved; "Add a receipt"; Open / Paid switch; a sent-back receipt shows the reason and "Fix".
- Add a receipt: camera or file picker (`accept="image/*,application/pdf"`, `capture="environment"` on the photo button), up to three files with thumbnails; total; store pick list with "Another store…" revealing a text box; date defaulting to today; "Do not repay me, this is my contribution" tick box; one part by default; "Add another part"; the four most-used categories as buttons and "More categories…" opening a searchable list; "Other" reveals a description box; the "For" list ends with "An older event…", which reloads it with `older=true`; a green line when the parts add up and an amber one saying how much is left when they do not; Submit disabled until valid.
- Fix mode on a locked receipt shows locked parts read-only and lets only the sent-back parts change.
- A photo the browser cannot shrink is uploaded as it is; the server's message is shown beside the file if it is refused.
- Team receipts: the same cards, read-only, with shopper name, filters for shopper and status.
- Tapping a file opens it in a new tab from `/api/expenses/files/{id}`.

- [ ] **Step 1: Build** `lib/expenses.ts`, then the five components and routes.
- [ ] **Step 2: Verify** `cd web && npm run build` succeeds and `npx tsc --noEmit` lists only the 13 errors already on `main`.
- [ ] **Step 3: Click through** on the local stack at 390 px and 1280 px wide with two invented shoppers: submit a one-part receipt with a photo; submit a mixed receipt; try parts that do not add up; withdraw one; open Team receipts as a coordinator. Confirm a holder of only `USER` sees no "My expenses" link.
- [ ] **Step 4: Commit** `feat(web): My expenses, Add a receipt and Team receipts`.

---

### Task 8: Finance area: Expenses section, Niyaz Finance and review screen

**Files:**
- Create: `web/src/pages/admin/finance/expenses/ExpenseShell.tsx`, `ExpenseReview.tsx`
- Modify: `web/src/lib/finance.ts`, `web/src/pages/admin/finance/FinanceShell.tsx`, `FmbYears.tsx`, `web/src/pages/admin/AdminLayout.tsx`, `web/src/App.tsx`

**Interfaces — Consumes:** Tasks 1, 5, 6. **Produces:**

```ts
// lib/finance.ts
export function useFund(code: 'FMB' | 'NIYAZ');        // what useFmb does today, for any fund; useFmb = () => useFund('FMB')
export const FINANCE_ROLES = ['FMB_TAKHMEEN', 'FMB_TREASURER', 'FMB_SECRETARY', 'NIYAZ_TREASURER', 'NIYAZ_SECRETARY'];
export function useExpenseCounts(code: string, enabled?: boolean);   // { toReview, toPay }

// ExpenseShell.tsx
export default function ExpenseShell(props: { fund: ReturnType<typeof useFund>; title: string; subtitle?: string; children: ReactNode });
```

- Routes: `/admin/finance/:fund/expenses` (To review), `/expenses/pay`, `/expenses/all`, `/expenses/categories`, with `:fund` = `fmb` or `niyaz`; `/admin/finance/niyaz/years`.
- `FinanceShell` and `ExpenseShell` both show the **Income | Expenses** switch. Income is hidden when `hasIncome` or `canSeeIncome` is false, so a secretary and every Niyaz user land on Expenses.
- `ExpenseShell` tabs for stage 1: To review (count), To pay (count), All expenses, Expense categories, and Years for the Super Admin on Niyaz. Header line: "FMB Finance / Faiz ul Mawaid il Burhaniyah" or "Niyaz Finance / Faiz ul Mawaid il Burhaniyah". Footer line names who can see the screen.
- `FmbYears` takes the fund; for a fund without income it hides the two rate fields and sends `0` for both.
- `AdminLayout`: "FMB Finance" gains an "Expenses" child with the combined count as a badge; a "Niyaz Finance" section appears for Niyaz roles, Janab and the Super Admin; the finance-only check uses `FINANCE_ROLES`; Catalog's "Categories" becomes "Ingredient categories".
- `ExpenseReview` follows mockup 3: waiting list on the left, selected receipt on the right with the file viewer (image inline, PDF as a link), editable parts for this fund, greyed parts for the other fund, "Send back with a reason" (dialog with a reason box and a tick box "The amount for this fund is wrong, send the whole receipt back"), and "Approve FMB parts · $X" which then selects the next receipt. A 409 about the year shows the message with a button "Count it in the current open year". A part in category "Other" shows its description and a link "Make this a category", which creates the category (Task 3) and re-splits the part into it. People without `canReviewExpenses` see the screen without the action buttons.

- [ ] **Step 1: Build** the hook changes, both shells, the Years change, the menu changes and `ExpenseReview`.
- [ ] **Step 2: Verify** `npm run build` and `npx tsc --noEmit` as in Task 7.
- [ ] **Step 3: Click through** with invented accounts: FMB treasurer approves a one-part receipt and re-splits another; sends one back and the shopper fixes it; a mixed receipt shows the Niyaz part greyed; FMB secretary sees Expenses only and no Income switch; Niyaz treasurer sees only Niyaz Finance; Super Admin creates and opens a Niyaz year; an Admin sees neither section. Check the existing takhmeen screens still open and look unchanged.
- [ ] **Step 4: Commit** `feat(web): Expenses section, Niyaz Finance and receipt review`.

---

### Task 9: To pay, all expenses, categories and fund-paid

**Files:**
- Create: `web/src/pages/admin/finance/expenses/ExpensePay.tsx`, `ExpenseList.tsx`, `ExpenseCategories.tsx`, `FundPaidForm.tsx`
- Modify: `web/src/App.tsx`

**Interfaces — Consumes:** Tasks 3, 6, 7 (`PartsEditor`), 8 (`ExpenseShell`).

- `ExpensePay` follows mockup 4: total to pay and people on the left, the chosen person's approved lines with tick boxes on the right, Paid on (today), Zelle / Check / Cash, reference, "Record payment of $X" with one confirmation. Below: "Recent payments" with "Void" (reason required) for the treasurer. A button "Add an expense paid from the fund" opens `FundPaidForm` (store, date, total, optional file, `PartsEditor` limited to this fund).
- `ExpenseList`: search box, filters for year, status and category, columns Date, Shopper, Store, For, Category, Amount, Status; "Export to Excel" using the `xlsx` library as `FmbTakhmeenList` does; contributions and fund-paid rows carry a small tag.
- `ExpenseCategories`: list with uses, "Add a category", Rename, Retire / Bring back, Remove for unused ones; system categories shown without actions. Read-only for people without `canSetupExpenses`.

- [ ] **Step 1: Build** the four screens and their routes.
- [ ] **Step 2: Verify** `npm run build` and `npx tsc --noEmit` as in Task 7.
- [ ] **Step 3: Click through**: pay one shopper for three receipts and confirm the shopper sees them as paid; void the payment; add a fund-paid expense and find it in All expenses; add, rename, retire and remove a category and confirm the shopper's form follows; export the list and open the file; view every screen at 400 px wide.
- [ ] **Step 4: Run the whole suite** `cd server && ./gradlew test`. Expected: every test passes.
- [ ] **Step 5: Commit** `feat(web): pay shoppers, all expenses, expense categories and fund-paid expenses`.

---

## Before deploying stage 1

- On the server: `df -h /` and `docker system df`. At least 5 GB must be free.
- Back up the database. The first deploy creates the `receipts` volume; confirm the next backup produces a `rsvp_prod_receipts_*.tar.gz`.
- After deploying: the Super Admin creates and opens a Niyaz year, assigns `SHOPPER`, `FMB_SECRETARY`, `NIYAZ_TREASURER` and `NIYAZ_SECRETARY`, and submits one small receipt of their own end to end before telling shoppers.
- QA first, with invented receipts only.
- After deploying (V45): only the Super Admin can assign or remove `SHOPPING_COORDINATOR`. Existing holders keep it, and Admins can still manage their accounts; Admins can no longer assign or remove the role.
- Receipts archives are kept 7 days (database dumps 30); see DEPLOYMENT.md "Receipt files".
