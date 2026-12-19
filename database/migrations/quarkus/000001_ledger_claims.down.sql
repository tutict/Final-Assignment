-- Stop upgraded writers first. This does not remove generic RAG/Go fields.
ALTER TABLE sys_request_history
    DROP COLUMN record_kind,
    DROP COLUMN quarkus_fingerprint,
    DROP COLUMN quarkus_error,
    DROP COLUMN quarkus_owner,
    DROP COLUMN quarkus_generation;
