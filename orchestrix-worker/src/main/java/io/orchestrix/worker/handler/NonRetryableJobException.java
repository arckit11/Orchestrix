package io.orchestrix.worker.handler;

/** A permanent failure, such as an invalid payload: the job goes straight to FAILED. */
public class NonRetryableJobException extends RuntimeException {

    public NonRetryableJobException(String message) {
        super(message);
    }

    public NonRetryableJobException(String message, Throwable cause) {
        super(message, cause);
    }
}
