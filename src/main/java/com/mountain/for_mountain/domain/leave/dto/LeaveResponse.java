package com.mountain.for_mountain.domain.leave.dto;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class LeaveResponse {
    private Long id;
    private Long employeeId;
    private String employeeName;
    private String department;
    private String leaveType;
    private String startDate;
    private String endDate;
    private Double days;
    private String reason;
    private String rejectReason;
    private String status;
    private String appliedAt;
    /** 신청 시점에 확정된 1차 승인자. */
    private Long firstApproverId;
    private String firstApproverName;
    /** 신청 시점에 확정된 상위 승인자. 1단계 승인이면 null. */
    private Long upperApproverId;
    private String upperApproverName;
    /** 로그인 사원이 이 신청의 승인자(1차 또는 상위)인지. */
    private Boolean assignedToMe;
    /** 로그인 사원이 현재 단계에서 승인/거부/되돌리기를 할 수 있는지. */
    private Boolean canAct;
}
