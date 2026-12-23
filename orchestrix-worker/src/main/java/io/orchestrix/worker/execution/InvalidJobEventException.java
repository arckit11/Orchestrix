package io.orchestrix.worker.execution;

/** A Kafka message that is not a readable job event and never will be. */
public class InvalidJobEventException extends RuntimeException {

    public InvalidJobEventException(String message, Throwable cause) {
        super(message, cause);
    }
}
