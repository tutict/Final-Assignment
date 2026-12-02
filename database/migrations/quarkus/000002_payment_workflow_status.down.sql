-- Strict ALTER rejects rollback while any workflow-only value remains.
-- Review and explicitly migrate those rows before retrying; never coerce their status.
SET @quarkus_previous_sql_mode = @@SESSION.sql_mode;
SET SESSION sql_mode = 'STRICT_ALL_TABLES,NO_ENGINE_SUBSTITUTION';
ALTER TABLE payment_record MODIFY payment_status
    ENUM('Pending','Success','Failed','Refunded','Cancelled') DEFAULT 'Success' COMMENT 'Payment status';
SET SESSION sql_mode = @quarkus_previous_sql_mode;
