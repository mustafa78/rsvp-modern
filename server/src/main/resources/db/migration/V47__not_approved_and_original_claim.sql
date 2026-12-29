-- A treasurer may approve less than was claimed. The part not approved is its own line,
-- DECLINED, with the reason: it is owed to nobody and counts in no year.
ALTER TABLE finance_expense_lines DROP CONSTRAINT finance_expense_lines_status_check;
ALTER TABLE finance_expense_lines ADD CONSTRAINT finance_expense_lines_status_check
  CHECK (status IN ('WAITING', 'APPROVED', 'SENT_BACK', 'PAID', 'SETTLED', 'DECLINED'));
ALTER TABLE finance_expense_lines ADD COLUMN declined_reason VARCHAR(300);

-- When a treasurer changes how a receipt is split, what the shopper claimed is kept here
-- (JSON), so the change never hides it. Null while nobody has changed the split.
ALTER TABLE finance_receipts ADD COLUMN shopper_claim TEXT;
