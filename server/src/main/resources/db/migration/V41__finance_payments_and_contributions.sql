-- Collection: payments against takhmeen and Zabihat, and one-off contributions (Fateha thaali
-- sponsorship, FMB hoob) with their own payments.
--
-- Payments are never edited or deleted by hand. A wrong entry is voided with a reason and entered again.

CREATE TABLE finance_contribution_types (
  id               BIGSERIAL     PRIMARY KEY,
  department_id    BIGINT        NOT NULL REFERENCES finance_departments(id),
  code             VARCHAR(30)   NOT NULL,
  name             VARCHAR(100)  NOT NULL,
  suggested_amount NUMERIC(10,2) NOT NULL CHECK (suggested_amount >= 0),
  sort_order       INT           NOT NULL DEFAULT 0,
  active           BOOLEAN       NOT NULL DEFAULT TRUE,
  created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
  UNIQUE (department_id, code)
);

INSERT INTO finance_contribution_types (department_id, code, name, suggested_amount, sort_order)
SELECT d.id, v.code, v.name, v.amount, v.sort_order
FROM finance_departments d,
     (VALUES ('FATEHA_THAALI_3', 'Fateha thaali, 3-thaali day',               1400.00, 1),
             ('FATEHA_THAALI_2', 'Fateha thaali, 2-thaali day',                953.00, 2),
             ('HOOB_FATEHA',     'FMB hoob: Fateha fruits or mithai',           27.00, 3),
             ('HOOB_KHUSHI',     'FMB hoob: salawat or khushi mithai',          53.00, 4)
     ) AS v(code, name, amount, sort_order)
WHERE d.code = 'FMB';

-- A one-off commitment that is not takhmeen. The giver is a family in the app, or just a name.
CREATE TABLE finance_contributions (
  id          BIGSERIAL     PRIMARY KEY,
  year_id     BIGINT        NOT NULL REFERENCES finance_years(id),
  type_id     BIGINT        NOT NULL REFERENCES finance_contribution_types(id),
  person_id   BIGINT        REFERENCES persons(id),
  payer_name  VARCHAR(150),
  for_date    DATE          NOT NULL,   -- the thaali day or the occasion
  amount      NUMERIC(10,2) NOT NULL CHECK (amount >= 0),
  note        VARCHAR(500),
  recorded_by BIGINT        REFERENCES persons(id),
  created_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
  updated_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
  CHECK (person_id IS NOT NULL OR payer_name IS NOT NULL)
);
CREATE INDEX ix_finance_contributions_year ON finance_contributions (year_id);

CREATE TABLE finance_payments (
  id              BIGSERIAL     PRIMARY KEY,
  year_id         BIGINT        NOT NULL REFERENCES finance_years(id),
  person_id       BIGINT        REFERENCES persons(id),
  payer_name      VARCHAR(150),
  kind            VARCHAR(20)   NOT NULL CHECK (kind IN ('TAKHMEEN', 'ZABIHAT', 'OTHER')),
  contribution_id BIGINT        REFERENCES finance_contributions(id),
  paid_on         DATE          NOT NULL,
  -- Null only for an opening amount brought in from the spreadsheet with no payment type.
  method          VARCHAR(10)   CHECK (method IS NULL OR method IN ('CHECK', 'ZELLE', 'CASH')),
  reference       VARCHAR(100),          -- check number or Zelle note
  amount          NUMERIC(10,2) NOT NULL CHECK (amount > 0),
  note            VARCHAR(500),
  imported        BOOLEAN       NOT NULL DEFAULT FALSE,
  recorded_by     BIGINT        REFERENCES persons(id),
  created_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
  voided_at       TIMESTAMPTZ,
  voided_by       BIGINT        REFERENCES persons(id),
  void_reason     VARCHAR(255),
  CHECK ((kind = 'OTHER') = (contribution_id IS NOT NULL)),
  CHECK (person_id IS NOT NULL OR payer_name IS NOT NULL),
  CHECK (kind = 'OTHER' OR person_id IS NOT NULL)
);
CREATE INDEX ix_finance_payments_year ON finance_payments (year_id);
CREATE INDEX ix_finance_payments_person ON finance_payments (person_id);
CREATE INDEX ix_finance_payments_contribution ON finance_payments (contribution_id);
