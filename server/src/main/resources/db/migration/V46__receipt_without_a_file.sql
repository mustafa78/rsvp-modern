-- A receipt may have no photo when there is none to attach (cash salaam, ikraam):
-- the person submitting says why, and the treasurer reviews it knowing that.
ALTER TABLE finance_receipts ADD COLUMN no_file_reason VARCHAR(300);
