-- A strict ALTER refuses rollback while any stored reason exceeds 255
-- characters. Never truncate or delete those records to force rollback.
SET @go_reason_old_sql_mode = @@SESSION.sql_mode;
SET SESSION sql_mode = CONCAT_WS(',', @@SESSION.sql_mode, 'STRICT_ALL_TABLES');
ALTER TABLE appeal_record
    MODIFY COLUMN rejection_reason VARCHAR(255) NULL COMMENT 'Appeal rejection reason';
SET SESSION sql_mode = @go_reason_old_sql_mode;
