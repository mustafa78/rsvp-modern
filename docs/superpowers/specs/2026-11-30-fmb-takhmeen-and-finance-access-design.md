# FMB Takhmeen, Collection and Restricted Finance Access — Design

**Date:** 2026-11-30
**Status:** Design approved in conversation; this spec awaits review
**Branch:** `feature/fmb-takhmeen` (from `main` at `e60bbb1`)
**Visual walkthrough:** https://claude.ai/artifact/EF1kXcaQyCKat4JaGrNmmM
**Source material:** `~/workspace/jamaat/data/FMB  Takhmeen_12.2025.xlsx` (sheets `1446-47 Takhmeen`, `1447-48 Takhmeen`). The file holds real family figures and must never be committed.

## 1. Purpose

Move FMB takhmeen out of the yearly spreadsheet and into the app:

- Janab (Aamil Saheb) records each family's takhmeen for an FMB year (Shawwal to Ramadan) on a tablet.
- The treasurer records every payment against it; balances are calculated, never typed.
- Financial figures are visible only to the people who need them. An app Admin must not be able to see them.
- The same foundation can later serve other departments (Sabeel, Niyaz, Qardan).

## 2. Decisions made

| Topic | Decision | Source |
|---|---|---|
| New top role | `SUPER_ADMIN`. Held only by the developer, initially ITS `30702039`. | Mustafa |
| Admin and finance | `ADMIN` has no access to any finance screen, endpoint, export or log. | Mustafa |
| Who sees FMB finance | Janab, the FMB treasurer, and Super Admin. | Mustafa |
| Other departments | Built so Sabeel, Niyaz, Qardan can be added later with their own people. Only FMB is built now. | Mustafa |
| Unit rule | 1 unit = $786. 2 or more units = units × $553. Rates are stored per year. | Mustafa; matches the sheet |
| Custom amounts | Some families do not keep to the minimum and give what they choose. Janab may set any amount, with a short reason. | Mustafa |
| Who manages Admins | Only Super Admin may grant or remove `ADMIN`. | Mustafa |
| Split of duties | Janab does takhmeen; the treasurer records payments. Neither does the other's part. | Mustafa |
| Payments | Check, Zelle or cash, recorded by the treasurer. No online card payment. | Mustafa |
| Zabihat | A second pledge per family per year. Usually $53 or $72, or multiples of either, but families may give any amount and nothing is enforced. | Mustafa |
| Other contributions | The lower block of the sheet. Two kinds: sponsoring a Fateha thaali for a whole Wednesday or Saturday ($1,400 for a 3-thaali day, $953 for a 2-thaali day), and FMB hoob ($27 for distributing Fateha fruits or mithai; $53 for salawat or khushi mithai). | Mustafa |
| Reminders | The app emails families their balance due. | Mustafa |
| Family self-view | Not built. Most families still use the default password, so their figures would not be safe behind a login. Revisit after members have been made to change passwords. | Mustafa |
| Finance accounts and default passwords | An account holding a finance role or `SUPER_ADMIN` cannot open finance screens until its password has been changed at least once. | Proposed by Claude for the same reason; to confirm |


## 3. Scope

### In scope
- Stage 1: `SUPER_ADMIN`, protected roles and accounts, finance departments, FMB years, takhmeen entry, takhmeen list, import of the current sheet, Excel export, audit log.
- Stage 2: payments, family account, Zabihat, other contributions, collection summary.
- Stage 3: balance-due reminder emails.

### Out of scope
- Online card payments.
- Any screen where a family sees its own takhmeen or balance (see Decisions).
- Sabeel, Niyaz and Qardan screens. Qardan is a loan with repayments and will need its own model; only the access foundation is shared.
- Accounting features (bank reconciliation, tax receipts).

## 4. Roles and access

### New roles (migration V39)
| Role | Held by | Can |
|---|---|---|
| `SUPER_ADMIN` | Developer only | Everything an Admin can, plus all finance, plus managing protected roles and accounts |
| `FMB_TAKHMEEN` | Janab | Open the FMB finance area; create and edit pledges; view payments and the summary |
| `FMB_TREASURER` | FMB treasurer | Open the FMB finance area; record and void payments; view pledges and the summary; export |

V39 also assigns `SUPER_ADMIN` to the person with ITS `30702039` if that person exists.

`SUPER_USER` already exists and grants nothing. It is unrelated and keeps its name.

### Super Admin includes Admin
`SessionAuthFilter` adds the `ROLE_ADMIN` authority to anyone holding `SUPER_ADMIN`, so every existing Admin rule applies without editing each rule. The frontend treats `SUPER_ADMIN` as satisfying every Admin check.

### Protected roles
`roles` gains a boolean `protected_role`. `SUPER_ADMIN`, `ADMIN`, `FMB_TAKHMEEN` and `FMB_TREASURER` are protected, as is every future finance role.

Without the following rules an Admin could reach finance data indirectly, because today an Admin can change any user's roles and email (`PUT /api/admin/users/{id}/roles`, `/info`), and a changed email allows a password reset.

Only a Super Admin may:
1. Grant or remove a protected role (including at user creation).
2. Change the roles, status, user type, expiry or info (name, email, phone, HOF flag) of a person who holds any protected role.
3. Edit, rename, activate or deactivate a protected role.

`ADMIN` is also protected: only a Super Admin may grant or remove it, or change the account of someone who holds it. This is a change from today, where Admins can appoint Admins. `ADMIN` remains a system role.

An Admin attempting any of these receives 403 with a plain message. Admins keep their current ability to manage every other user and role.

A person holding a protected role can still edit their own profile and reset their own password.

### Finance endpoints
- All finance endpoints live under `/api/finance/**`.
- `WebSecurityConfig` gets explicit rules for them placed before the `/api/**` → `ADMIN` default. They name `SUPER_ADMIN` and the finance roles only. Because Super Admin also carries `ROLE_ADMIN`, these rules must never use `ADMIN`.
- Department is checked again in the service (`FinanceAccess`): the caller must hold `SUPER_ADMIN` or a role belonging to the department of the record. This is what keeps a future Sabeel treasurer out of FMB data.
- Capabilities per department: `PLEDGE` (takhmeen role), `COLLECT` (treasurer role). Either gives read access to the whole department.
- `EndpointAccessTest` gains every finance endpoint, with `ADMIN` in the refused set.

### Finance accounts must not use the default password
Most members have never changed the default password. A finance account left on it would expose every family's figures.

- `persons` gains `password_changed_at` (null for everyone at migration time). Every successful password change or reset sets it.
- `FinanceAccess` refuses a caller whose `password_changed_at` is null with 403 "Change your password before opening finance screens", and the finance area shows that message with a link to the change-password page.
- This applies to Super Admin as well.
- It proves the password was changed, not that it is strong; the existing password rules still apply.

### What is not protected by the app
Stated so nobody assumes otherwise:
- Anyone with access to the server, the database or its backups can read the data. Today that is the developer.
- QA has a shared test password and was compromised once. Real finance data must never be imported into QA; QA uses invented figures.
- Finance amounts must not appear in application logs, email subjects, or any non-finance endpoint or export.

## 5. Data model (migration V39)

All money is `NUMERIC(10,2)`. All tables have `id BIGSERIAL`, `created_at`.

### `finance_departments`
`code` (unique: `FMB`), `name`, `pledge_role`, `collect_role` (role names), `active`. Seeded with FMB only.

### `finance_years`
`department_id`, `label` (`1448-49H`, unique per department), `starts_on`, `ends_on`, `first_unit_rate` (786.00), `multi_unit_rate` (553.00), `status` (`DRAFT`, `OPEN`, `CLOSED`).

Pledges and payments can be changed only while the year is `OPEN`. A Super Admin can reopen a closed year.

### `finance_pledges`
`year_id`, `person_id` (the head of family), `kind` (`TAKHMEEN`, `ZABIHAT`), `units NUMERIC(6,2)` nullable, `calculated_amount` nullable, `amount`, `override_reason` nullable, `note`, `pledged_on`, `pledged_by`, `updated_at`, `updated_by`.
Unique on (`year_id`, `person_id`, `kind`).

Rules:
- `TAKHMEEN` with whole units ≥ 1: `calculated_amount` = 786 for 1 unit, else units × 553, using the year's rates.
- If `amount` differs from `calculated_amount`, or units are fractional or absent, `override_reason` is required.
- `ZABIHAT`: `units` and `calculated_amount` are null; `amount` is typed. The entry screen offers quick choices of $53 and $72 and their multiples; any amount is accepted and no reason is asked.
- A family with no `TAKHMEEN` row for the year is "Not done yet". `amount` 0 with a reason means "done, none this year".

### `finance_contribution_types`
`department_id`, `code`, `name`, `suggested_amount`, `active`. Seeded for FMB:

| Code | Name | Suggested |
|---|---|---|
| `FATEHA_THAALI_3` | Fateha thaali sponsorship, 3-thaali day | 1,400.00 |
| `FATEHA_THAALI_2` | Fateha thaali sponsorship, 2-thaali day | 953.00 |
| `HOOB_FATEHA` | FMB hoob: Fateha fruits or mithai | 27.00 |
| `HOOB_KHUSHI` | FMB hoob: salawat or khushi mithai | 53.00 |

Amounts are suggestions the treasurer can change per entry. Super Admin can edit the list.

### `finance_contributions`
A one-off commitment that is not takhmeen. `year_id`, `type_id`, `person_id` nullable, `payer_name` nullable (required when `person_id` is null), `for_date` (the thaali day or the occasion), `amount`, `note`, `recorded_by`. It can be unpaid, part paid or paid, like a pledge.

### `finance_payments`
`year_id`, `person_id` nullable, `payer_name` nullable (required when `person_id` is null), `kind` (`TAKHMEEN`, `ZABIHAT`, `OTHER`), `contribution_id` (required for `OTHER`, otherwise null), `paid_on`, `method` (`CHECK`, `ZELLE`, `CASH`), `reference` (check number or Zelle note), `amount` > 0, `note`, `recorded_by`, `voided_at`, `voided_by`, `void_reason`.

- Payments are never deleted or edited in place; a wrong entry is voided with a reason and re-entered.
- One check covering takhmeen and Zabihat is two rows sharing the same `reference`.
- Balance for a family and kind = pledge `amount` − sum of non-voided payments of that kind in that year. Overpayment shows as a credit, not an error.
- Balance for a contribution = its `amount` − sum of non-voided payments linked to it.

### `finance_audit_log`
`department_id`, `entity` (`PLEDGE`, `PAYMENT`, `YEAR`), `entity_id`, `action` (`CREATE`, `UPDATE`, `VOID`, `IMPORT`), `before` and `after` (JSON text), `actor_id`, `at`. Append-only; readable by Super Admin.

## 6. Backend components

Package `com.acme.rsvp.finance`:
- `FinanceAccess` — resolves the caller's departments and capabilities; throws 403.
- `FinanceYearService` — create, open, close years; rates.
- `PledgeService` — amount calculation, create/update pledge, list with balances.
- `PaymentService` — record, void, family account.
- `FinanceSummaryService` — totals, status counts, by method.
- `FinanceImportService` — applies a parsed, previewed import.
- `FinanceAuditService` — writes the audit log inside the same transaction.

Changes to existing code:
- `SessionAuthFilter` — `SUPER_ADMIN` implies `ROLE_ADMIN`.
- `AdminUserService`, `RoleService` — protected role and protected account rules (section 4).
- `WebSecurityConfig`, `EndpointAccessTest` — new rules and rows.

## 7. API (`/api/finance`)

| Method and path | Capability |
|---|---|
| `GET /departments` | any finance role (own departments only) |
| `GET /{dept}/years`, `GET /{dept}/years/{id}` | read |
| `POST /{dept}/years`, `PUT /{dept}/years/{id}`, `POST .../open`, `POST .../close` | Super Admin |
| `GET /{dept}/years/{id}/families?filter=&search=` | read. One row per active head of family: last year's units and amount, this year's pledge, paid, balance, status |
| `PUT /{dept}/years/{id}/families/{personId}/pledges/{kind}` | `PLEDGE` |
| `GET /{dept}/years/{id}/families/{personId}` | read. Pledges plus payment history |
| `POST /{dept}/years/{id}/payments` | `COLLECT` |
| `POST /{dept}/payments/{paymentId}/void` | `COLLECT` |
| `GET /{dept}/contribution-types` | read |
| `GET /{dept}/years/{id}/contributions` | read |
| `POST /{dept}/years/{id}/contributions`, `PUT /{dept}/contributions/{id}` | `COLLECT` |
| `GET /{dept}/years/{id}/reminders/preview`, `POST /{dept}/years/{id}/reminders/send` (Stage 3) | `COLLECT` |
| `GET /{dept}/years/{id}/summary` | read |
| `POST /{dept}/years/{id}/import` | Super Admin |
| `GET /{dept}/audit?entity=&entityId=` | Super Admin |

Status values returned for a family: `NOT_DONE`, `UNPAID`, `PART_PAID`, `PAID`.

## 8. Frontend

Sidebar section "Finance" with "FMB Takhmeen", shown only to Super Admin and holders of an FMB finance role. Routes under `/admin/finance/fmb`. The admin shell must admit users whose only role is a finance role.

1. **Takhmeen entry** (`/entry`) — tablet-first. Search, family card with last year's figure, unit stepper, live amount, "Set a different amount" with reason, optional Zabihat and note, "Save and next family", progress count. Shown to `PLEDGE`.
2. **Takhmeen list** (`/`) — totals, filters (All, Balance due, Not done yet), search, one row per family, Excel export. Row actions use `ActionIcons`.
3. **Family account** (`/family/:personId`) — pledges, progress, payment history, "Add payment" (date, kind, method, reference, amount, note) and void with reason for `COLLECT`.
4. **Fateha thaali and hoob** (`/contributions`) — list and add: type (fills the suggested amount), family or name, date, amount; then payments as for a family.
5. **Collection summary** (`/summary`) — pledged, collected, outstanding, status split, by method.
6. **Years** (`/years`) — Super Admin: create, set rates, open, close.
7. **Import** (`/import`) — Super Admin: choose the `.xlsx`, parse in the browser with the existing `xlsx` library, preview matched and unmatched rows by ITS, then post. The file never leaves the browser except as the reviewed rows.

Users page: protected roles appear in the role picker only for a Super Admin; for an Admin, a user holding a protected role is shown read-only with a short explanation.

## 9. Import of the current sheet

From `1447-48 Takhmeen`, rows with an ITS in the first block:
- `TAKHMEEN` pledge: units from the count column when it is a number; amount from the amount column; if amount ≠ rule, `override_reason` = "Imported from spreadsheet".
- `ZABIHAT` pledge when the Zabihat contribution is present.
- One opening payment per family and kind for the "received" amount, with `method` from Payment Type, `paid_on` = import date, and the sheet's notes text preserved in `note`. Individual instalment dates in notes are not parsed.
- The lower block is imported as contributions: $1,400 and $953 rows as Fateha thaali sponsorships, $27 and $53 rows as hoob, any other amount as a type chosen in the preview. The date in the sheet becomes `for_date`.
- Rows without an ITS are kept with the name as `payer_name`.

Import is production-only and Super Admin-only. It is idempotent per year: re-running replaces rows marked as imported and never touches rows entered by hand.

## 10. Error handling

- 403 with a plain sentence for every access refusal; the message never confirms whether a record exists.
- 409 when a year is not `OPEN`.
- 400 for a missing override reason, non-positive payment, or a payment without either a person or a payer name.
- Money is validated to two decimal places on the server.

## 11. Testing

- `EndpointAccessTest`: every finance endpoint refused for `ADMIN`, every coordinator role and plain members; allowed for the right finance role and Super Admin.
- Protected-role tests: an Admin cannot grant `SUPER_ADMIN` or a finance role, cannot change the email, status or roles of a protected account, cannot deactivate a protected role; a Super Admin can.
- Department isolation: a role for a second, test-only department cannot read FMB rows.
- Amount rule: 1 → 786; 2 → 1,106; 3 → 1,659; fractional or overridden requires a reason.
- Balances: partial, exact, overpaid, voided payments excluded.
- Year status: writes refused unless `OPEN`.
- Import: idempotent; hand-entered rows untouched.
- Migration test for V39, including the `SUPER_ADMIN` assignment when the ITS exists and when it does not.

## 12. Deployment

- One migration, V39. Back up the database first.
- After deploy on production, the developer logs in and assigns `FMB_TAKHMEEN` to Janab and `FMB_TREASURER` to the treasurer.
- Production currently runs code from before PR #9; this feature deploys together with it (V37, V38, V39) unless PR #9 is deployed first.

## 13. Reminders (Stage 3)

- The treasurer opens "Send reminders", sees every family with a balance due and the amount, can untick any, and presses Send. Nothing is sent on a schedule.
- One email per family, to the head of family: year, takhmeen, paid so far, balance due, how to pay. No other family's figures.
- Each send is recorded (who, when, how many) so reminders are not repeated by accident.
- Uses the existing email service; if email is not configured the screen says so and sends nothing.

## 14. Open points to confirm

1. The default-password rule for finance accounts (section 4) was proposed by Claude and not yet confirmed.
