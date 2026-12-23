package io.orchestrix.api.controller;

import io.orchestrix.api.dto.CreateScheduleRequest;
import io.orchestrix.api.dto.ScheduleResponse;
import io.orchestrix.api.security.ApiPrincipal;
import io.orchestrix.api.security.TenantAccess;
import io.orchestrix.api.service.ScheduleService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/schedules")
@Tag(name = "Schedules", description = "Recurring jobs")
public class ScheduleController {

    private final ScheduleService scheduleService;

    public ScheduleController(ScheduleService scheduleService) {
        this.scheduleService = scheduleService;
    }

    @PostMapping
    public ResponseEntity<ScheduleResponse> create(@Valid @RequestBody CreateScheduleRequest request,
                                                   @AuthenticationPrincipal ApiPrincipal principal) {
        TenantAccess.requireOwnTenant(principal, request.tenantId());
        return ResponseEntity.status(HttpStatus.CREATED).body(scheduleService.create(request));
    }

    @GetMapping
    public List<ScheduleResponse> list(@RequestParam(required = false) String tenantId,
                                       @AuthenticationPrincipal ApiPrincipal principal) {
        return scheduleService.list(TenantAccess.scope(principal, tenantId));
    }

    @GetMapping("/{id}")
    public ScheduleResponse get(@PathVariable UUID id, @AuthenticationPrincipal ApiPrincipal principal) {
        ScheduleResponse response = scheduleService.get(id);
        TenantAccess.requireVisible(principal, response.tenantId(), "Schedule not found: " + id);
        return response;
    }

    @PostMapping("/{id}/pause")
    public ScheduleResponse pause(@PathVariable UUID id, @AuthenticationPrincipal ApiPrincipal principal) {
        get(id, principal);
        return scheduleService.setEnabled(id, false);
    }

    @PostMapping("/{id}/resume")
    public ScheduleResponse resume(@PathVariable UUID id, @AuthenticationPrincipal ApiPrincipal principal) {
        get(id, principal);
        return scheduleService.setEnabled(id, true);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id, @AuthenticationPrincipal ApiPrincipal principal) {
        get(id, principal);
        scheduleService.delete(id);
        return ResponseEntity.noContent().build();
    }
}
