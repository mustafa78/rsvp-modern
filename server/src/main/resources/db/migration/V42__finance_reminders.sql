-- Balance-due reminders. Each email sent is recorded, so the treasurer can see who was reminded
-- and when, and reminders are not repeated by accident.

ALTER TABLE finance_departments ADD COLUMN payment_instructions VARCHAR(1000);

CREATE TABLE finance_reminders (
  id        BIGSERIAL     PRIMARY KEY,
  year_id   BIGINT        NOT NULL REFERENCES finance_years(id),
  person_id BIGINT        NOT NULL REFERENCES persons(id),
  balance   NUMERIC(10,2) NOT NULL,   -- what the email said was due
  sent_at   TIMESTAMPTZ   NOT NULL DEFAULT now(),
  sent_by   BIGINT        REFERENCES persons(id)
);
CREATE INDEX ix_finance_reminders_year ON finance_reminders (year_id, person_id);
