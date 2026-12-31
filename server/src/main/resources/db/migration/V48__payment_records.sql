-- Where a copy of every payment record of the fund is emailed (the treasurers' own archive).
-- Set by the Super Admin on the fund's Years screen; empty means no copy is sent.
ALTER TABLE finance_departments ADD COLUMN records_email VARCHAR(255);

-- When the payment's record was last emailed. Null: not emailed (email off, or it failed).
ALTER TABLE finance_payouts ADD COLUMN record_emailed_at TIMESTAMPTZ;
