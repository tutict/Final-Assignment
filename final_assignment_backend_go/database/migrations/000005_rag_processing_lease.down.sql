-- Stop all upgraded workers first. Rebuild the vector index if the counter is reset.
ALTER TABLE rag_embedding_task DROP COLUMN lease_until, DROP COLUMN lease_owner, DROP COLUMN processing_generation;
ALTER TABLE rag_chunk DROP COLUMN processing_generation;
DROP TABLE rag_processing_counter;
