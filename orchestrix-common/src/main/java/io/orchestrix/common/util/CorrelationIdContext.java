package io.orchestrix.common.util;

import org.slf4j.MDC;

import java.util.UUID;

/**
 * Utility context holding the active distributed correlation ID across execution threads and logging MDC.
 */
public final class CorrelationIdContext {

    public static final String HEADER_NAME = "X-Correlation-Id";
    public static final String ALT_HEADER_NAME = "X-Request-Id";
    public static final String MDC_KEY = "correlationId";

    private static final ThreadLocal<String> CONTEXT = new ThreadLocal<>();

    private CorrelationIdContext() {
    }

    /**
     * Sets the correlation ID in both ThreadLocal context and SLF4J MDC.
     *
     * @param correlationId the correlation identifier
     */
    public static void set(String correlationId) {
        if (correlationId != null && !correlationId.isBlank()) {
            CONTEXT.set(correlationId);
            MDC.put(MDC_KEY, correlationId);
        } else {
            clear();
        }
    }

    /**
     * Retrieves the active correlation ID, or null if not set.
     *
     * @return active correlation ID
     */
    public static String get() {
        return CONTEXT.get();
    }

    /**
     * Retrieves the active correlation ID or generates a new one if absent.
     *
     * @return non-null correlation ID
     */
    public static String getOrGenerate() {
        String current = CONTEXT.get();
        if (current == null || current.isBlank()) {
            String generated = UUID.randomUUID().toString();
            set(generated);
            return generated;
        }
        return current;
    }

    /**
     * Clears the correlation ID from ThreadLocal and MDC to prevent thread pollution.
     */
    public static void clear() {
        CONTEXT.remove();
        MDC.remove(MDC_KEY);
    }
}
