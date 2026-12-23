package io.orchestrix.api.config;

import io.orchestrix.common.util.CorrelationIdContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * HTTP filter extracting or assigning a correlation ID to every incoming request.
 * Propagates the correlation ID to the response header and MDC for distributed observability.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdFilter extends OncePerRequestFilter {

    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9._:-]{1,128}");

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        try {
            String correlationId = request.getHeader(CorrelationIdContext.HEADER_NAME);
            if (correlationId == null || correlationId.isBlank()) {
                correlationId = request.getHeader(CorrelationIdContext.ALT_HEADER_NAME);
            }
            // The value is logged and stored, so anything long or unusual is replaced
            if (correlationId == null || !SAFE_ID.matcher(correlationId).matches()) {
                correlationId = UUID.randomUUID().toString();
            }

            CorrelationIdContext.set(correlationId);
            response.setHeader(CorrelationIdContext.HEADER_NAME, correlationId);

            filterChain.doFilter(request, response);
        } finally {
            CorrelationIdContext.clear();
        }
    }
}
