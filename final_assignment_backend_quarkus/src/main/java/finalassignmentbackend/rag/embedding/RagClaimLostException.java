package finalassignmentbackend.rag.embedding;

public class RagClaimLostException extends RuntimeException {
    public RagClaimLostException() { super("RAG processing claim was replaced or expired"); }
}
