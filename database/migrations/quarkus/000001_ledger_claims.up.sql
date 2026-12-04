-- Stop old shared-table writers. Do not auto-classify historical rows.
ALTER TABLE sys_request_history
    ADD COLUMN quarkus_generation BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN quarkus_owner VARCHAR(64) NOT NULL DEFAULT '',
    ADD COLUMN quarkus_error VARCHAR(500) NOT NULL DEFAULT '',
    ADD COLUMN quarkus_fingerprint VARCHAR(71) NOT NULL DEFAULT '',
    ADD COLUMN record_kind VARCHAR(16) NOT NULL DEFAULT 'LEGACY';
