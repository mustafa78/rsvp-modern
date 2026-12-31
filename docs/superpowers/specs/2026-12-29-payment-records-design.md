# Payment records

Approved by Mustafa in conversation, December 29, 2026.

## Why

The treasurers want to be able to produce receipts a couple of years later for an audit, from somewhere
other than the site. The shopper should be told when they have been paid. Email is not working yet, so
the same document must be available as a download in the meantime.

## What is built

**A payment record.** One PDF per payment (payout): fund, payment number, who was paid, when, how, the
reference, the amount, who recorded it; a table of the expenses it paid (date, store, for, category,
description, amount); any part of those receipts that was not approved, with the reason; then each
receipt's photos and PDFs, labelled. The server makes it on request from the payment's lines, so it is
never stored and never stale.

**Where it is downloaded.**
- To pay: in the notice after a payment is recorded, and on every row of Recent payments.
- My expenses: on a paid part, for the person who was paid.
- A voided payment has no record: its lines no longer belong to it.

**Email.** When a payment is recorded, one email goes to the person paid, with a copy to the fund's
records mailbox, the payment record attached. It is sent automatically, after the payment is saved, and
never stops the payment if it fails. When a payment is voided, a short notice goes to the same two
places. Each payment shows whether its record was emailed, and a treasurer can send it (again) by hand,
which is how payments made while email is off get their email once it works.

- The subject carries no amount: "FMB payment record No. 42".
- Above 15 MB the email carries the record without the photos and says the full one is on the site.
- With email off, nothing is sent and nothing is logged; the status reads "Not emailed".

**The records mailbox.** One address per fund, set by the Super Admin on the fund's Years screen. Not
in the code or a migration: it is typed once on production, so the addresses are not in the repository
and QA cannot email the real mailboxes. Empty means no copy is sent.

**Backups.** Receipt archives are kept 45 days (was 7).

## Decisions

- Email is automatic (Mustafa). The confirm box says who will be emailed.
- Receipt photos may go to Gmail (Mustafa): the receipts are groceries, nothing sensitive.
- Payments only. A shopper's contribution and an expense paid from the fund have no payment, so they
  are not emailed. A "download all records for a period" belongs to the reports stage.

## Approaches considered

1. **Server makes the PDF on request (chosen).** One code path for download and email; always matches
   the database; nothing extra to back up.
2. Browser makes the PDF (jsPDF is already used for reports). Cannot be attached to an email the server
   sends, so email would need a second implementation.
3. Store each PDF when the payment is recorded. A stored copy is what an auditor would want unchanged,
   but receipts cannot change once paid, so the regenerated one is the same, and storing adds files to
   keep and back up.

## Access

- Download from the fund's screens: anyone who may read that fund's expenses.
- Download from My expenses: only the person paid (and the Super Admin).
- Send by hand: the fund's treasurer. Records mailbox: the Super Admin.

## Left to the builder

PDF layout; library (PDFBox, with a WebP reader for the few photos kept as WebP).

## Added December 31, 2026: notices that something needs doing

Asked for by the Niyaz treasurer in testing; approved by Mustafa.

- **Morning summary.** Each day at 7:00 am Washington time, each fund with receipts waiting for review
  emails everyone who holds its treasurer role: how many are waiting, who submitted them and from which
  store (the first ten), and how many people are waiting to be paid. No amounts. A daily summary, not one
  email per receipt, so the inbox stays quiet as volume grows; it repeats each morning while anything waits.
- **Sent back.** When a treasurer sends a receipt back, the shopper is emailed the reason and a link to fix it.
- Both are off while email is off, and neither can undo the action that caused it.
