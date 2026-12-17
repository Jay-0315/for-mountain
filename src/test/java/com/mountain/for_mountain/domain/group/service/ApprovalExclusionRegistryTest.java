package com.mountain.for_mountain.domain.group.service;

import com.mountain.for_mountain.domain.group.model.entity.ApprovalExclusion;
import com.mountain.for_mountain.domain.group.model.entity.Group;
import com.mountain.for_mountain.domain.group.repository.ApprovalExclusionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ApprovalExclusionRegistryTest {

    private final List<ApprovalExclusion> stored = new ArrayList<>();
    private ApprovalExclusionRegistry registry;

    @BeforeEach
    void setUp() {
        ApprovalExclusionRepository repository = mock(ApprovalExclusionRepository.class);
        when(repository.findAll()).thenAnswer(invocation -> List.copyOf(stored));
        when(repository.save(any())).thenAnswer(invocation -> {
            ApprovalExclusion exclusion = invocation.getArgument(0);
            stored.add(exclusion);
            return exclusion;
        });
        doAnswer(invocation -> stored.remove(invocation.<ApprovalExclusion>getArgument(0)))
                .when(repository).delete(any());
        registry = new ApprovalExclusionRegistry(repository);
    }

    @Test
    void exclusionSurvivesGroupDeletionAndIsRestoredWhenRecreatedWithSameName() {
        registry.remember(group(1L, "本部", "unit-1", true));

        // 동기화에서 그룹이 삭제됐다가 새 조직 ID 로 다시 생성됨 (제외 설정 없이)
        Group recreated = group(2L, "本部", "unit-2", false);
        registry.restore(List.of(recreated));

        assertThat(recreated.getExcludeFromApproval()).isTrue();
        assertThat(stored).singleElement().satisfies(e -> assertThat(e.getLineWorksOrgUnitId()).isEqualTo("unit-2"));
    }

    @Test
    void exclusionFollowsRenameWhenOrgUnitIdIsKept() {
        registry.remember(group(1L, "本部", "unit-1", true));

        Group renamed = group(1L, "事業本部", "unit-1", false);
        registry.restore(List.of(renamed));

        assertThat(renamed.getExcludeFromApproval()).isTrue();
        assertThat(stored).singleElement().satisfies(e -> assertThat(e.getGroupName()).isEqualTo("事業本部"));
    }

    @Test
    void sameNameDoesNotStealExclusionFromAStillExistingOrgUnit() {
        registry.remember(group(1L, "本部", "unit-1", true));

        Group original = group(1L, "本部", "unit-1", true);
        Group lookalike = group(2L, "本部", "unit-2", false);
        registry.restore(List.of(original, lookalike));

        assertThat(lookalike.getExcludeFromApproval()).isFalse();
    }

    @Test
    void existingExcludedGroupsAreRememberedOnFirstSync() {
        Group excluded = group(1L, "本部", "unit-1", true);
        registry.restore(List.of(excluded));

        assertThat(stored).hasSize(1);
    }

    @Test
    void adminUnsettingExclusionForgetsIt() {
        registry.remember(group(1L, "本部", "unit-1", true));
        registry.remember(group(1L, "本部", "unit-1", false));

        Group recreated = group(2L, "本部", "unit-2", false);
        registry.restore(List.of(recreated));

        assertThat(stored).isEmpty();
        assertThat(recreated.getExcludeFromApproval()).isFalse();
    }

    private Group group(Long id, String name, String orgUnitId, boolean excluded) {
        Group group = Group.create(name, "", null, null, null, excluded);
        ReflectionTestUtils.setField(group, "id", id);
        group.syncLineWorksIdentity(orgUnitId, null);
        return group;
    }
}
