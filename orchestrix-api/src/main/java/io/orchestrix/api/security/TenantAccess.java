package io.orchestrix.api.security;

import io.orchestrix.common.error.ErrorCode;
import io.orchestrix.common.error.OrchestrixException;
import io.orchestrix.common.error.ResourceNotFoundException;

/**
 * Tenant isolation checks. A null principal occurs only when security is disabled, since every
 * API path otherwise requires authentication.
 */
public final class TenantAccess {

    private TenantAccess() {
    }

    private static boolean unrestricted(ApiPrincipal principal) {
        return principal == null || principal.admin();
    }

    /** For writes that name a tenant. */
    public static void requireOwnTenant(ApiPrincipal principal, String tenantId) {
        if (!unrestricted(principal) && !principal.tenantId().equals(tenantId)) {
            throw new OrchestrixException(ErrorCode.FORBIDDEN, "API key does not belong to tenant " + tenantId);
        }
    }

    /** For reads of an existing resource: another tenant's resource looks like it does not exist. */
    public static void requireVisible(ApiPrincipal principal, String tenantId, String notFoundMessage) {
        if (!unrestricted(principal) && !principal.tenantId().equals(tenantId)) {
            throw new ResourceNotFoundException(notFoundMessage);
        }
    }

    /** The tenant filter to apply to a listing; null means all tenants. */
    public static String scope(ApiPrincipal principal, String requestedTenantId) {
        if (unrestricted(principal)) {
            return requestedTenantId;
        }
        if (requestedTenantId != null) {
            requireOwnTenant(principal, requestedTenantId);
        }
        return principal.tenantId();
    }
}
