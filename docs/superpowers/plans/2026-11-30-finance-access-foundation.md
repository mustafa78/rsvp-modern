# Finance Access Foundation (Stage 1, Part A) — Implementation Plan

**Spec:** `docs/superpowers/specs/2026-11-30-fmb-takhmeen-and-finance-access-design.md` (section 4)
**Branch:** `feature/fmb-takhmeen`

**Goal:** Add the `SUPER_ADMIN` role and make it impossible for an Admin to reach finance roles or the accounts that hold them. No finance screens yet.

Stage 1 is split in two so each part is testable alone:
- **Part A (this plan):** roles, protections, password-changed tracking.
- **Part B (next plan):** finance departments, FMB years, takhmeen entry and list, import.

**Tech:** Spring Boot 3.5, Spring Security rule list in `WebSecurityConfig`, Flyway, Testcontainers Postgres, React + TypeScript.

## Global constraints

- Never edit migrations V1–V38. New migration is `V39__super_admin_and_protected_roles.sql`.
- Protected roles: `SUPER_ADMIN`, `ADMIN`, `FMB_TAKHMEEN`, `FMB_TREASURER`.
- `SUPER_ADMIN` is assigned by migration to ITS `30702039` when that person exists.
- A refusal is HTTP 403 with body `{"error": "<plain sentence>"}`.
- `SUPER_USER` is unrelated and unchanged.
- Commit only when Mustafa asks.

## Task 1: Migration V39 and entity fields

**Files:** create `V39__super_admin_and_protected_roles.sql`; modify `model/Role.java`, `model/Person.java`, `repository/RoleRepository.java`, `repository/PersonRepository.java`; test `migration/V39MigrationTest.java`.

- `roles.protected_role BOOLEAN NOT NULL DEFAULT FALSE`.
- Insert `SUPER_ADMIN`, `FMB_TAKHMEEN`, `FMB_TREASURER` if absent; set `protected_role` on the four protected roles.
- `persons.password_changed_at TIMESTAMPTZ NULL`.
- Insert (`person_id`, `SUPER_ADMIN`) into `person_roles` for ITS `30702039` if the person exists and does not already hold it.
- `Role.protectedRole`, `Person.passwordChangedAt`; `RoleRepository.findByProtectedRoleTrue()`; `PersonRepository.countByRole(String)`.

Tests: column and roles exist; the four roles are protected and no others; `password_changed_at` is null for a new person.

## Task 2: Super Admin implies Admin

**Files:** `security/SessionAuthFilter.java`; test in `config/EndpointAccessTest.java`.

- A session whose person holds `SUPER_ADMIN` also gets authority `ROLE_ADMIN`.

Test: a person with only `SUPER_ADMIN` can `GET /api/admin/users`.

## Task 3: Protected roles and accounts

**Files:** create `exception/ForbiddenException.java`, `service/ProtectedRoleGuard.java`; modify `web/GlobalExceptionHandler.java`, `service/AdminUserService.java`, `web/AdminUserController.java`, `service/RoleService.java`, `web/RoleController.java`, `dto/RoleDtos.java`; test `service/ProtectedRoleGuardTest.java` (through MockMvc).

`ProtectedRoleGuard`:
- `boolean isSuperAdmin(Person actor)`
- `void checkCanChangeAccount(Person actor, Person target)` — refuses unless super admin when `target` holds any protected role.
- `void checkRoleChange(Person actor, Set<String> before, Set<String> after)` — refuses unless super admin when a protected role is added or removed.
- `void checkCanEditRole(Person actor, Role role)` — refuses unless super admin when the role is protected.

Rules applied:
- `AdminUserService`: `createUser` (requested roles), `updateRoles` (both checks, and never remove `SUPER_ADMIN` from the last holder), `updateStatus`, `updateUserInfo`, `updateUserType`, `extendExpiration`, `convertToRegistered` (account check). Each takes the acting `Person` from `@AuthenticationPrincipal`.
- `RoleService`: `update`, `activate`, `deactivate` call `checkCanEditRole`; protected roles can never be deactivated; `RoleDto` gains `protectedRole`.

Tests (as Admin → 403 and nothing changed; as Super Admin → 200):
- grant `SUPER_ADMIN`, `FMB_TREASURER`, `ADMIN` to a member
- remove `ADMIN` from an admin
- change email, status and user type of a treasurer
- create a user with `FMB_TAKHMEEN`
- deactivate or edit the `FMB_TREASURER` role
- Admin can still change an ordinary member's roles among unprotected roles
- the last Super Admin cannot lose the role

## Task 4: Track password changes

**Files:** `service/AuthService.java`; test `service/PasswordChangedTrackingTest.java`.

- Set `passwordChangedAt = now` in `register`, `changePassword`, `changePasswordUnauthenticated`, `confirmReset`. Not in admin `createUser`.

## Task 5: Frontend

**Files:** `web/src/App.tsx`, `pages/admin/AdminLayout.tsx`, `AdminDashboard.tsx`, `events/EventList.tsx`, `settings/UserList.tsx`, `settings/RoleManagement.tsx`.

- Every "is admin" check also accepts `SUPER_ADMIN`.
- Users page: protected roles are offered in the picker only to a Super Admin; for an Admin, a user holding a protected role is read-only with the note "Only the Super Admin can change this account."
- Roles page: protected roles show a "Protected" tag and no edit or deactivate action unless the viewer is a Super Admin (never deactivate).
- Role label: "Super Admin", "FMB Takhmeen", "FMB Treasurer".

## Task 6: Verify

- `./gradlew test` (all existing tests plus the new ones).
- `npx tsc --noEmit` shows only the 13 older errors; `npm run build` succeeds.
- Local run: log in as an Admin and as the Super Admin and try the Users and Roles pages.

---

# Part B — Finance foundation and takhmeen (as built)

**Goal:** Janab records takhmeen in the app and the figures are visible only to FMB finance roles and the Super Admin. No payments yet (Stage 2).

## What was built

- **V40** `finance_departments` (seeded with FMB), `finance_years`, `finance_pledges`, `finance_audit_log`.
- **Package `com.acme.rsvp.finance`:** entities and repositories, `FinanceAccess` (department and capability checks, changed-password rule), `FinanceService` (years, the unit rule, pledges, family list, import, audit view), `FinanceAuditService`, `FinanceController`.
- **Security:** `/api/finance/**` → `SUPER_ADMIN`, `FMB_TAKHMEEN`, `FMB_TREASURER` in `WebSecurityConfig`, placed before the `ADMIN` default. `ConflictException` → 409.
- **API:** `GET /departments`; `GET|POST /{dept}/years`, `PUT /{dept}/years/{id}`, `POST .../open|close`; `GET /{dept}/years/{id}/families`; `PUT|DELETE /{dept}/years/{id}/families/{personId}/pledges/{kind}`; `POST /{dept}/years/{id}/import`; `GET /{dept}/audit`.
- **Frontend** (`web/src/pages/admin/finance/`, `lib/finance.ts`): takhmeen list with Excel export, Janab's entry screen, years page, spreadsheet import; "Finance" in the admin menu; finance-only users skip the dashboard.

## Differences from the spec

- Import brings in pledges only. Opening payments wait for the payments table in Stage 2; the import can be re-run then.
- A family row with no units and a zero amount in the sheet is left as "not done", not imported as a takhmeen of $0.
- The takhmeen list shows Done / Not done yet. Paid, part paid and balance arrive with Stage 2.
- Filtering and search happen in the browser (about 140 rows), so the families endpoint takes no filter.
- Added `DELETE` of a pledge, to undo an entry made for the wrong family.
- An unknown department answers 404 to a finance role, not 403.

## Verification

- 105 backend tests pass, 17 of them in `finance/FinanceTest.java`; `EndpointAccessTest` lists every finance endpoint with `ADMIN` refused.
- Live run against the local server with invented figures as Super Admin, Janab, treasurer and Admin.
- The import's reading rules were run against the real workbook, printing totals only: `1447-48 Takhmeen` gives 95 families and $123,871, equal to the sheet's subtotal; `1446-47 Takhmeen` reconciles once its two rows without an ITS are added.
- Not done: clicking through the screens in a browser.
