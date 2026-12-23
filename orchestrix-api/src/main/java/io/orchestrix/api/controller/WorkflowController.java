package io.orchestrix.api.controller;

import io.orchestrix.api.dto.CreateWorkflowRequest;
import io.orchestrix.api.dto.WorkflowResponse;
import io.orchestrix.api.dto.WorkflowSummaryResponse;
import io.orchestrix.api.security.ApiPrincipal;
import io.orchestrix.api.security.TenantAccess;
import io.orchestrix.api.service.WorkflowService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/workflows")
@Tag(name = "Workflows", description = "Jobs connected by dependencies")
public class WorkflowController {

    private final WorkflowService workflowService;

    public WorkflowController(WorkflowService workflowService) {
        this.workflowService = workflowService;
    }

    @PostMapping
    public ResponseEntity<WorkflowResponse> create(@Valid @RequestBody CreateWorkflowRequest request,
                                                   @AuthenticationPrincipal ApiPrincipal principal) {
        TenantAccess.requireOwnTenant(principal, request.tenantId());
        return ResponseEntity.status(HttpStatus.CREATED).body(workflowService.create(request));
    }

    @GetMapping
    public Page<WorkflowSummaryResponse> list(
            @RequestParam(required = false) String tenantId,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable,
            @AuthenticationPrincipal ApiPrincipal principal) {
        return workflowService.list(TenantAccess.scope(principal, tenantId), pageable);
    }

    @GetMapping("/{id}")
    public WorkflowResponse get(@PathVariable UUID id, @AuthenticationPrincipal ApiPrincipal principal) {
        WorkflowResponse response = workflowService.get(id);
        TenantAccess.requireVisible(principal, response.tenantId(), "Workflow not found: " + id);
        return response;
    }

    @PostMapping("/{id}/cancel")
    public WorkflowResponse cancel(@PathVariable UUID id, @AuthenticationPrincipal ApiPrincipal principal) {
        get(id, principal);
        return workflowService.cancel(id);
    }
}
