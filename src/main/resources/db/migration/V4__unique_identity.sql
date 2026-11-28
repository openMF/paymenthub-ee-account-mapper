-- PHEE-506: registration checks for the payee, then inserts, so two concurrent registrations of the same payee
-- both inserted, and every later lookup of that payee failed (a find returning Optional found two rows).
-- One identity per (institution, payee), and one per master ID. The service reads a duplicate key on insert as
-- "Beneficiary already registered".
--
-- If an existing database already has duplicates, this migration fails: find them with
--   SELECT registering_institution_id, payee_identity, COUNT(*) FROM identity_details
--   GROUP BY registering_institution_id, payee_identity HAVING COUNT(*) > 1;
-- and delete the extra identity rows (and their payment_modality_details rows), then run `flyway repair` (or delete
-- the failed V4 row from flyway_schema_history) and restart.
-- One statement, so it's all or nothing: MySQL DDL isn't transactional, and a second ALTER failing would leave the first
-- constraint in place, and the retry would fail on it.
ALTER TABLE identity_details
    ADD CONSTRAINT uq_identity_institution_payee UNIQUE (registering_institution_id, payee_identity),
    ADD CONSTRAINT uq_identity_master_id UNIQUE (master_id);
