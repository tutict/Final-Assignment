-- Shared Go/Quarkus fields and monotonic counter intentionally survive Quarkus rollback.
SELECT 'Shared RAG generation/lease schema and counter retained' AS rollback_note;
