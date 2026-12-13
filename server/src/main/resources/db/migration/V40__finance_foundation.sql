-- Finance foundation: departments, years, pledges and an audit trail.
--
-- Figures here are visible only to a department's own finance roles and to a Super Admin.
-- Payments and one-off contributions arrive in a later migration.

CREATE TABLE finance_departments (
  id           BIGSERIAL    PRIMARY KEY,
  code         VARCHAR(30)  NOT NULL UNIQUE,
  name         VARCHAR(100) NOT NULL,
  pledge_role  VARCHAR(50)  NOT NULL,   -- may record pledges (takhmeen)
  collect_role VARCHAR(50)  NOT NULL,   -- may record payments
  active       BOOLEAN      NOT NULL DEFAULT TRUE,
  created_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);

INSERT INTO finance_departments (code, name, pledge_role, collect_role)
VALUES ('FMB', 'Faiz al-Mawaid al-Burhaniyah', 'FMB_TAKHMEEN', 'FMB_TREASURER');

CREATE TABLE finance_years (
  id              BIGSERIAL     PRIMARY KEY,
  department_id   BIGINT        NOT NULL REFERENCES finance_departments(id),
  label           VARCHAR(30)   NOT NULL,
  starts_on       DATE          NOT NULL,
  ends_on         DATE          NOT NULL,
  first_unit_rate NUMERIC(10,2) NOT NULL CHECK (first_unit_rate >= 0),
  multi_unit_rate NUMERIC(10,2) NOT NULL CHECK (multi_unit_rate >= 0),
  status          VARCHAR(10)   NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT', 'OPEN', 'CLOSED')),
  created_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
  CHECK (ends_on > starts_on),
  UNIQUE (department_id, label)
);

CREATE TABLE finance_pledges (
  id                BIGSERIAL     PRIMARY KEY,
  year_id           BIGINT        NOT NULL REFERENCES finance_years(id) ON DELETE CASCADE,
  person_id         BIGINT        NOT NULL REFERENCES persons(id),
  kind              VARCHAR(20)   NOT NULL CHECK (kind IN ('TAKHMEEN', 'ZABIHAT')),
  units             NUMERIC(6,2)  CHECK (units IS NULL OR units >= 0),
  calculated_amount NUMERIC(10,2),
  amount            NUMERIC(10,2) NOT NULL CHECK (amount >= 0),
  override_reason   VARCHAR(255),
  note              VARCHAR(500),
  imported          BOOLEAN       NOT NULL DEFAULT FALSE,
  pledged_on        DATE          NOT NULL,
  pledged_by        BIGINT        REFERENCES persons(id),
  created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
  updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
  updated_by        BIGINT        REFERENCES persons(id),
  UNIQUE (year_id, person_id, kind)
);
CREATE INDEX ix_finance_pledges_person ON finance_pledges (person_id);

-- Append-only record of who changed what.
CREATE TABLE finance_audit_log (
  id            BIGSERIAL   PRIMARY KEY,
  department_id BIGINT      NOT NULL REFERENCES finance_departments(id),
  entity        VARCHAR(20) NOT NULL,
  entity_id     BIGINT,
  action        VARCHAR(20) NOT NULL,
  before_json   TEXT,
  after_json    TEXT,
  actor_id      BIGINT      REFERENCES persons(id),
  at            TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_finance_audit_entity ON finance_audit_log (entity, entity_id);
