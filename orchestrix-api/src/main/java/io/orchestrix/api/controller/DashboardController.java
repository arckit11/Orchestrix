package io.orchestrix.api.controller;

import io.orchestrix.api.security.ApiPrincipal;
import io.orchestrix.api.security.TenantAccess;
import io.orchestrix.api.service.StatsService;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Dashboard", description = "Caller identity and summary figures")
public class DashboardController {

    /**
     * @param tenantId null for the admin key
     * @param demo     whether workers may be crashed for demonstration
     */
    public record Me(String tenantId, boolean admin, boolean authEnabled, boolean demo) {
    }

    private final StatsService statsService;

    private final boolean demo;

    public DashboardController(StatsService statsService,
                               @Value("${orchestrix.demo.enabled:false}") boolean demo) {
        this.statsService = statsService;
        this.demo = demo;
    }

    @GetMapping("/me")
    public Me me(@AuthenticationPrincipal ApiPrincipal principal) {
        // No principal means security is switched off, so the caller may do everything
        return principal == null
                ? new Me(null, true, false, demo)
                : new Me(principal.tenantId(), principal.admin(), true, demo);
    }

    @GetMapping("/stats")
    public StatsService.Stats stats(@RequestParam(required = false) String tenantId,
                                    @AuthenticationPrincipal ApiPrincipal principal) {
        return statsService.stats(TenantAccess.scope(principal, tenantId));
    }
}
