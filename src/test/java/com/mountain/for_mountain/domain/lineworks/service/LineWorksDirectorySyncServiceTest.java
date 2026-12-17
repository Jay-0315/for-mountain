package com.mountain.for_mountain.domain.lineworks.service;

import com.mountain.for_mountain.domain.employee.model.entity.Employee;
import com.mountain.for_mountain.domain.employee.repository.EmployeeRepository;
import com.mountain.for_mountain.domain.group.model.entity.Group;
import com.mountain.for_mountain.domain.group.repository.GroupMemberRepository;
import com.mountain.for_mountain.domain.group.repository.GroupRepository;
import com.mountain.for_mountain.domain.group.service.ApprovalExclusionRegistry;
import com.mountain.for_mountain.domain.lineworks.client.LineWorksDirectoryClient;
import com.mountain.for_mountain.domain.lineworks.model.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LineWorksDirectorySyncServiceTest {
    @Mock LineWorksDirectoryClient client;
    @Mock EmployeeRepository employees;
    @Mock GroupRepository groups;
    @Mock GroupMemberRepository members;
    @Mock ApprovalExclusionRegistry approvalExclusions;

    @Test
    void syncClearsRemovedAssignmentsRefreshesKeysAndConvergesWithComparison() {
        Employee employee = Employee.create("001", "Old", "Old", "日本", LocalDate.of(1990, 1, 1),
                "Old department", "部長", "管理職", LocalDate.of(2020, 1, 1), "old@example.com", "在籍", 20);
        ReflectionTestUtils.setField(employee, "id", 1L);
        employee.syncLineWorksIdentity("u1", "old-key");
        Group group = Group.create("Old team", "Old description", 1L, 99L, "blue", true);
        ReflectionTestUtils.setField(group, "id", 10L);
        group.syncLineWorksIdentity("team", "old-group-key");
        Group removed = Group.create("Deleted remote team", "", null, null, null, false);
        ReflectionTestUtils.setField(removed, "id", 99L);
        removed.syncLineWorksIdentity("removed", null);
        var user = new LineWorksUser("u1", "new-key", "", "new@example.com", "New", "", "", "", "在籍");
        var orgUnit = new LineWorksOrgUnit("team", "new-group-key", "New team", "", "", "New description", 3);
        when(client.isConfigured()).thenReturn(true);
        when(client.getUsers()).thenReturn(List.of(user));
        when(client.getOrgUnits()).thenReturn(List.of(orgUnit));
        when(client.getOrgUnitMembers("team")).thenReturn(List.of());
        when(employees.findByLineWorksUserId("u1")).thenReturn(Optional.of(employee));
        when(groups.findByLineWorksOrgUnitId("team")).thenReturn(Optional.of(group));
        when(groups.findAllByOrderByCreatedAtAsc()).thenReturn(List.of(group, removed));
        var service = new LineWorksDirectorySyncService(client, employees, groups, members, approvalExclusions);

        service.syncDirectory();

        assertThat(employee.getDepartment()).isEmpty();
        assertThat(employee.getPosition()).isEmpty();
        assertThat(employee.getLineWorksExternalKey()).isEqualTo("new-key");
        assertThat(employee.getJoinDate()).isEqualTo(LocalDate.of(2020, 1, 1));
        assertThat(employee.getAnnualLeaveDays()).isEqualTo(20);
        assertThat(group.getLineWorksExternalKey()).isEqualTo("new-group-key");
        assertThat(group.getLeaderId()).isNull();
        assertThat(group.getParentGroupId()).isNull();
        assertThat(group.getDisplayOrder()).isEqualTo(3);
        assertThat(group.getColor()).isEqualTo("blue");
        assertThat(group.getExcludeFromApproval()).isTrue();
        verify(groups).deleteAll(List.of(removed));
        verify(members).deleteByGroupId(10L);
        verify(approvalExclusions).restore(anyList());

        when(groups.findAllByOrderByCreatedAtAsc()).thenReturn(List.of(group));
        when(employees.findAllByOrderByJoinDateDesc()).thenReturn(List.of(employee));
        var comparison = service.compareDirectory();
        assertThat(comparison.getEmployeeDiffs()).isEmpty();
        assertThat(comparison.getGroupDiffs()).isEmpty();
        assertThat(comparison.getGroupMembershipDiffs()).isEmpty();
        assertThat(comparison.getUnmatchedGroups()).isEmpty();
    }
}
