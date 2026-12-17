package com.mountain.for_mountain.domain.leave.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** 승인자가 저장되지 않은 과거 휴가 신청에 기동 시 한 번 승인자를 채운다. */
@Component
@Slf4j
@RequiredArgsConstructor
public class LeaveApproverBackfillRunner {

    private final LeaveService leaveService;

    @EventListener(ApplicationReadyEvent.class)
    public void backfill() {
        try {
            int assigned = leaveService.assignMissingApprovers();
            if (assigned > 0) {
                log.info("Assigned approvers to existing leave requests. count={}", assigned);
            }
        } catch (RuntimeException e) {
            log.warn("Failed to assign approvers to existing leave requests", e);
        }
    }
}
