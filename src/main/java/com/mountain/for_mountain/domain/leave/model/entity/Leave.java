package com.mountain.for_mountain.domain.leave.model.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "leaves")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Leave {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "employee_id", nullable = false)
    private Long employeeId;

    // 有給 / 午前給(有給) / 午後給(有給) / 代休 / 慶弔休暇 / 病気休暇 / 特別休暇 / 福利厚生休暇 / 法定休暇(有給外) / その他
    @Column(nullable = false, length = 20)
    private String leaveType;

    @Column(nullable = false)
    private LocalDate startDate;

    @Column(nullable = false)
    private LocalDate endDate;

    @Column(nullable = false)
    private Double days;

    @Column(length = 500)
    private String reason;

    @Column(name = "reject_reason", length = 500)
    private String rejectReason;

    // 待機中 / 上位承認待ち / 承認 / 拒否
    @Column(nullable = false, length = 10)
    private String status;

    @Column(nullable = false)
    private LocalDate appliedAt;

    /** 신청 시점에 확정된 1차 승인자. 이후 조직도가 바뀌어도 유지된다. */
    @Column(name = "first_approver_id")
    private Long firstApproverId;

    /** 신청 시점에 확정된 상위 승인자. 1단계 승인이면 null. */
    @Column(name = "upper_approver_id")
    private Long upperApproverId;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    public static Leave create(Long employeeId, String leaveType, LocalDate startDate,
                               LocalDate endDate, Double days, String reason) {
        Leave l = new Leave();
        l.employeeId = employeeId;
        l.leaveType = leaveType;
        l.startDate = startDate;
        l.endDate = endDate;
        l.days = days;
        l.reason = reason;
        l.status = "待機中";
        l.appliedAt = LocalDate.now();
        l.createdAt = LocalDateTime.now();
        l.updatedAt = LocalDateTime.now();
        return l;
    }

    public void assignApprovers(Long firstApproverId, Long upperApproverId) {
        this.firstApproverId = firstApproverId;
        this.upperApproverId = upperApproverId;
        this.updatedAt = LocalDateTime.now();
    }

    public boolean hasAssignedApprovers() {
        return firstApproverId != null;
    }

    public void updateStatus(String status) {
        this.status = status;
        this.rejectReason = null;
        this.updatedAt = LocalDateTime.now();
    }

    public void updateStatus(String status, String rejectReason) {
        this.status = status;
        this.rejectReason = rejectReason;
        this.updatedAt = LocalDateTime.now();
    }

    public void updateDetails(String leaveType, LocalDate startDate, LocalDate endDate, Double days, String reason) {
        this.leaveType = leaveType;
        this.startDate = startDate;
        this.endDate = endDate;
        this.days = days;
        this.reason = reason;
        this.updatedAt = LocalDateTime.now();
    }
}
