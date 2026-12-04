-- Run with all old writers stopped. Reuse the exact Go 000005 protocol.
-- Complete installations are validated; partial installations are never repaired implicitly.
DELIMITER $$
DROP PROCEDURE IF EXISTS quarkus_install_shared_rag$$
CREATE PROCEDURE quarkus_install_shared_rag()
BEGIN
    DECLARE parts INT;
    SELECT (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='rag_processing_counter')
         + (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND
              ((table_name='rag_chunk' AND column_name='processing_generation') OR
               (table_name='rag_embedding_task' AND column_name IN ('processing_generation','lease_owner','lease_until')))) INTO parts;
    IF parts = 0 THEN
        CREATE TABLE rag_processing_counter(id TINYINT UNSIGNED PRIMARY KEY,generation BIGINT NOT NULL) ENGINE=InnoDB;
        INSERT INTO rag_processing_counter(id,generation) VALUES(1,0);
        ALTER TABLE rag_chunk ADD COLUMN processing_generation BIGINT NOT NULL DEFAULT 0;
        ALTER TABLE rag_embedding_task ADD COLUMN processing_generation BIGINT NOT NULL DEFAULT 0,
            ADD COLUMN lease_owner VARCHAR(64) NOT NULL DEFAULT '', ADD COLUMN lease_until DATETIME(3) NULL;
    ELSEIF parts <> 5 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Partial shared RAG protocol: inspect and repair explicitly';
    END IF;
    IF (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND
         ((table_name='rag_processing_counter' AND column_name='id' AND data_type='tinyint' AND column_type LIKE '%unsigned%' AND column_key='PRI') OR
          (table_name='rag_processing_counter' AND column_name='generation' AND data_type='bigint' AND is_nullable='NO') OR
          (table_name='rag_chunk' AND column_name='processing_generation' AND data_type='bigint' AND is_nullable='NO') OR
          (table_name='rag_embedding_task' AND column_name='processing_generation' AND data_type='bigint' AND is_nullable='NO') OR
          (table_name='rag_embedding_task' AND column_name='lease_owner' AND data_type='varchar' AND character_maximum_length>=64 AND is_nullable='NO') OR
          (table_name='rag_embedding_task' AND column_name='lease_until' AND data_type='datetime' AND datetime_precision=3 AND is_nullable='YES'))) <> 6 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Incompatible shared RAG protocol schema';
    END IF;
    IF (SELECT COUNT(*) FROM rag_processing_counter WHERE id=1 AND generation >= GREATEST(
            (SELECT COALESCE(MAX(processing_generation),0) FROM rag_chunk),
            (SELECT COALESCE(MAX(processing_generation),0) FROM rag_embedding_task))) <> 1 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='RAG counter missing or regressed: never reset it';
    END IF;
END$$
CALL quarkus_install_shared_rag()$$
DROP PROCEDURE quarkus_install_shared_rag$$
DELIMITER ;
