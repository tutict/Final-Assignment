-- Stop upgraded Go writers before reverting this migration.
ALTER TABLE sys_request_history
    DROP COLUMN go_error,
    DROP COLUMN go_owner,
    DROP COLUMN go_generation;
