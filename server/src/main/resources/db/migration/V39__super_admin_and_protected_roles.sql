-- Super Admin and protected roles.
--
-- A protected role can only be given, removed or edited by a Super Admin, and an account
-- holding one can only be changed by a Super Admin. This keeps Admins away from finance
-- roles, which they could otherwise grant to themselves.

ALTER TABLE roles ADD COLUMN protected_role BOOLEAN NOT NULL DEFAULT FALSE;

INSERT INTO roles (name, description)
SELECT v.name, v.description
FROM (VALUES
  ('SUPER_ADMIN',   'Developer only. Everything an Admin can do, plus finance and protected roles'),
  ('FMB_TAKHMEEN',  'FMB finance: record and edit takhmeen; view collection'),
  ('FMB_TREASURER', 'FMB finance: record payments; view takhmeen and collection')
) AS v(name, description)
WHERE NOT EXISTS (SELECT 1 FROM roles r WHERE r.name = v.name);

UPDATE roles SET protected_role = TRUE
WHERE name IN ('SUPER_ADMIN', 'ADMIN', 'FMB_TAKHMEEN', 'FMB_TREASURER');

-- Null means the password has not been changed since this was introduced.
-- Finance screens will require it to be set.
ALTER TABLE persons ADD COLUMN password_changed_at TIMESTAMPTZ;

-- The developer is the first Super Admin.
INSERT INTO person_roles (person_id, role)
SELECT p.id, 'SUPER_ADMIN'
FROM persons p
WHERE p.its_number = '30702039'
  AND NOT EXISTS (
    SELECT 1 FROM person_roles pr WHERE pr.person_id = p.id AND pr.role = 'SUPER_ADMIN');
