package com.mountain.for_mountain.domain.group.service;

import com.mountain.for_mountain.domain.employee.model.entity.Employee;
import com.mountain.for_mountain.domain.employee.repository.EmployeeRepository;
import com.mountain.for_mountain.domain.group.dto.GroupRequest;
import com.mountain.for_mountain.domain.group.model.entity.Group;
import com.mountain.for_mountain.domain.group.model.entity.GroupMember;
import com.mountain.for_mountain.domain.group.repository.GroupMemberRepository;
import com.mountain.for_mountain.domain.group.repository.GroupRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class GroupServiceTest {

    private final List<Group> groups = new ArrayList<>();
    private final List<GroupMember> members = new ArrayList<>();
    private final List<Employee> employees = new ArrayList<>();
    private GroupService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        GroupRepository groupRepository = mock(GroupRepository.class);
        GroupMemberRepository memberRepository = mock(GroupMemberRepository.class);
        EmployeeRepository employeeRepository = mock(EmployeeRepository.class);

        when(groupRepository.findById(anyLong())).thenAnswer(i -> groups.stream().filter(g -> g.getId().equals(i.getArgument(0))).findFirst());
        when(groupRepository.findAllById(any())).thenAnswer(i -> {
            Collection<Long> ids = i.getArgument(0);
            return groups.stream().filter(g -> ids.contains(g.getId())).toList();
        });
        when(groupRepository.findAllByOrderByCreatedAtAsc()).thenAnswer(i -> List.copyOf(groups));
        when(groupRepository.existsById(anyLong())).thenAnswer(i -> groups.stream().anyMatch(g -> g.getId().equals(i.getArgument(0))));
        when(memberRepository.findByGroupId(anyLong())).thenAnswer(i -> members.stream().filter(m -> m.getGroupId().equals(i.getArgument(0))).toList());
        when(memberRepository.findByEmployeeId(anyLong())).thenAnswer(i -> members.stream().filter(m -> m.getEmployeeId().equals(i.getArgument(0))).toList());
        doAnswer(i -> members.removeIf(m -> m.getGroupId().equals(i.getArgument(0)))).when(memberRepository).deleteByGroupId(anyLong());
        when(memberRepository.saveAll(any())).thenAnswer(i -> {
            ((Iterable<GroupMember>) i.getArgument(0)).forEach(members::add);
            return List.of();
        });
        when(employeeRepository.existsById(anyLong())).thenReturn(true);
        when(employeeRepository.findById(anyLong())).thenAnswer(i -> employees.stream().filter(e -> e.getId().equals(i.getArgument(0))).findFirst());
        when(employeeRepository.findAllById(any())).thenAnswer(i -> {
            Collection<Long> ids = i.getArgument(0);
            return employees.stream().filter(e -> ids.contains(e.getId())).toList();
        });

        service = new GroupService(groupRepository, memberRepository, employeeRepository, mock(ApprovalExclusionRegistry.class));
    }

    @Test
    void partLeaderCanAlsoLeadParentGroupWithoutLosingPartRoleOrDepartment() {
        Employee shin = employee(5L, "開発Part1");
        Employee member = employee(13L, "開発Part1");
        Group technical = group(3L, "技術グループ", null);
        Group part1 = group(25L, "開発Part1", 5L);
        members.add(GroupMember.of(25L, 5L));
        members.add(GroupMember.of(25L, 13L));
        members.add(GroupMember.of(3L, 5L));

        service.update(3L, request("技術グループ", 5L, List.of(5L)));

        assertThat(technical.getLeaderId()).isEqualTo(5L);
        assertThat(part1.getLeaderId()).isEqualTo(5L);
        assertThat(members).extracting(GroupMember::getGroupId, GroupMember::getEmployeeId)
                .contains(org.assertj.core.groups.Tuple.tuple(25L, 5L), org.assertj.core.groups.Tuple.tuple(3L, 5L));
        assertThat(shin.getDepartment()).isEqualTo("開発Part1");
        assertThat(member.getDepartment()).isEqualTo("開発Part1");
    }

    @Test
    void removingConcurrentMembershipKeepsPrimaryDepartment() {
        Employee shin = employee(5L, "開発Part1");
        employee(2L, "SI事業部");
        group(3L, "技術グループ", 5L);
        group(25L, "開発Part1", 5L);
        members.add(GroupMember.of(25L, 5L));
        members.add(GroupMember.of(3L, 5L));

        service.update(3L, request("技術グループ", 2L, List.of(2L)));

        assertThat(shin.getDepartment()).isEqualTo("開発Part1");
    }

    @Test
    void newMemberWithoutOtherGroupTakesGroupNameAsDepartment() {
        Employee newcomer = employee(30L, "");
        group(25L, "開発Part1", 5L);
        employee(5L, "開発Part1");

        service.update(25L, request("開発Part1", 5L, List.of(30L)));

        assertThat(newcomer.getDepartment()).isEqualTo("開発Part1");
    }

    private GroupRequest request(String name, Long leaderId, List<Long> memberIds) {
        GroupRequest request = new GroupRequest();
        ReflectionTestUtils.setField(request, "name", name);
        ReflectionTestUtils.setField(request, "description", "");
        ReflectionTestUtils.setField(request, "leaderId", leaderId);
        ReflectionTestUtils.setField(request, "memberIds", memberIds);
        return request;
    }

    private Group group(Long id, String name, Long leaderId) {
        Group group = Group.create(name, "", leaderId, null, null, false);
        ReflectionTestUtils.setField(group, "id", id);
        groups.add(group);
        return group;
    }

    private Employee employee(Long id, String department) {
        Employee employee = Employee.create("E" + id, "n" + id, "n" + id, "日本", LocalDate.of(1990, 1, 1),
                department, "", "", LocalDate.of(2020, 1, 1), id + "@example.com", "在籍", 0);
        ReflectionTestUtils.setField(employee, "id", id);
        employees.add(employee);
        return employee;
    }
}
