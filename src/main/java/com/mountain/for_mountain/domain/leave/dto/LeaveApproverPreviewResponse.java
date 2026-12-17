package com.mountain.for_mountain.domain.leave.dto;

/** 지금 신청하면 배정될 승인자. autoApproved 이면 승인자가 필요 없다. */
public record LeaveApproverPreviewResponse(boolean autoApproved, Approver firstApprover, Approver upperApprover) {
    public record Approver(Long id, String name, String department, String position) {
    }
}
