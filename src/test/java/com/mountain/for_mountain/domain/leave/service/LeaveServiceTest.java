package com.mountain.for_mountain.domain.leave.service;

import com.mountain.for_mountain.common.CustomException;
import com.mountain.for_mountain.domain.employee.model.entity.Employee;
import com.mountain.for_mountain.domain.employee.repository.EmployeeRepository;
import com.mountain.for_mountain.domain.group.model.entity.Group;
import com.mountain.for_mountain.domain.group.model.entity.GroupMember;
import com.mountain.for_mountain.domain.group.repository.GroupMemberRepository;
import com.mountain.for_mountain.domain.group.repository.GroupRepository;
import com.mountain.for_mountain.domain.leave.dto.LeaveCreateRequest;
import com.mountain.for_mountain.domain.leave.dto.LeaveResponse;
import com.mountain.for_mountain.domain.leave.model.entity.Leave;
import com.mountain.for_mountain.domain.leave.repository.LeaveRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class LeaveServiceTest {

    @Mock LeaveRepository leaveRepository;
    @Mock EmployeeRepository employeeRepository;
    @Mock GroupRepository groupRepository;
    @Mock GroupMemberRepository groupMemberRepository;
    @Mock LeaveMailSender leaveMailSender;
    @Mock LeaveHoliday leaveHoliday;

    private LeaveService leaveService;
    private final List<Employee> employees = new ArrayList<>();
    private final List<Group> groups = new ArrayList<>();

    @BeforeEach
    void setUp() {
        leaveService = new LeaveService(
                leaveRepository,
                employeeRepository,
                groupRepository,
                groupMemberRepository,
                leaveMailSender,
                leaveHoliday
        );
        when(employeeRepository.findAll()).thenAnswer(invocation -> List.copyOf(employees));
        when(groupRepository.findAllByOrderByCreatedAtAsc()).thenAnswer(invocation -> List.copyOf(groups));
        when(employeeRepository.findByEmployeeNumber(anyString())).thenAnswer(invocation -> employees.stream()
                .filter(e -> e.getEmployeeNumber().equals(invocation.getArgument(0)))
                .findFirst());
        when(leaveRepository.save(any())).thenAnswer(invocation -> {
            Leave leave = invocation.getArgument(0);
            if (leave.getId() == null) ReflectionTestUtils.setField(leave, "id", 100L);
            return leave;
        });
    }

    // ───── 승인 라인 계산 ─────

    @Test
    void compensatoryLeaveDoesNotRequireAnnualLeaveBalance() {
        boolean requiresBalance = ReflectionTestUtils.invokeMethod(leaveService, "requiresLeaveBalance", "代休");
        assertThat(requiresBalance).isFalse();
    }

    @Test
    void upperApproverIsNextLevelLeaderNotTopOfOrganization() {
        // 開発Part2(丁) → 技術グループ(申) → SI事業部(洪): 상위 승인자는 그룹장(申)
        employee(1L, "applicant");
        employee(2L, "part-leader");
        employee(3L, "group-leader");
        employee(4L, "division-head");
        group(10L, "department", 2L, 20L, false);
        group(20L, "group", 3L, 30L, false);
        group(30L, "division", 4L, null, false);

        assertThat(approversOf(1L)).containsExactly(2L, 3L);
        LeaveResponse response = leaveService.create(request(), auth("applicant"));
        assertThat(response.getFirstApproverId()).isEqualTo(2L);
        assertThat(response.getUpperApproverId()).isEqualTo(3L);
    }

    @Test
    void sameLeaderForPartAndGroupNeedsOnlyOneApproval() {
        // 開発Part1 파트장 = 技術グループ 그룹장(申) → 한 번 승인으로 끝
        employee(1L, "applicant");
        employee(3L, "part-and-group-leader");
        employee(4L, "division-head");
        group(10L, "department", 3L, 20L, false);
        group(20L, "group", 3L, 30L, false);
        group(30L, "division", 4L, null, false);

        assertThat(approversOf(1L)).containsExactly(3L, null);
        LeaveResponse created = leaveService.create(request(), auth("applicant"));
        assertThat(created.getUpperApproverId()).isNull();
        Leave saved = leaveRepositorySaved();
        when(leaveRepository.findById(100L)).thenReturn(Optional.of(saved));
        leaveService.updateStatus(created.getId(), "承認", null, auth("part-and-group-leader"));
        assertThat(saved.getStatus()).isEqualTo("承認");
    }

    @Test
    void presidentIsNotAppendedWhenGroupHasAnApprover() {
        Employee applicant = employee(1L, "applicant");
        Employee manager = employee(2L, "manager", "課長");
        employee(3L, "president", "代表取締役");
        group(10L, "department", manager.getId(), null, false);

        assertThat(approversOf(1L)).containsExactly(manager.getId(), null);
    }

    @Test
    void approvalChainMatchesNormalizedDepartment() {
        Employee applicant = employee(1L, "applicant", "主任");
        ReflectionTestUtils.setField(applicant, "department", "開発パート２");
        Employee manager = employee(2L, "manager", "課長");
        group(10L, "開発Part2", manager.getId(), null, false);

        assertThat(approversOf(applicant.getId())).containsExactly(manager.getId(), null);
    }

    @Test
    void approvalChainFallsBackToGroupMembershipWhenDepartmentNameDoesNotMatch() {
        Employee applicant = employee(1L, "applicant");
        ReflectionTestUtils.setField(applicant, "department", "改名された部署");
        Employee divisionHead = employee(2L, "division-head");
        Employee teamLeader = employee(3L, "team-leader");
        group(20L, "division", divisionHead.getId(), null, false);
        group(10L, "team", teamLeader.getId(), 20L, false);
        // 상위 그룹과 하위 그룹 모두에 소속돼 있으면 하위 그룹을 기준으로 한다.
        when(groupMemberRepository.findByEmployeeId(1L))
                .thenReturn(List.of(GroupMember.of(20L, 1L), GroupMember.of(10L, 1L)));

        assertThat(approversOf(applicant.getId())).containsExactly(teamLeader.getId(), divisionHead.getId());
    }

    @Test
    void parentLeaderApprovesWhenDepartmentHasNoLeader() {
        Employee applicant = employee(1L, "applicant");
        Employee manager = employee(2L, "manager");
        group(10L, "department", null, 20L, false);
        group(20L, "parent", manager.getId(), null, false);

        assertThat(approversOf(applicant.getId())).containsExactly(manager.getId(), null);
    }

    @Test
    void presidentIsFallbackWhenOnlySelfAndExcludedLeadersExist() {
        Employee applicant = employee(1L, "applicant");
        employee(2L, "excluded-leader");
        Employee president = employee(4L, "president", "代表 取締役");
        group(10L, "department", applicant.getId(), 20L, false);
        group(20L, "parent", 2L, null, true);

        assertThat(approversOf(applicant.getId())).containsExactly(president.getId(), null);
    }

    @Test
    void shachoIsTreatedAsPresident() {
        // 직책이 社長 이어도 代表取締役 와 같이 폴백 승인자·메일 CC·자동 승인 대상이다
        employee(1L, "applicant");
        Employee president = employee(2L, "president", "社長");

        assertThat(approversOf(1L)).containsExactly(president.getId(), null);
        leaveService.create(request(), auth("applicant"));
        verify(leaveMailSender).send(eq(president.getEmail()), eq(president.getEmail()), anyString(), anyString());
        assertThat(leaveService.create(request(), auth("president")).getStatus()).isEqualTo("承認");
    }

    @Test
    void presidentDoesNotApproveOwnApplicationAsFallback() {
        Employee president = employee(1L, "president", "代表取締役");
        group(10L, "department", president.getId(), null, true);

        assertThat(approversOf(president.getId())).containsExactly(null, null);
    }

    // ───── 신청 ─────

    @Test
    void groupLeaderApplicationIsApprovedImmediatelyAndPresidentIsCopied() {
        Employee applicant = employee(1L, "leader");
        Employee president = employee(2L, "president", "代表取締役");
        group(10L, "department", applicant.getId(), null, false);

        LeaveResponse response = leaveService.create(request(), auth("leader"));

        assertThat(response.getStatus()).isEqualTo("承認");
        verify(leaveMailSender).send(eq(applicant.getEmail()), eq(president.getEmail()), anyString(), contains("不要（自動承認）"));
    }

    @Test
    void partLeaderApplicationNeedsGroupLeaderApproval() {
        // 開発Part2 파트장(丁) → 技術グループ 그룹장(申) 승인, SI事業部(제외)로는 올라가지 않는다
        employee(1L, "part-leader");
        Employee groupLeader = employee(2L, "group-leader");
        employee(3L, "division-head");
        group(10L, "department", 1L, 20L, false);
        group(20L, "group", 2L, 30L, false);
        group(30L, "division", 3L, null, true);

        LeaveResponse response = leaveService.create(request(), auth("part-leader"));

        assertThat(response.getStatus()).isEqualTo("待機中");
        assertThat(response.getFirstApproverId()).isEqualTo(2L);
        assertThat(response.getUpperApproverId()).isNull();
        verify(leaveMailSender).send(eq(groupLeader.getEmail()), any(), anyString(), anyString());
    }

    @Test
    void leaderOfPartAndGroupWithNoApproverAboveIsApprovedImmediately() {
        // 파트장 겸 그룹장(申): 위는 승인 제외 그룹뿐이므로 자동 승인
        employee(1L, "part-and-group-leader");
        employee(3L, "division-head");
        group(10L, "department", 1L, 20L, false);
        group(20L, "group", 1L, 30L, false);
        group(30L, "division", 3L, null, true);

        LeaveResponse response = leaveService.create(request(), auth("part-and-group-leader"));

        assertThat(response.getStatus()).isEqualTo("承認");
    }

    @Test
    void ordinaryApplicationRemainsPendingStoresApproversAndCopiesPresident() {
        employee(1L, "applicant");
        Employee leader = employee(2L, "leader");
        Employee president = employee(3L, "president", "代表取締役");
        group(10L, "department", 2L, null, false);

        LeaveResponse response = leaveService.create(request(), auth("applicant"));

        assertThat(response.getStatus()).isEqualTo("待機中");
        assertThat(response.getFirstApproverId()).isEqualTo(2L);
        assertThat(response.getFirstApproverName()).isEqualTo("leader");
        assertThat(response.getUpperApproverId()).isNull();
        verify(leaveMailSender).send(eq(leader.getEmail()), eq(president.getEmail()), anyString(), anyString());
    }

    @Test
    void ordinaryEmployeeWithoutApproverIsRejected() {
        employee(1L, "applicant");

        assertThatThrownBy(() -> leaveService.create(request(), auth("applicant")))
                .isInstanceOf(CustomException.class);
        verifyNoInteractions(leaveMailSender);
        verify(leaveRepository, never()).save(any());
    }

    // ───── 조직도 변경 후에도 승인자 유지 ─────

    @Test
    void storedApproverKeepsAccessAfterLeaderChanges() {
        employee(1L, "applicant");
        employee(2L, "old-leader");
        employee(3L, "new-leader");
        Group department = group(10L, "department", 2L, null, false);
        Leave leave = pendingLeave(1L, 2L, null);

        // 동기화로 리더가 바뀜
        department.syncLeader(3L);

        List<LeaveResponse> forOldLeader = leaveService.getList(null, null, auth("old-leader"));
        assertThat(forOldLeader).singleElement().satisfies(r -> {
            assertThat(r.getCanAct()).isTrue();
            assertThat(r.getAssignedToMe()).isTrue();
        });
        assertThat(leaveService.getList(null, null, auth("new-leader"))).isEmpty();

        assertThatThrownBy(() -> leaveService.updateStatus(leave.getId(), "承認", null, auth("new-leader")))
                .isInstanceOf(CustomException.class);
        leaveService.updateStatus(leave.getId(), "承認", null, auth("old-leader"));
        assertThat(leave.getStatus()).isEqualTo("承認");
    }

    @Test
    void storedApproverKeepsAccessAfterApplicantDepartmentChanges() {
        Employee applicant = employee(1L, "applicant");
        employee(2L, "leader");
        group(10L, "department", 2L, null, false);
        Leave leave = pendingLeave(1L, 2L, null);

        ReflectionTestUtils.setField(applicant, "department", "削除された部署");

        assertThat(leaveService.getList(null, null, auth("leader"))).hasSize(1);
        leaveService.updateStatus(leave.getId(), "承認", null, auth("leader"));
        assertThat(leave.getStatus()).isEqualTo("承認");
    }

    @Test
    void upperStageUsesStoredUpperApproverAndMailsThem() {
        employee(1L, "applicant");
        employee(2L, "first");
        Employee upper = employee(3L, "upper");
        employee(4L, "new-upper");
        Leave leave = pendingLeave(1L, 2L, 3L);

        leaveService.updateStatus(leave.getId(), "承認", null, auth("first"));
        assertThat(leave.getStatus()).isEqualTo("上位承認待ち");
        verify(leaveMailSender).send(eq(upper.getEmail()), any(), anyString(), anyString());

        assertThatThrownBy(() -> leaveService.updateStatus(leave.getId(), "承認", null, auth("first")))
                .isInstanceOf(CustomException.class);
        assertThatThrownBy(() -> leaveService.updateStatus(leave.getId(), "承認", null, auth("new-upper")))
                .isInstanceOf(CustomException.class);
        leaveService.updateStatus(leave.getId(), "承認", null, auth("upper"));
        assertThat(leave.getStatus()).isEqualTo("承認");
    }

    @Test
    void legacyLeaveWithoutStoredApproversIsPinnedOnFirstAction() {
        employee(1L, "applicant");
        employee(2L, "first");
        employee(3L, "upper");
        employee(4L, "replacement");
        Group team = group(10L, "department", 2L, 20L, false);
        group(20L, "division", 3L, null, false);
        Leave leave = pendingLeave(1L, null, null);

        leaveService.updateStatus(leave.getId(), "承認", null, auth("first"));
        assertThat(leave.getFirstApproverId()).isEqualTo(2L);
        assertThat(leave.getUpperApproverId()).isEqualTo(3L);

        team.syncLeader(4L);
        leaveService.updateStatus(leave.getId(), "承認", null, auth("upper"));
        assertThat(leave.getStatus()).isEqualTo("承認");
    }

    @Test
    void backfillAssignsCurrentApproversOnlyToLeavesWithoutThem() {
        employee(1L, "applicant");
        employee(2L, "leader");
        employee(5L, "someone-else");
        group(10L, "department", 2L, null, false);
        Leave legacy = Leave.create(1L, "代休", LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 14), 1.0, "私用");
        Leave assigned = Leave.create(1L, "代休", LocalDate.of(2026, 12, 15), LocalDate.of(2026, 12, 15), 1.0, "私用");
        assigned.assignApprovers(5L, null);
        when(leaveRepository.findAll()).thenReturn(List.of(legacy, assigned));

        assertThat(leaveService.assignMissingApprovers()).isEqualTo(1);
        assertThat(legacy.getFirstApproverId()).isEqualTo(2L);
        assertThat(assigned.getFirstApproverId()).isEqualTo(5L);
    }

    // ───── 열람 ─────

    @Test
    void salesCanReadAllLeavesButCannotApproveAnUnassignedApplication() {
        Employee sales = employee(1L, "sales");
        ReflectionTestUtils.setField(sales, "department", "営業１グループ");
        employee(2L, "applicant");
        employee(3L, "leader");
        Leave leave = pendingLeave(2L, 3L, null);

        assertThat(leaveService.getList(null, null, auth("sales"))).singleElement()
                .satisfies(r -> assertThat(r.getCanAct()).isFalse());
        assertThatThrownBy(() -> leaveService.updateStatus(leave.getId(), "承認", null, auth("sales")))
                .isInstanceOf(CustomException.class);
        assertThat(leave.getStatus()).isEqualTo("待機中");
    }

    @Test
    void unrelatedEmployeeCannotSeeOthersLeave() {
        employee(1L, "applicant");
        employee(2L, "leader");
        employee(3L, "other");
        pendingLeave(1L, 2L, null);

        assertThat(leaveService.getList(null, null, auth("other"))).isEmpty();
        assertThat(leaveService.getList(null, null, auth("applicant"))).hasSize(1);
    }

    // ───── helpers ─────

    /** [1차 승인자 ID, 상위 승인자 ID] */
    private List<Long> approversOf(Long applicantId) {
        Employee applicant = employees.stream().filter(e -> e.getId().equals(applicantId)).findFirst().orElseThrow();
        Object org = ReflectionTestUtils.invokeMethod(leaveService, "loadOrg");
        try {
            var method = Arrays.stream(LeaveService.class.getDeclaredMethods())
                    .filter(m -> m.getName().equals("resolveApprovers"))
                    .findFirst()
                    .orElseThrow();
            method.setAccessible(true);
            Object ids = method.invoke(leaveService, applicant, org);
            var first = ids.getClass().getDeclaredMethod("first");
            var upper = ids.getClass().getDeclaredMethod("upper");
            first.setAccessible(true);
            upper.setAccessible(true);
            return Arrays.asList((Long) first.invoke(ids), (Long) upper.invoke(ids));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private Leave leaveRepositorySaved() {
        var captor = org.mockito.ArgumentCaptor.forClass(Leave.class);
        verify(leaveRepository, atLeastOnce()).save(captor.capture());
        return captor.getValue();
    }

    private Leave pendingLeave(Long applicantId, Long firstApproverId, Long upperApproverId) {
        Leave leave = Leave.create(applicantId, "代休", LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 14), 1.0, "私用");
        ReflectionTestUtils.setField(leave, "id", 100L);
        if (firstApproverId != null) {
            leave.assignApprovers(firstApproverId, upperApproverId);
        }
        when(leaveRepository.findById(100L)).thenReturn(Optional.of(leave));
        when(leaveRepository.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(leave));
        return leave;
    }

    private Group group(Long id, String name, Long leaderId, Long parentId, boolean excluded) {
        Group group = Group.create(name, "", leaderId, parentId, null, excluded);
        ReflectionTestUtils.setField(group, "id", id);
        groups.add(group);
        return group;
    }

    private UsernamePasswordAuthenticationToken auth(String employeeNumber) {
        return new UsernamePasswordAuthenticationToken(employeeNumber, "");
    }

    private LeaveCreateRequest request() {
        LeaveCreateRequest request = new LeaveCreateRequest();
        ReflectionTestUtils.setField(request, "leaveType", "代休");
        ReflectionTestUtils.setField(request, "startDate", "2026-12-14");
        ReflectionTestUtils.setField(request, "endDate", "2026-12-14");
        ReflectionTestUtils.setField(request, "reason", "私用");
        return request;
    }

    private Employee employee(Long id, String employeeNumber) {
        return employee(id, employeeNumber, "社員");
    }

    private Employee employee(Long id, String employeeNumber, String position) {
        Employee employee = Employee.create(
                employeeNumber,
                employeeNumber,
                employeeNumber,
                "日本",
                LocalDate.of(1990, 1, 1),
                "department",
                position,
                "一般社員",
                LocalDate.of(2020, 1, 1),
                employeeNumber + "@example.com",
                "在籍",
                0
        );
        ReflectionTestUtils.setField(employee, "id", id);
        employees.add(employee);
        return employee;
    }
}
