package io.orchestrix.api.security;

/** The caller behind an API key. Admin keys are not bound to a tenant. */
public record ApiPrincipal(String tenantId, boolean admin) {
}
