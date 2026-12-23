package io.orchestrix.api.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;

/** Authenticates {@code X-API-Key} or {@code Authorization: Bearer} against the configured keys. */
class ApiKeyAuthFilter extends OncePerRequestFilter {

    private final Map<String, ApiPrincipal> principals;

    ApiKeyAuthFilter(Map<String, ApiPrincipal> principals) {
        this.principals = principals;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        ApiPrincipal principal = find(presentedKey(request));
        if (principal != null) {
            var authority = new SimpleGrantedAuthority(principal.admin() ? "ROLE_ADMIN" : "ROLE_TENANT");
            var context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of(authority)));
            SecurityContextHolder.setContext(context);
        }
        chain.doFilter(request, response);
    }

    private static String presentedKey(HttpServletRequest request) {
        String key = request.getHeader("X-API-Key");
        if (key != null) {
            return key;
        }
        String authorization = request.getHeader("Authorization");
        return authorization != null && authorization.startsWith("Bearer ") ? authorization.substring(7).trim() : null;
    }

    /** Compares against every key in constant time. */
    private ApiPrincipal find(String presented) {
        if (presented == null) {
            return null;
        }
        byte[] candidate = presented.getBytes(StandardCharsets.UTF_8);
        ApiPrincipal match = null;
        for (var entry : principals.entrySet()) {
            if (MessageDigest.isEqual(entry.getKey().getBytes(StandardCharsets.UTF_8), candidate)) {
                match = entry.getValue();
            }
        }
        return match;
    }
}
