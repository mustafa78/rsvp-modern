# Expense Tracking for FMB and Niyaz: Design

Date: December 24, 2026
Status: approved by Mustafa on December 24, 2026 (after one independent builder check)
Screens: https://claude.ai/artifact/JD6LQwJy3Gr6ckg71kYxHN (six mockups, invented names and amounts)

## 1. Why

Thaali and niyaz spending is tracked today in two spreadsheets (`Fmb_Expenses_Kanchwala.xlsx`, `FMB Catering Expenses.xlsx`, both outside the repository). They show the problems this design removes:

- Nothing ties a receipt to the thaali or niyaz it was bought for.
- One receipt often mixes groceries for an event with kitchen supplies or maintenance, and sometimes thaali and niyaz items together.
- Categories are typed by hand and drift ("Niyaz", "NIYAZ", "FMB-OPEX", "FMP-OPEX").
- "Reimbursed Y/N" and payment notes are free text, so what is owed to whom has to be worked out by reading.
- Receipt photos are pasted into a sheet (the workbook is 32 MB).
- Cleaners' charges are not tracked at all.

The site went live with the income side of FMB Finance (takhmeen, payments, post-dated checks) on December 19, 2026. This adds the spending side beside it.

## 2. Goals, non-goals, anti-goals

**Goals**

- A shopper submits a receipt from a phone in under a minute, with a photo, and says what each part was for.
- Each treasurer reviews only their own fund's parts and repays each person with one payment covering many receipts.
- The FMB secretary records caterer and cleaner charges against a thaali without a receipt.
- Treasurers, the secretary and Janab can see spending by category, by event, by person and against what was collected, per FMB year.
- A new umoor can be added later by setup (a new umoor, its funds, roles and categories), with no redesign.
- Simple, clean and consistent with the existing finance screens.

**Non-goals (not built in this project)**

- Screens, roles or categories for any umoor other than Faiz al-Mawaid (FMB and Niyaz funds).
- Stock tracking. A tin of oil counts against the event it was bought for, or as a general cost.
- Budgets, spending limits, multi-step approval.
- Reading the receipt automatically (OCR).
- Niyaz income (takhmeen for Niyaz). The Niyaz fund exists here for expenses only.
- Families seeing any finance figures.

**Anti-goals (would make it a failure even if it works)**

- A shopper having to learn accounting words or fill a long form.
- An Admin, or a shopper, seeing takhmeen or other families' figures.
- Receipt photos slowing down the rest of the site.
- Two parallel finance systems with different years, roles or audit rules.

## 3. People and what they may do

| Role (code) | New? | Protected? | Does | Sees |
|---|---|---|---|---|
| Shopper (`SHOPPER`) | new | no, an Admin assigns it | Submits own receipts, fixes ones sent back | Own receipts and own repayments only |
| Shopping Coordinator (`SHOPPING_COORDINATOR`), the procurement lead | existing | no, but only the Super Admin assigns it | As today. Also a read-only "Team receipts" view | Every shopper's receipts with amounts and status, both funds. No other finance data |
| FMB secretary (`FMB_SECRETARY`) | new | yes | Records caterer and cleaner charges for thaalis; manages FMB expense categories, helpers and cleaners | All FMB expenses. **No income**: no takhmeen, payments, balances, checks or reminders |
| FMB treasurer (`FMB_TREASURER`) | existing | yes | Reviews FMB parts, pays shoppers, caterers and cleaners; manages FMB expense categories | All FMB expenses, plus the income they already see |
| Niyaz treasurer (`NIYAZ_TREASURER`) | new | yes | The same as the FMB treasurer, for the Niyaz fund | All Niyaz expenses only |
| Niyaz secretary (`NIYAZ_SECRETARY`) | new | yes | The same as the FMB secretary, for niyaz events | All Niyaz expenses only |
| Janab (`FMB_TAKHMEEN`) | existing | yes | View only | Expenses of both funds |
| Super Admin | existing | yes | Everything, plus setup | Everything |
| Admin | existing | yes | Nothing | Nothing, as with the rest of finance |

Decided by Mustafa on December 25, 2026: only the Super Admin can give or remove Shopping Coordinator, because it can read every shopper's receipts; Admins can still manage a holder's account.

Decided by Mustafa: shoppers enter their own receipts; each treasurer handles only their own fund's part; only people with the Shopper role may submit; the lead sees the whole team's receipts; the FMB secretary decides caterer amounts and they vary each time.

Also decided by Mustafa: niyaz caterer and cleaner charges are set by a Niyaz secretary, a role that mirrors the FMB secretary; one person may hold both.

Claude's calls (not explicitly confirmed): charges entered by a secretary need no approval before the treasurer pays them; Janab is view only on both funds; the "changed your password" rule that guards finance screens applies to treasurers, secretaries and Janab but **not** to "My expenses" or "Team receipts".

A person may hold several roles. The procurement lead also gets `SHOPPER` if they shop.

## 4. Approaches considered

1. **Add expenses to the existing finance area (chosen by Mustafa).** Expenses become the spending side of `com.acme.rsvp.finance`: same departments (called funds on screen), same years, same restricted access and audit log. Gives collected against spent per fund per year, and makes a new umoor a matter of setup. Trade-off: a Niyaz fund appears now with no income side.
2. **A separate expenses module** with its own umoor list, years and access rules. Leaves live finance code untouched, but duplicates access, years and audit, and income against spending has to be stitched together later. Rejected: two parallel finance systems is the most likely source of confusion.
3. **An outside expense app.** Rejected: cannot tie a purchase to the site's thaali and niyaz events, charges per user, and gives treasurers a second login.

## 5. Concepts

- **Umoor.** One of the twelve. Only Faiz al-Mawaid exists for now. An umoor has one or more funds.
- **Fund.** Today's `finance_departments` row. FMB exists; **Niyaz is added**. On screen the word is "fund" only where it needs saying ("FMB, general").
- **Receipt.** One purchase by one shopper: store, purchase date, total, optional note, one or more files (photo or PDF).
- **Part.** A share of a receipt: amount, fund, category, and optionally the thaali or niyaz it was for. Parts of one receipt must add up to its total. Most receipts have one part.
- **General.** A part with no event ("FMB, general", "Niyaz, general"): running costs such as detergent or maintenance. The shopper picks the fund.
- **Charge.** A caterer or cleaner amount entered by a secretary against an event. No receipt.
- **Expense line.** A part or a charge. It is the unit that is reviewed, reported and paid.
- **Payout.** One payment (Zelle, check or cash) from one fund to one person, covering any number of that person's approved expense lines in that fund.
- **Expense category.** A list per fund, managed by that fund's treasurer and secretary. Called "Category" on forms and "Expense categories" as a screen name, to avoid confusion with Admin → Catalog → Categories, which is ingredient categories and is renamed "Ingredient categories" in the menu (label only).

## 6. Rules

**Receipts and parts**

- A receipt needs at least one file, a total greater than zero, a store, a purchase date not in the future, and parts that add up exactly to the total.
- The store is picked from the existing Catalog → Stores list (`ingredient_stores`), with "Another store" and a typed name for anything not on it.
- The "For" list offers recent and upcoming published thaali and niyaz events, plus "FMB, general" and "Niyaz, general". A thaali event implies the FMB fund; a niyaz event implies the Niyaz fund.
- Category "Other" needs a short description. A reviewing treasurer may turn it into a new category.
- Status is per part: **Waiting**, **Approved**, **Sent back**, **Paid**.
- **Not every purchase is repaid (decided by Mustafa, December 24).** Two cases exist:
  - *Given by the shopper.* On "Add a receipt" the shopper may tick "Do not repay me, this is my contribution". It is reviewed like any receipt; once approved its parts read "Approved, nothing to repay" and never appear under "To pay".
  - *Paid from the fund.* A treasurer may add an expense the fund paid directly (a bill, a purchase with the fund's own money) with a file, category and optional event. Nobody is owed; it is Approved on save and counts as paid on its purchase date.
- How these count (Claude's call): "Spent" means money that left, or will leave, the fund, so it includes repaid receipts, charges and fund-paid expenses, and excludes shopper contributions. Shopper contributions are shown on their own line ("Given by members") and are included in the cost of the thaali or niyaz they were for.
- **A treasurer may approve and pay their own receipts (decided by Mustafa, December 24:** treasurers rarely shop, and when they do it is fine for them to be reimbursed). The audit log records who approved and who paid, as for every expense. Claude's reading of the answer: no second reviewer is required.
- A treasurer may correct the category, event and amounts of their own fund's parts while reviewing, as long as their fund's share of the receipt total is unchanged. If the share itself is wrong, they send it back.
- "Send back" needs a reason, applies to that treasurer's parts, and returns them to the shopper, who fixes and resubmits.
- Once any part of a receipt is approved, the receipt's total, store, date and files are locked. A treasurer can undo their own approval while the part is unpaid.
- **Mixed-fund receipt where one fund's share is wrong (Claude's call).** Sending back for a wrong share returns every *unpaid* part of the receipt to the shopper, including another fund's Approved part, which goes back to Waiting when the shopper resubmits. Parts already Paid stay fixed; the shopper may re-split only the unpaid remainder, and the total cannot change. Both treasurers see the reason in the receipt's history.
- **Returns after purchase (Claude's call).** Not built. Before payment, the treasurer sends the receipt back and the shopper resubmits with the new total. After payment it is settled outside the site. Amounts and payouts are never negative.
- **Cancelled events (Claude's call).** An event that was published and later cancelled can still be chosen, since shopping may have happened already; it is marked "cancelled" in the list and in reports.
- A shopper may withdraw a receipt only while every part is Waiting or Sent back.

**Charges**

- The secretary picks an event, ticks the dishes the caterer cooked (from the event's menu) and types an amount for each; unticked dishes are assumed cooked by the group and carry no charge. Cooks are assigned to an event as a whole today, not per dish, and that is not changed.
- The secretary chooses one caterer per event charge, from the existing Chefs list (`ChefType.EXTERNAL`), defaulting to the external cook assigned to the event. A second caterer on the same event is a second charge.
- Extra lines have a typed description (helper labour, Eidi, other) and their own payee: the caterer by default, or someone from the helpers and cleaners list. (Claude's call, from the catering spreadsheet, where a helper is paid separately from the caterer.)
- Helpers and cleaners are a new small list per fund (name, optional phone, active). Cleaner lines pick from it.
- A charge is Approved as soon as it is saved, and can be changed or removed until it is paid.
- Categories "Catering" and "Cleaning" are built in per fund and set automatically.

**Paying**

- "To pay" lists each person owed money in that fund with their approved unpaid lines; the treasurer may untick lines and records one payout.
- A payout is never edited or deleted. A wrong one is voided with a reason; its lines go back to Approved. This matches how income payments already work.
- Payout date may not be in the future (one day's grace for the server clock, as elsewhere).

**Years**

- An expense line belongs to the fund's finance year whose date range contains its event date, or its purchase date when general. The year is set when the line is approved.
- Approving and paying need that year to be OPEN, as with income. Submitting a receipt never depends on a year.
- If no OPEN year covers the date, approval (and saving a charge) is refused with a plain message naming the date and offering to count it in the fund's current open year instead. (Claude's call.)
- A year cannot be closed while it has Approved unpaid expense lines; the close screen shows how many there are (a count, not a list; decided by Mustafa on December 25, 2026). Waiting receipts do not block closing, because they have no year yet. (Claude's call.)
- The Niyaz fund needs its own years, created by the Super Admin before the Niyaz treasurer can approve anything. Takhmeen rate fields do not apply to it.

**Privacy and safety**

- All finance endpoints stay closed to `ADMIN`. `EndpointAccessTest` must list every new endpoint.
- A secretary must be refused on every income endpoint.
- Receipt files are served only through an authenticated endpoint that applies the same visibility rules as the receipt.
- Amounts stay out of logs and email subjects.
- Every create, change, approve, send back, payout and void is written to the existing finance audit log.

## 7. Screens

The six mockups at the link above are the reference for layout, wording and tone. Same look as the takhmeen screens (`web/src/pages/admin/finance/ui.tsx`).

**For shoppers (main site menu, outside the admin area)**

1. **My expenses.** "You are owed" total split into waiting and approved; "Add a receipt"; Open and Paid lists; a sent-back receipt shows the reason and a Fix button.
2. **Add a receipt.** Photo or file, total, store, date, a "Do not repay me" tick box, then "What was it for?" with one part by default and "Add another part". Most-used categories as buttons, "More categories…" opens the full searchable list. A line confirms the parts add up.
3. **Team receipts** (Shopping Coordinator only, not drawn). The same list for every shopper, read-only, filter by shopper and status.

**For treasurers and secretaries (Admin → FMB Finance, and a new Admin → Niyaz Finance)**

FMB Finance gains an **Income | Expenses** switch. Income holds today's tabs unchanged. Expenses holds:

4. **Overview.** Collected, spent, left after spending, still to pay out ("Collected" and "left after spending" are shown only to people who may see that fund's income, so never to a secretary, and not at all for the Niyaz fund until it has income); spending by category; cost of each thaali (shopping named for it, caterer, cleaners) with a row for general costs; Excel export. Uses the head counts the site already has to show cost per thaali served and per person at a niyaz.
5. **To review** (treasurer). Waiting receipts oldest first; photo beside the parts; another fund's part shown greyed; Approve moves to the next receipt.
6. **To pay** (treasurer). People owed, shoppers then caterers, helpers and cleaners; record one payout. Also where the treasurer adds an expense paid from the fund.
7. **Caterers and cleaners** (secretary; treasurer and Janab may view). Events list with "Not entered" markers; the charge form.
8. **All expenses** (not drawn). Searchable, filterable list of every expense line with export.
9. **Expense categories** and **Helpers and cleaners** (not drawn). Add, rename, retire. A used category can be retired, not deleted.

Niyaz Finance has the Expenses tabs only, for niyaz events.

Tabs show a count where something is waiting, as Post-dated checks does today. Finance-only users keep landing on a finance screen instead of the admin dashboard.

## 8. Files

- Photos are shrunk in the browser before upload (target about 0.3 MB, longest side about 1600 px). PDFs are accepted as they are, since many online orders produce a PDF.
- Up to three files per receipt. Allowed types: JPEG, PNG, WebP, PDF. Server-side limit 5 MB per file, set explicitly in both nginx and Spring (nothing sets it today, so defaults apply).
- Files are stored on the server's disk in a new Docker volume, not in the database. Lists never load files; a file loads only when a receipt is opened.
- Expected volume: 10 to 15 receipts a week, about 150 to 250 MB a year.
- The production backup script (`scripts/backup-prod-db.sh`) saves only the database today and must be extended to save the files.

## 9. Constraints

- Java 21, Spring Boot, Flyway (next migration is V44), Postgres 16; React, TypeScript, Vite, Tailwind. Follow the patterns of `com.acme.rsvp.finance` and `web/src/pages/admin/finance/`.
- No existing migration may be changed. No real names or amounts in tests, design pages or QA.
- `finance_departments.pledge_role` and `finance_years` rate columns are required today and were designed for takhmeen; the Niyaz fund has no pledges yet.
- `WebSecurityConfig` currently opens `/api/finance/**` to `SUPER_ADMIN`, `FMB_TAKHMEEN`, `FMB_TREASURER` only.
- Production and QA are deployed by Mustafa by hand with Docker Compose; the new file volume needs adding to both compose files.

## 10. Stages

Each stage is usable on its own and deployed separately.

1. **Receipts.** Umoor and Niyaz fund, new roles, expense categories, file storage, My expenses, Add a receipt, Team receipts, To review, To pay (shoppers), All expenses.
2. **Caterers and cleaners.** Helpers and cleaners list, charge entry, To pay for caterers and cleaners.
3. **Overview and reports.** Overview, cost per thaali and per niyaz, exports, a one-page repayment statement (PDF).
4. **Later, each decided separately:** starting a receipt from the Shopping List Generator with the event and store filled in; email to a shopper when a receipt is sent back or paid; importing history from the two spreadsheets.

## 11. Left to the builder

- Table and column names, and how payees (a person, a chef, a cleaner) are modelled for payouts.
- How umoor is represented, and how `pledge_role` and year rates are handled for a fund without takhmeen.
- How Janab's view-only access to the Niyaz fund is expressed.
- How `FinanceAccess` capabilities are split between income and expenses.
- URL paths, component breakdown, and the exact image-shrinking method.
- How far back and forward the "For" list of events reaches (suggested: 30 days back, 14 days forward, with a way to pick an older event).

## 12. Open items for Mustafa

1. Importing the history from the two spreadsheets is deferred (Mustafa, December 24); decide later.
2. Free disk space on the server: see the stage 1 plan.
