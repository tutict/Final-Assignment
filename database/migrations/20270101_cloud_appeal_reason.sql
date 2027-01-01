-- Apply through the deployment owner after inspecting the target schema.
-- Widening preserves all existing values. Do not shrink after storing >255 characters.
ALTER TABLE appeal_record MODIFY COLUMN rejection_reason VARCHAR(500) NULL COMMENT '不予受理原因';
