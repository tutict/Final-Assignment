-- Apply before starting upgraded Go RAG workers. Keep the counter across deletes.
CREATE TABLE rag_processing_counter (
    id TINYINT UNSIGNED PRIMARY KEY,
    generation BIGINT NOT NULL
) ENGINE=InnoDB;
INSERT INTO rag_processing_counter(id,generation) VALUES(1,0);
ALTER TABLE rag_chunk ADD COLUMN processing_generation BIGINT NOT NULL DEFAULT 0;
ALTER TABLE rag_embedding_task
    ADD COLUMN processing_generation BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN lease_owner VARCHAR(64) NOT NULL DEFAULT '',
    ADD COLUMN lease_until DATETIME(3) NULL;
