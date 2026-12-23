package io.orchestrix.api.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * @param enabled       whether API keys are required
 * @param adminApiKey   key with access to all tenants, state transitions and metrics
 * @param tenantApiKeys comma-separated {@code tenantId:key} pairs
 */
@ConfigurationProperties(prefix = "orchestrix.security")
public record ApiSecurityProperties(Boolean enabled, String adminApiKey, String tenantApiKeys) {

    public ApiSecurityProperties {
        enabled = enabled == null || enabled;
    }

    /** All configured keys and who they identify. */
    Map<String, ApiPrincipal> principalsByKey() {
        Map<String, ApiPrincipal> principals = new LinkedHashMap<>();
        if (tenantApiKeys != null && !tenantApiKeys.isBlank()) {
            for (String pair : tenantApiKeys.split(",")) {
                String[] parts = pair.trim().split(":", 2);
                if (parts.length != 2 || parts[0].isBlank() || parts[1].isBlank()) {
                    throw new IllegalStateException("orchestrix.security.tenant-api-keys must be tenantId:key pairs");
                }
                principals.put(parts[1], new ApiPrincipal(parts[0], false));
            }
        }
        if (adminApiKey != null && !adminApiKey.isBlank()) {
            principals.put(adminApiKey, new ApiPrincipal(null, true));
        }
        return principals;
    }

    @Override
    public String toString() {
        return "ApiSecurityProperties[enabled=" + enabled + ", keys redacted]";
    }
}
