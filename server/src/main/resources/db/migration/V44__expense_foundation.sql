-- Expense tracking foundation: umoors, the Niyaz fund, expense roles, categories, receipts,
-- expense lines and payouts.
--
-- A fund (finance department) now belongs to an umoor. A fund without a pledge role keeps no
-- income records (Niyaz). Its secretary records expenses; its viewer may only look at them.

CREATE TABLE finance_umoors (
  id         BIGSERIAL    PRIMARY KEY,
  code       VARCHAR(30)  NOT NULL UNIQUE,
  name       VARCHAR(100) NOT NULL,
  active     BOOLEAN      NOT NULL DEFAULT TRUE,
  created_at TIMESTAMPTZ  NOT NULL DEFAULT now()
);

INSERT INTO finance_umoors (code, name)
VALUES ('FAIZ_AL_MAWAID', 'Umoor Faiz al-Mawaid al-Burhaniyah');

-- ---------------------------------------------------------------- funds

ALTER TABLE finance_departments ADD COLUMN umoor_id BIGINT REFERENCES finance_umoors(id);
UPDATE finance_departments SET umoor_id = (SELECT id FROM finance_umoors WHERE code = 'FAIZ_AL_MAWAID');
ALTER TABLE finance_departments ALTER COLUMN umoor_id SET NOT NULL;

ALTER TABLE finance_departments ADD COLUMN secretary_role VARCHAR(50);   -- may record expenses (charges)
ALTER TABLE finance_departments ADD COLUMN viewer_role    VARCHAR(50);   -- may only view expenses
ALTER TABLE finance_departments ALTER COLUMN pledge_role DROP NOT NULL;  -- null: the fund keeps no income

UPDATE finance_departments SET secretary_role = 'FMB_SECRETARY' WHERE code = 'FMB';

INSERT INTO finance_departments (code, name, pledge_role, collect_role, secretary_role, viewer_role, umoor_id)
SELECT 'NIYAZ', 'Niyaz', NULL, 'NIYAZ_TREASURER', 'NIYAZ_SECRETARY', 'FMB_TAKHMEEN', u.id
FROM finance_umoors u
WHERE u.code = 'FAIZ_AL_MAWAID';

-- ---------------------------------------------------------------- roles

INSERT INTO roles (name, description, protected_role)
SELECT v.name, v.description, v.protected_role
FROM (VALUES
  ('SHOPPER',         'Submits own receipts for repayment',                         FALSE),
  ('FMB_SECRETARY',   'FMB finance: record and view expenses; no income figures',   TRUE),
  ('NIYAZ_TREASURER', 'Niyaz finance: review and repay expenses; set up categories', TRUE),
  ('NIYAZ_SECRETARY', 'Niyaz finance: record and view expenses',                    TRUE)
) AS v(name, description, protected_role)
WHERE NOT EXISTS (SELECT 1 FROM roles r WHERE r.name = v.name);

UPDATE roles SET protected_role = TRUE
WHERE name IN ('FMB_SECRETARY', 'NIYAZ_TREASURER', 'NIYAZ_SECRETARY');

-- ---------------------------------------------------------------- categories

-- system_code marks the categories the application relies on: they cannot be renamed, retired
-- or deleted. CATERING and CLEANING are used by charges, never by receipts.
CREATE TABLE finance_expense_categories (
  id            BIGSERIAL   PRIMARY KEY,
  department_id BIGINT      NOT NULL REFERENCES finance_departments(id),
  name          VARCHAR(60) NOT NULL,
  system_code   VARCHAR(20) CHECK (system_code IS NULL OR system_code IN ('OTHER', 'CATERING', 'CLEANING')),
  active        BOOLEAN     NOT NULL DEFAULT TRUE,
  created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX ux_finance_expense_categories_name
  ON finance_expense_categories (department_id, lower(name));
CREATE UNIQUE INDEX ux_finance_expense_categories_system
  ON finance_expense_categories (department_id, system_code) WHERE system_code IS NOT NULL;

INSERT INTO finance_expense_categories (department_id, name, system_code)
SELECT d.id,
       CASE WHEN v.name = 'Containers' AND d.code = 'FMB' THEN 'Thaali containers' ELSE v.name END,
       v.system_code
FROM finance_departments d
CROSS JOIN (VALUES
  ('Groceries',        NULL),
  ('Kitchen supplies', NULL),
  ('Containers',       NULL),
  ('Maintenance',      NULL),
  ('Other',            'OTHER'),
  ('Catering',         'CATERING'),
  ('Cleaning',         'CLEANING')
) AS v(name, system_code)
WHERE d.code IN ('FMB', 'NIYAZ');

-- ---------------------------------------------------------------- receipts

CREATE TABLE finance_receipts (
  id           BIGSERIAL     PRIMARY KEY,
  submitted_by BIGINT        NOT NULL REFERENCES persons(id),
  store_id     BIGINT        REFERENCES ingredient_stores(id),
  store_name   VARCHAR(100)  NOT NULL,   -- copied from the store when one was picked
  purchased_on DATE          NOT NULL,
  total        NUMERIC(10,2) NOT NULL CHECK (total > 0),
  note         VARCHAR(500),
  no_repayment BOOLEAN       NOT NULL DEFAULT FALSE,   -- the shopper's own contribution
  fund_paid    BOOLEAN       NOT NULL DEFAULT FALSE,   -- paid directly from the fund
  created_at   TIMESTAMPTZ   NOT NULL DEFAULT now(),
  updated_at   TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_finance_receipts_submitted_by ON finance_receipts (submitted_by);

CREATE TABLE finance_receipt_files (
  id            BIGSERIAL    PRIMARY KEY,
  receipt_id    BIGINT       NOT NULL REFERENCES finance_receipts(id) ON DELETE CASCADE,
  storage_key   VARCHAR(100) NOT NULL UNIQUE,
  content_type  VARCHAR(50)  NOT NULL,
  size_bytes    BIGINT       NOT NULL CHECK (size_bytes > 0),
  original_name VARCHAR(200),
  created_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_finance_receipt_files_receipt ON finance_receipt_files (receipt_id);

-- ---------------------------------------------------------------- payouts

-- Money paid back to one person. Never edited or deleted: a wrong payout is voided with a reason.
CREATE TABLE finance_payouts (
  id              BIGSERIAL     PRIMARY KEY,
  department_id   BIGINT        NOT NULL REFERENCES finance_departments(id),
  payee_person_id BIGINT        NOT NULL REFERENCES persons(id),
  paid_on         DATE          NOT NULL,
  method          VARCHAR(10)   NOT NULL CHECK (method IN ('CHECK', 'ZELLE', 'CASH')),
  reference       VARCHAR(100),
  amount          NUMERIC(10,2) NOT NULL CHECK (amount > 0),
  recorded_by     BIGINT        REFERENCES persons(id),
  created_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
  voided_at       TIMESTAMPTZ,
  voided_by       BIGINT        REFERENCES persons(id),
  void_reason     VARCHAR(300)
);
CREATE INDEX ix_finance_payouts_department ON finance_payouts (department_id, paid_on);
CREATE INDEX ix_finance_payouts_payee ON finance_payouts (payee_person_id);

-- ---------------------------------------------------------------- expense lines

-- One part of an expense, charged to one fund. A receipt has one or more lines; a charge
-- (stage 2) has none. SETTLED means approved with nothing to repay: the shopper's contribution,
-- or paid from the fund.
CREATE TABLE finance_expense_lines (
  id               BIGSERIAL     PRIMARY KEY,
  department_id    BIGINT        NOT NULL REFERENCES finance_departments(id),
  receipt_id       BIGINT        REFERENCES finance_receipts(id) ON DELETE CASCADE,
  source           VARCHAR(10)   NOT NULL CHECK (source IN ('RECEIPT', 'CHARGE')),
  -- An event with expenses cannot be deleted.
  event_id         BIGINT        REFERENCES events(id) ON DELETE RESTRICT,
  category_id      BIGINT        NOT NULL REFERENCES finance_expense_categories(id),
  description      VARCHAR(200),
  amount           NUMERIC(10,2) NOT NULL CHECK (amount > 0),
  status           VARCHAR(10)   NOT NULL DEFAULT 'WAITING'
                   CHECK (status IN ('WAITING', 'APPROVED', 'SENT_BACK', 'PAID', 'SETTLED')),
  payee_person_id  BIGINT        REFERENCES persons(id),
  year_id          BIGINT        REFERENCES finance_years(id),
  expense_date     DATE          NOT NULL,
  sent_back_reason VARCHAR(300),
  reviewed_by      BIGINT        REFERENCES persons(id),
  reviewed_at      TIMESTAMPTZ,
  payout_id        BIGINT        REFERENCES finance_payouts(id),
  created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
  updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_finance_expense_lines_dept_status ON finance_expense_lines (department_id, status);
CREATE INDEX ix_finance_expense_lines_receipt ON finance_expense_lines (receipt_id);
CREATE INDEX ix_finance_expense_lines_event ON finance_expense_lines (event_id);
CREATE INDEX ix_finance_expense_lines_year ON finance_expense_lines (year_id);
CREATE INDEX ix_finance_expense_lines_payout ON finance_expense_lines (payout_id);
CREATE INDEX ix_finance_expense_lines_payee ON finance_expense_lines (payee_person_id);
CREATE INDEX ix_finance_expense_lines_category ON finance_expense_lines (category_id);
