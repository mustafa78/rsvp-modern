-- Post-dated checks a family has handed over. A check is only held until its date: it does not
-- count as money received. When the treasurer marks it deposited, a payment is created and linked
-- here. Like payments, a check is never deleted: it is cancelled or marked returned, with a reason.
CREATE TABLE finance_post_dated_checks (
  id              BIGSERIAL     PRIMARY KEY,
  year_id         BIGINT        NOT NULL REFERENCES finance_years(id),
  person_id       BIGINT        NOT NULL REFERENCES persons(id),
  kind            VARCHAR(20)   NOT NULL CHECK (kind IN ('TAKHMEEN', 'ZABIHAT', 'OTHER')),
  contribution_id BIGINT        REFERENCES finance_contributions(id),
  check_date      DATE          NOT NULL,
  check_number    VARCHAR(50),
  amount          NUMERIC(10,2) NOT NULL CHECK (amount > 0),
  note            VARCHAR(500),
  status          VARCHAR(12)   NOT NULL DEFAULT 'HELD'
                  CHECK (status IN ('HELD', 'DEPOSITED', 'RETURNED', 'CANCELLED')),
  -- The payment made when the check was deposited. Kept when the check is later returned.
  payment_id      BIGINT        REFERENCES finance_payments(id),
  deposited_on    DATE,
  closed_at       TIMESTAMPTZ,           -- when it was cancelled or marked returned
  closed_by       BIGINT        REFERENCES persons(id),
  close_reason    VARCHAR(255),
  recorded_by     BIGINT        REFERENCES persons(id),
  created_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
  CHECK ((kind = 'OTHER') = (contribution_id IS NOT NULL)),
  CHECK ((status IN ('DEPOSITED', 'RETURNED')) = (payment_id IS NOT NULL))
);
CREATE INDEX ix_finance_checks_year_status ON finance_post_dated_checks (year_id, status, check_date);
CREATE INDEX ix_finance_checks_person ON finance_post_dated_checks (person_id);
CREATE INDEX ix_finance_checks_payment ON finance_post_dated_checks (payment_id);
