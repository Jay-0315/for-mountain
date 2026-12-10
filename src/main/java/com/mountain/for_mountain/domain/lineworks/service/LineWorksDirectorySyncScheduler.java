package com.mountain.for_mountain.domain.lineworks.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Slf4j
@RequiredArgsConstructor
public class LineWorksDirectorySyncScheduler {
    private final LineWorksDirectorySyncService syncService;

    @Scheduled(cron = "${line-works.sync-cron:0 15 2 * * *}")
    public void syncScheduled() {
        try {
            var result = syncService.syncDirectory();
            if (result.isEnabled()) {
                log.info("LINE WORKS directory sync completed. users={}, orgUnits={}, skipped={}",
                        result.getUsersFetched(), result.getOrgUnitsFetched(), result.getGroupMembersSkipped());
            }
        } catch (Exception e) {
            log.error("LINE WORKS directory sync failed.", e);
        }
    }
}
