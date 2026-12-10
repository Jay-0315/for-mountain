package com.mountain.for_mountain.domain.lineworks.model;

public record LineWorksOrgUnit(
        String orgUnitId,
        String externalKey,
        String name,
        String parentOrgUnitId,
        String managerUserId,
        String description,
        int displayOrder
) {
    public LineWorksOrgUnit(String orgUnitId, String externalKey, String name, String parentOrgUnitId, String managerUserId) {
        this(orgUnitId, externalKey, name, parentOrgUnitId, managerUserId, "", 0);
    }
}
