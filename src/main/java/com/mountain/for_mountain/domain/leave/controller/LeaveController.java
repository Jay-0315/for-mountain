package com.mountain.for_mountain.domain.leave.controller;

import com.mountain.for_mountain.domain.leave.dto.LeaveApproverPreviewResponse;
import com.mountain.for_mountain.domain.leave.dto.LeaveCreateRequest;
import com.mountain.for_mountain.domain.leave.dto.LeaveResponse;
import com.mountain.for_mountain.domain.leave.dto.LeaveStatusUpdateRequest;
import com.mountain.for_mountain.domain.leave.dto.LeaveUpdateRequest;
import com.mountain.for_mountain.domain.leave.service.LeaveService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/leaves")
@Tag(name = "Leave API", description = "Leave management API")
public class LeaveController {

    private final LeaveService leaveService;

    @Operation(summary = "Get leaves")
    @GetMapping
    public ResponseEntity<List<LeaveResponse>> getList(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String department,
            Authentication authentication
    ) {
        return ResponseEntity.ok(leaveService.getList(status, department, authentication));
    }

    @Operation(summary = "Preview approvers for my next leave request", security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping("/approvers/me")
    public ResponseEntity<LeaveApproverPreviewResponse> previewApprovers(Authentication authentication) {
        return ResponseEntity.ok(leaveService.previewApprovers(authentication));
    }

    @Operation(summary = "Create leave", security = @SecurityRequirement(name = "bearerAuth"))
    @PostMapping
    public ResponseEntity<LeaveResponse> create(
            @Valid @RequestBody LeaveCreateRequest request,
            Authentication authentication
    ) {
        return ResponseEntity.status(HttpStatus.CREATED).body(leaveService.create(request, authentication));
    }

    @Operation(summary = "Update own pending leave", security = @SecurityRequirement(name = "bearerAuth"))
    @PutMapping("/{id}")
    public ResponseEntity<LeaveResponse> update(
            @PathVariable Long id,
            @Valid @RequestBody LeaveUpdateRequest request,
            Authentication authentication
    ) {
        return ResponseEntity.ok(leaveService.updateOwnPendingLeave(id, request, authentication.getName()));
    }

    @Operation(summary = "Update leave status", security = @SecurityRequirement(name = "bearerAuth"))
    @PatchMapping("/{id}/status")
    public ResponseEntity<LeaveResponse> updateStatus(
            @PathVariable Long id,
            @Valid @RequestBody LeaveStatusUpdateRequest request,
            Authentication authentication
    ) {
        return ResponseEntity.ok(leaveService.updateStatus(id, request.getStatus(), request.getRejectReason(), authentication));
    }

    @Operation(summary = "Cancel own pending leave", security = @SecurityRequirement(name = "bearerAuth"))
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> cancel(@PathVariable Long id, Authentication authentication) {
        leaveService.cancelOwnPendingLeave(id, authentication.getName());
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Calculate leave days", security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping("/calc-days")
    public ResponseEntity<Map<String, Object>> calcDays(
            @RequestParam String leaveType,
            @RequestParam String startDate,
            @RequestParam String endDate
    ) {
        return ResponseEntity.ok(leaveService.calcDaysPreview(leaveType, startDate, endDate));
    }
}
