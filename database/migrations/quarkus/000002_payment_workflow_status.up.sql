-- Preserve every legacy value and its default; allow the existing Quarkus workflow states.
ALTER TABLE payment_record MODIFY payment_status
    ENUM('Pending','Success','Failed','Refunded','Cancelled','Unpaid','Partial','Paid','Overdue','Waived')
    DEFAULT 'Success' COMMENT 'Payment record status, including Quarkus workflow states';
