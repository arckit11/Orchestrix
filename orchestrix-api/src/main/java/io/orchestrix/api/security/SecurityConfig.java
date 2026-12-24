package io.orchestrix.api.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.orchestrix.common.error.ErrorCode;
import io.orchestrix.common.error.ErrorResponse;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.header.writers.DelegatingRequestMatcherHeaderWriter;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;

import java.io.IOException;
import java.util.List;
import java.util.stream.Collectors;

/**
 * API key security.
 *
 * <ul>
 *   <li>Health, info, API documentation and the dashboard's static files are public; the dashboard
 *       holds no data of its own and calls the API with the user's key.</li>
 *   <li>Other actuator endpoints and manual state transitions need the admin key.</li>
 *   <li>Everything else needs any valid key; controllers enforce tenant isolation.</li>
 * </ul>
 */
@Configuration
@EnableWebSecurity
@EnableConfigurationProperties(ApiSecurityProperties.class)
public class SecurityConfig {

    private static final List<String> DASHBOARD_PATHS = List.of("/", "/index.html", "/favicon.svg", "/assets/**");

    private static final String CONTENT_SECURITY_POLICY =
            "default-src 'self'; img-src 'self' blob:; frame-ancestors 'none'; base-uri 'none'; form-action 'self'";

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, ApiSecurityProperties properties,
                                                   ObjectMapper objectMapper) throws Exception {
        http.csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                // Not applied to Swagger UI, which needs inline styles
                .headers(headers -> headers.addHeaderWriter(new DelegatingRequestMatcherHeaderWriter(
                        new OrRequestMatcher(DASHBOARD_PATHS.stream().map(AntPathRequestMatcher::new)
                                .collect(Collectors.toList())),
                        new StaticHeadersWriter("Content-Security-Policy", CONTENT_SECURITY_POLICY))));

        if (!properties.enabled()) {
            return http.authorizeHttpRequests(auth -> auth.anyRequest().permitAll()).build();
        }

        var principals = properties.principalsByKey();
        if (principals.isEmpty()) {
            throw new IllegalStateException("No API keys configured. Set ORCHESTRIX_ADMIN_API_KEY and/or "
                    + "ORCHESTRIX_API_KEYS, or set ORCHESTRIX_SECURITY_ENABLED=false for local development.");
        }

        return http
                .addFilterBefore(new ApiKeyAuthFilter(principals), UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, DASHBOARD_PATHS.toArray(String[]::new)).permitAll()
                        .requestMatchers("/actuator/health/**", "/actuator/info",
                                "/swagger-ui.html", "/swagger-ui/**", "/api-docs/**").permitAll()
                        .requestMatchers("/actuator/**").hasRole("ADMIN")
                        .requestMatchers("/api/v1/jobs/*/transition", "/api/v1/workers/*/crash").hasRole("ADMIN")
                        .anyRequest().authenticated())
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint((request, response, e) -> write(objectMapper, request, response,
                                HttpStatus.UNAUTHORIZED, ErrorCode.UNAUTHORIZED))
                        .accessDeniedHandler((request, response, e) -> write(objectMapper, request, response,
                                HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN)))
                .build();
    }

    private static void write(ObjectMapper objectMapper, HttpServletRequest request, HttpServletResponse response,
                              HttpStatus status, ErrorCode code) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(),
                ErrorResponse.of(code, status.value(), code.getDefaultDescription(), request.getRequestURI()));
    }
}
