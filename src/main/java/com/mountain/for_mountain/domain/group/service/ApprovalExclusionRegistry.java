package com.mountain.for_mountain.domain.group.service;

import com.mountain.for_mountain.domain.group.model.entity.ApprovalExclusion;
import com.mountain.for_mountain.domain.group.model.entity.Group;
import com.mountain.for_mountain.domain.group.repository.ApprovalExclusionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 그룹의 승인 제외 설정(excludeFromApproval)을 그룹 삭제와 무관하게 기억한다.
 * 관리자가 설정을 바꾸면 remember, LINE WORKS 동기화 후에는 restore 로 그룹에 다시 반영한다.
 * 매칭은 LINE WORKS 조직 ID 우선, 그 조직이 더 이상 없으면 정규화된 그룹 이름으로 한다.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class ApprovalExclusionRegistry {

    private final ApprovalExclusionRepository approvalExclusionRepository;

    /** 관리자가 그룹을 생성·수정했을 때 현재 설정을 기억한다. */
    public void remember(Group group) {
        List<ApprovalExclusion> exclusions = approvalExclusionRepository.findAll();
        Set<String> liveOrgUnitIds = group.getLineWorksOrgUnitId() == null
                ? Set.of()
                : Set.of(group.getLineWorksOrgUnitId());
        Optional<ApprovalExclusion> match = findMatch(group, exclusions, liveOrgUnitIds);
        if (Boolean.TRUE.equals(group.getExcludeFromApproval())) {
            if (match.isPresent()) {
                match.get().relink(group.getLineWorksOrgUnitId(), normalize(group.getName()));
            } else {
                approvalExclusionRepository.save(ApprovalExclusion.of(group.getLineWorksOrgUnitId(), normalize(group.getName())));
            }
        } else {
            match.ifPresent(approvalExclusionRepository::delete);
        }
    }

    /**
     * 동기화 후 그룹들에 기억된 제외 설정을 복원한다.
     * 제외로 설정돼 있지만 아직 기억되지 않은 그룹은 새로 기억한다.
     */
    public void restore(List<Group> groups) {
        List<ApprovalExclusion> exclusions = new ArrayList<>(approvalExclusionRepository.findAll());
        Set<String> liveOrgUnitIds = new HashSet<>();
        groups.forEach(group -> {
            if (group.getLineWorksOrgUnitId() != null) liveOrgUnitIds.add(group.getLineWorksOrgUnitId());
        });
        for (Group group : groups) {
            Optional<ApprovalExclusion> match = findMatch(group, exclusions, liveOrgUnitIds);
            if (match.isPresent()) {
                match.get().relink(group.getLineWorksOrgUnitId(), normalize(group.getName()));
                if (!Boolean.TRUE.equals(group.getExcludeFromApproval())) {
                    group.updateApprovalExclusion(true);
                }
            } else if (Boolean.TRUE.equals(group.getExcludeFromApproval())) {
                ApprovalExclusion created = approvalExclusionRepository.save(
                        ApprovalExclusion.of(group.getLineWorksOrgUnitId(), normalize(group.getName())));
                exclusions.add(created);
            }
        }
    }

    private Optional<ApprovalExclusion> findMatch(Group group, List<ApprovalExclusion> exclusions, Set<String> liveOrgUnitIds) {
        String orgUnitId = group.getLineWorksOrgUnitId();
        if (orgUnitId != null) {
            Optional<ApprovalExclusion> byOrgUnit = exclusions.stream()
                    .filter(exclusion -> orgUnitId.equals(exclusion.getLineWorksOrgUnitId()))
                    .findFirst();
            if (byOrgUnit.isPresent()) {
                return byOrgUnit;
            }
        }
        // 기억된 조직 ID 가 지금도 다른 그룹에 살아 있으면 그 그룹의 것이므로 이름으로 가져오지 않는다.
        String name = normalize(group.getName());
        return exclusions.stream()
                .filter(exclusion -> exclusion.getLineWorksOrgUnitId() == null
                        || !liveOrgUnitIds.contains(exclusion.getLineWorksOrgUnitId())
                        || exclusion.getLineWorksOrgUnitId().equals(orgUnitId))
                .filter(exclusion -> name.equals(exclusion.getGroupName()))
                .findFirst();
    }

    static String normalize(String value) {
        if (value == null) return "";
        return Normalizer.normalize(value, Normalizer.Form.NFKC).replaceAll("\\s+", "").trim();
    }
}
