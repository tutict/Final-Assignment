-- The HTTP/workflow contract allows 500 characters, not 500 bytes.
-- Apply before enabling those requests on an existing traffic schema.
ALTER TABLE appeal_record
    MODIFY COLUMN rejection_reason VARCHAR(500) NULL COMMENT 'Appeal rejection reason, up to 500 characters';
