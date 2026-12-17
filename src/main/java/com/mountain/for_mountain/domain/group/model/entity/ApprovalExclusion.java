package com.mountain.for_mountain.domain.group.model.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 휴가 승인 라인에서 제외할 조직(예: 本部)의 기억.
 * LINE WORKS 동기화로 그룹이 삭제·재생성되어도 제외 설정을 복원하기 위해 그룹과 별도로 보관한다.
 */
@Entity
@Table(name = "approval_exclusions")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ApprovalExclusion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "line_works_org_unit_id", length = 100)
    private String lineWorksOrgUnitId;

    /** 정규화된 그룹 이름. */
    @Column(name = "group_name", nullable = false, length = 50)
    private String groupName;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    public static ApprovalExclusion of(String lineWorksOrgUnitId, String groupName) {
        ApprovalExclusion exclusion = new ApprovalExclusion();
        exclusion.lineWorksOrgUnitId = lineWorksOrgUnitId;
        exclusion.groupName = groupName;
        exclusion.createdAt = LocalDateTime.now();
        exclusion.updatedAt = LocalDateTime.now();
        return exclusion;
    }

    public void relink(String lineWorksOrgUnitId, String groupName) {
        if (lineWorksOrgUnitId != null) {
            this.lineWorksOrgUnitId = lineWorksOrgUnitId;
        }
        this.groupName = groupName;
        this.updatedAt = LocalDateTime.now();
    }
}
