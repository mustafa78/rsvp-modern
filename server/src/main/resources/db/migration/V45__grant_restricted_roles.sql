-- A grant-restricted role: only a Super Admin may give or take this role, but holding it does not
-- lock the account (unlike protected_role, which also puts the holder's account out of an Admin's
-- reach and hides the role from Admins). Admins still see the role and manage the holder's account.
ALTER TABLE roles ADD COLUMN grant_restricted BOOLEAN NOT NULL DEFAULT FALSE;

-- The Shopping Coordinator reads every shopper's receipts and their files, so an Admin must not be
-- able to give it to themselves. People who already hold it keep it; only the flag on the role changes.
UPDATE roles SET grant_restricted = TRUE WHERE name = 'SHOPPING_COORDINATOR';
