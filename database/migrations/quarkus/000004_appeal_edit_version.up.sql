-- Quarkus edit snapshots preserve administrative state editing while detecting competing writes.
ALTER TABLE appeal_record ADD COLUMN quarkus_edit_version INT NOT NULL DEFAULT 0;
