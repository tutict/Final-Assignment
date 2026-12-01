-- Run before deploying the Go ledger writer. Existing non-Go writers do not
-- participate in ownership fencing; see the hardening migration guide.
ALTER TABLE sys_request_history
    ADD COLUMN go_generation BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN go_owner VARCHAR(64) NOT NULL DEFAULT '',
    ADD COLUMN go_error VARCHAR(500) NOT NULL DEFAULT '';
