package com.pjh.confucius.message;

/**
 * Thrown by TranscriptReader.readHistory() when the local store is still
 * restoring from the Kafka changelog after a restart, instead of blocking
 * or returning partial data (research.md §8; FR-004). Retryable — the
 * caller decides whether/when to retry (contracts/message-store-api.md).
 */
public class StoreRestoringException extends RuntimeException {

    public StoreRestoringException(String message, Throwable cause) {
        super(message, cause);
    }

    public StoreRestoringException(String message) {
        super(message);
    }
}
