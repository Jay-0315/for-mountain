package com.mountain.for_mountain.domain.leave.service;

import com.mountain.for_mountain.common.CustomException;
import com.mountain.for_mountain.common.ErrorCode;
import com.mountain.for_mountain.domain.employee.model.entity.Employee;
import com.mountain.for_mountain.domain.employee.repository.EmployeeRepository;
import com.mountain.for_mountain.domain.group.model.entity.Group;
import com.mountain.for_mountain.domain.group.model.entity.GroupMember;
import com.mountain.for_mountain.domain.group.repository.GroupMemberRepository;
import com.mountain.for_mountain.domain.group.repository.GroupRepository;
import com.mountain.for_mountain.domain.leave.dto.LeaveApproverPreviewResponse;
import com.mountain.for_mountain.domain.leave.dto.LeaveCreateRequest;
import com.mountain.for_mountain.domain.leave.dto.LeaveResponse;
import com.mountain.for_mountain.domain.leave.dto.LeaveUpdateRequest;
import com.mountain.for_mountain.domain.leave.model.entity.Leave;
import com.mountain.for_mountain.domain.leave.repository.LeaveRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.text.Normalizer;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@Slf4j
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class LeaveService {

    private static final String STATUS_PENDING = "待機中";
    private static final String STATUS_UPPER_PENDING = "上位承認待ち";
    private static final String STATUS_APPROVED = "承認";
    private static final String STATUS_REJECTED = "拒否";
    /** 대표로 취급하는 직책. 代表取締役 와 社長 은 같은 역할이다. */
    private static final Set<String> PRESIDENT_POSITIONS = Set.of("代表取締役", "社長", "代表取締役社長");
    private static final String EMPLOYEE_ACTIVE_STATUS = "在籍";
    private static final Set<String> AUTO_APPROVED_POSITIONS = Set.of("代表取締役", "社長", "代表取締役社長", "取締役", "専務", "常務", "本部長", "部長", "グループ長");
    private static final List<String> CANCELLABLE_STATUSES = List.of(STATUS_PENDING);
    private static final Set<String> BALANCE_DEDUCTING_LEAVE_TYPES = Set.of("有給", "午前給(有給)", "午後給(有給)");
    private static final Set<String> BALANCE_RESERVED_STATUSES = Set.of(STATUS_PENDING, STATUS_UPPER_PENDING, STATUS_APPROVED);
    private static final int[] GRANT_SCHEDULE = {10, 11, 12, 14, 16, 18, 20};
    private static final Set<String> HALF_DAY_TYPES = Set.of("午前給(有給)", "午後給(有給)");

    private final LeaveRepository leaveRepository;
    private final EmployeeRepository employeeRepository;
    private final GroupRepository groupRepository;
    private final GroupMemberRepository groupMemberRepository;
    private final LeaveMailSender leaveMailSender;
    private final LeaveHoliday leaveHoliday;

    @Value("${app.frontend-base-url:}")
    private String frontendBaseUrl;

    // ───────────────────────── 조회 ─────────────────────────

    public List<LeaveResponse> getList(String status, String department, Authentication authentication) {
        if (authentication == null || authentication.getName() == null || authentication.getName().isBlank()) {
            return List.of();
        }

        Employee caller = employeeRepository.findByEmployeeNumber(authentication.getName())
                .orElseThrow(() -> new CustomException(ErrorCode.ACCOUNT_NOT_FOUND));
        Org org = loadOrg();
        boolean viewAll = canViewAllLeaves(caller, org);
        // 대표와 영업 조직은 전체 열람 가능하며, 승인 권한은 별도로 검사한다.
        return leaveRepository.findAllByOrderByCreatedAtDesc().stream()
                .map(leave -> toResponse(leave, caller, org))
                .filter(leave -> viewAll
                        || leave.getEmployeeId().equals(caller.getId())
                        || Boolean.TRUE.equals(leave.getAssignedToMe()))
                .filter(leave -> status == null || status.isBlank() || leave.getStatus().equals(status))
                .filter(leave -> department == null || department.isBlank() || leave.getDepartment().equals(department))
                .toList();
    }

    /** 로그인한 사원이 지금 신청하면 배정될 승인자. 신청 화면 표시용. */
    public LeaveApproverPreviewResponse previewApprovers(Authentication authentication) {
        Employee caller = requireCaller(authentication);
        Org org = loadOrg();
        if (isAutoApproved(caller, org)) {
            return new LeaveApproverPreviewResponse(true, null, null);
        }
        ApproverIds ids = resolveApprovers(caller, org);
        return new LeaveApproverPreviewResponse(
                false,
                toApproverSummary(org.employee(ids.first())),
                toApproverSummary(org.employee(ids.upper()))
        );
    }

    // ───────────────────────── 신청/수정/취소 ─────────────────────────

    /**
     * 휴가 신청. 신청자는 토큰 주체로만 결정한다.
     * 승인자는 이 시점의 조직도로 확정해 저장하고, 이후 조직도가 바뀌어도 유지한다.
     */
    @Transactional
    public LeaveResponse create(LeaveCreateRequest request, Authentication authentication) {
        Employee employee = requireCaller(authentication);
        if (!employee.isProfileComplete()) {
            throw new CustomException(ErrorCode.EMPLOYEE_PROFILE_INCOMPLETE);
        }
        LocalDate start = LocalDate.parse(request.getStartDate());
        LocalDate end = HALF_DAY_TYPES.contains(request.getLeaveType())
                ? start
                : LocalDate.parse(request.getEndDate());
        double days = calcDays(request.getLeaveType(), start, end);

        validateLeaveDaysWithinBalance(employee, request.getLeaveType(), days);

        Org org = loadOrg();
        boolean autoApproved = isAutoApproved(employee, org);
        ApproverIds approvers = resolveApprovers(employee, org);
        if (!autoApproved && approvers.first() == null) {
            throw new CustomException(ErrorCode.LEAVE_APPROVER_NOT_CONFIGURED);
        }

        Leave leave = Leave.create(employee.getId(), request.getLeaveType(), start, end, days, request.getReason());
        leave.assignApprovers(approvers.first(), approvers.upper());
        Leave saved = leaveRepository.save(leave);
        if (autoApproved) {
            saved.updateStatus(STATUS_APPROVED);
            sendLeaveRequestMail(employee, saved, employee, org);
        } else {
            sendLeaveRequestMail(employee, saved, org.employee(approvers.first()), org);
        }
        return toResponse(saved, employee, org);
    }

    @Transactional
    public LeaveResponse updateOwnPendingLeave(Long id, LeaveUpdateRequest request, String employeeNumber) {
        Leave leave = leaveRepository.findById(id)
                .orElseThrow(() -> new CustomException(ErrorCode.LEAVE_NOT_FOUND));
        Employee currentEmployee = employeeRepository.findByEmployeeNumber(employeeNumber == null ? "" : employeeNumber.trim())
                .orElseThrow(() -> new CustomException(ErrorCode.ACCOUNT_NOT_FOUND));

        if (!leave.getEmployeeId().equals(currentEmployee.getId()) || !STATUS_PENDING.equals(leave.getStatus())) {
            throw new CustomException(ErrorCode.ACCESS_DENIED);
        }

        LocalDate start = LocalDate.parse(request.getStartDate());
        LocalDate end = HALF_DAY_TYPES.contains(request.getLeaveType())
                ? start
                : LocalDate.parse(request.getEndDate());
        double days = calcDays(request.getLeaveType(), start, end);

        validateLeaveDaysWithinBalance(currentEmployee, request.getLeaveType(), days, leave.getId());
        leave.updateDetails(request.getLeaveType(), start, end, days, request.getReason());
        return toResponse(leave, currentEmployee, loadOrg());
    }

    @Transactional
    public void cancelOwnPendingLeave(Long id, String employeeNumber) {
        Leave leave = leaveRepository.findById(id)
                .orElseThrow(() -> new CustomException(ErrorCode.LEAVE_NOT_FOUND));
        Employee currentEmployee = employeeRepository.findByEmployeeNumber(employeeNumber == null ? "" : employeeNumber.trim())
                .orElseThrow(() -> new CustomException(ErrorCode.ACCOUNT_NOT_FOUND));

        if (!leave.getEmployeeId().equals(currentEmployee.getId()) || !CANCELLABLE_STATUSES.contains(leave.getStatus())) {
            throw new CustomException(ErrorCode.ACCESS_DENIED);
        }

        leaveRepository.delete(leave);
    }

    // ───────────────────────── 승인/거부/되돌리기 ─────────────────────────

    /** 승인/거부/되돌리기는 각 단계의 지정 승인자만 가능하다 (ADMIN 역할이어도 우회 불가). */
    @Transactional
    public LeaveResponse updateStatus(Long id, String status, String rejectReason, Authentication authentication) {
        Leave leave = leaveRepository.findById(id)
                .orElseThrow(() -> new CustomException(ErrorCode.LEAVE_NOT_FOUND));
        Employee caller = authentication == null ? null
                : employeeRepository.findByEmployeeNumber(authentication.getName()).orElse(null);
        Org org = loadOrg();
        Employee applicant = org.requireEmployee(leave.getEmployeeId());
        ApproverIds approvers = approversOf(leave, org);
        if (!leave.hasAssignedApprovers() && approvers.first() != null) {
            // 승인자가 저장되지 않은 과거 신청은 처음 처리될 때 고정한다.
            leave.assignApprovers(approvers.first(), approvers.upper());
        }
        if (!canActOnCurrentStage(leave, caller, approvers)) {
            throw new CustomException(ErrorCode.ACCESS_DENIED);
        }

        if (STATUS_APPROVED.equals(status)) {
            if (STATUS_PENDING.equals(leave.getStatus())) {
                validateLeaveDaysWithinBalance(applicant, leave.getLeaveType(), leave.getDays(), leave.getId());
                if (approvers.upper() != null) {
                    leave.updateStatus(STATUS_UPPER_PENDING);
                    sendLeaveRequestMail(applicant, leave, org.employee(approvers.upper()), org);
                } else {
                    leave.updateStatus(STATUS_APPROVED);
                }
                return toResponse(leave, caller, org);
            }
            if (STATUS_UPPER_PENDING.equals(leave.getStatus())) {
                validateLeaveDaysWithinBalance(applicant, leave.getLeaveType(), leave.getDays(), leave.getId());
                leave.updateStatus(STATUS_APPROVED);
                return toResponse(leave, caller, org);
            }
            throw new CustomException(ErrorCode.ACCESS_DENIED);
        }

        if (STATUS_REJECTED.equals(status)) {
            leave.updateStatus(STATUS_REJECTED, rejectReason);
            return toResponse(leave, caller, org);
        }

        if (STATUS_PENDING.equals(status)) {
            leave.updateStatus(STATUS_PENDING);
            return toResponse(leave, caller, org);
        }

        throw new CustomException(ErrorCode.ACCESS_DENIED);
    }

    /**
     * 승인자가 저장되지 않은 과거 신청에 현재 조직도 기준 승인자를 채운다.
     * 앱 기동 시 한 번 실행되며, 이미 채워진 신청은 건드리지 않는다.
     */
    @Transactional
    public int assignMissingApprovers() {
        Org org = loadOrg();
        int assigned = 0;
        for (Leave leave : leaveRepository.findAll()) {
            if (leave.hasAssignedApprovers()) continue;
            Employee applicant = org.employeesById().get(leave.getEmployeeId());
            if (applicant == null) continue;
            ApproverIds approvers = resolveApprovers(applicant, org);
            if (approvers.first() == null) continue;
            leave.assignApprovers(approvers.first(), approvers.upper());
            assigned++;
        }
        return assigned;
    }

    /**
     * 현재 단계에서 caller 가 처리할 수 있는지.
     * 待機中 → 1차 승인자, 上位承認待ち → 상위 승인자, 처리 완료 건(되돌리기/거부) → 둘 중 누구나.
     */
    private boolean canActOnCurrentStage(Leave leave, Employee caller, ApproverIds approvers) {
        if (caller == null) {
            return false;
        }
        Long callerId = caller.getId();
        if (STATUS_PENDING.equals(leave.getStatus())) {
            return callerId.equals(approvers.first());
        }
        if (STATUS_UPPER_PENDING.equals(leave.getStatus())) {
            return callerId.equals(approvers.upper());
        }
        return approvers.contains(callerId);
    }

    /** 저장된 승인자를 우선 사용하고, 없는 과거 신청만 현재 조직도로 계산한다. */
    private ApproverIds approversOf(Leave leave, Org org) {
        if (leave.hasAssignedApprovers()) {
            return new ApproverIds(leave.getFirstApproverId(), leave.getUpperApproverId());
        }
        Employee applicant = org.employeesById().get(leave.getEmployeeId());
        return applicant == null ? ApproverIds.NONE : resolveApprovers(applicant, org);
    }

    // ───────────────────────── 조직도 → 승인 라인 ─────────────────────────

    /**
     * 승인자 결정.
     * 신청자의 소속 그룹부터 상위로 올라가며 리더가 있는 그룹을 찾는다
     * (신청자 본인이 리더인 그룹과 승인 제외 그룹(例: 本部)은 건너뛴다).
     * - 1차 승인자: 처음 만나는 리더 (例: 파트장)
     * - 상위 승인자: 그 다음 단계에서 만나는 리더 (例: 그룹장).
     *   1차 승인자와 같은 사람이면 상위 승인 없이 1단계로 끝난다.
     * 조직에서 승인자를 찾지 못한 경우에만 대표를 1차 승인자로 한다.
     */
    private ApproverIds resolveApprovers(Employee applicant, Org org) {
        if (applicant == null) {
            return ApproverIds.NONE;
        }
        ApproverIds fromOrg = resolveOrgApprovers(applicant, org);
        if (fromOrg.first() != null) {
            return fromOrg;
        }
        return resolvePresident(org)
                .filter(president -> !president.getId().equals(applicant.getId()))
                .map(president -> new ApproverIds(president.getId(), null))
                .orElse(ApproverIds.NONE);
    }

    /** 조직도(소속 그룹 → 상위 그룹)의 리더만으로 정한 승인자. 대표 폴백은 포함하지 않는다. */
    private ApproverIds resolveOrgApprovers(Employee applicant, Org org) {
        Long first = null;
        Group group = resolveApplicantGroup(applicant, org).orElse(null);
        Set<Long> visitedGroups = new HashSet<>();
        while (group != null && visitedGroups.add(group.getId())) {
            Long leaderId = Boolean.TRUE.equals(group.getExcludeFromApproval()) ? null : group.getLeaderId();
            if (leaderId != null && !leaderId.equals(applicant.getId()) && org.employeesById().containsKey(leaderId)) {
                if (first == null) {
                    first = leaderId;
                } else {
                    return new ApproverIds(first, leaderId.equals(first) ? null : leaderId);
                }
            }
            group = group.getParentGroupId() == null ? null : org.groupsById().get(group.getParentGroupId());
        }
        return new ApproverIds(first, null);
    }

    /**
     * 신청자의 소속 그룹. 부서명과 같은 이름의 그룹을 우선하고,
     * 이름이 맞지 않으면(동기화로 부서명이 바뀐 경우 등) 그룹 소속 정보로 찾는다.
     */
    private Optional<Group> resolveApplicantGroup(Employee applicant, Org org) {
        String department = applicant.getDepartment();
        if (department != null && !department.isBlank()) {
            String trimmed = department.trim();
            Optional<Group> exact = org.groups().stream()
                    .filter(group -> trimmed.equals(group.getName()))
                    .findFirst();
            if (exact.isPresent()) {
                return exact;
            }
            String normalized = normalizeOrganizationLabel(department);
            Optional<Group> byNormalizedName = org.groups().stream()
                    .filter(group -> normalizeOrganizationLabel(group.getName()).equals(normalized))
                    .findFirst();
            if (byNormalizedName.isPresent()) {
                return byNormalizedName;
            }
        }

        Set<Long> memberGroupIds = groupMemberRepository.findByEmployeeId(applicant.getId()).stream()
                .map(GroupMember::getGroupId)
                .collect(Collectors.toSet());
        if (memberGroupIds.isEmpty()) {
            return Optional.empty();
        }
        // 여러 그룹에 속해 있으면 가장 하위(다른 소속 그룹의 상위가 아닌) 그룹을 쓴다.
        Set<Long> ancestorIds = new HashSet<>();
        for (Long groupId : memberGroupIds) {
            Group current = org.groupsById().get(groupId);
            Set<Long> visited = new HashSet<>();
            while (current != null && current.getParentGroupId() != null && visited.add(current.getId())) {
                ancestorIds.add(current.getParentGroupId());
                current = org.groupsById().get(current.getParentGroupId());
            }
        }
        return org.groups().stream()
                .filter(group -> memberGroupIds.contains(group.getId()))
                .filter(group -> !ancestorIds.contains(group.getId()))
                .findFirst();
    }

    private Optional<Employee> resolvePresident(Org org) {
        String normalizedStatus = normalizeOrganizationLabel(EMPLOYEE_ACTIVE_STATUS);
        return org.employeesById().values().stream()
                .filter(this::isPresident)
                .filter(employee -> normalizeOrganizationLabel(employee.getStatus()).equals(normalizedStatus))
                .min(Comparator.comparing(Employee::getId));
    }

    /**
     * 자동 승인 대상.
     * - 임원·부장·그룹장 등 지정 직책
     * - 조직도에 자신보다 위의 승인자가 없는 그룹 리더.
     *   상위 그룹에 리더가 있는 리더(例: 파트장)는 그 리더(例: 그룹장)의 승인을 받는다.
     */
    private boolean isAutoApproved(Employee employee, Org org) {
        if (employee == null) return false;
        if (AUTO_APPROVED_POSITIONS.contains(normalizeOrganizationLabel(employee.getPosition()))) {
            return true;
        }
        boolean leadsGroup = org.groups().stream().anyMatch(group -> employee.getId().equals(group.getLeaderId()));
        return leadsGroup && resolveOrgApprovers(employee, org).first() == null;
    }

    private boolean canViewAllLeaves(Employee employee, Org org) {
        if (isPresident(employee)) return true;
        if (isSalesDepartment(employee.getDepartment())) return true;
        return org.groups().stream().anyMatch(group -> isSalesDepartment(group.getName())
                && (employee.getId().equals(group.getLeaderId())
                || groupMemberRepository.findByGroupId(group.getId()).stream()
                .anyMatch(member -> employee.getId().equals(member.getEmployeeId()))));
    }

    private boolean isSalesDepartment(String department) {
        return normalizeOrganizationLabel(department).startsWith("営業");
    }

    private boolean isPresident(Employee employee) {
        return employee != null
                && PRESIDENT_POSITIONS.contains(normalizeOrganizationLabel(employee.getPosition()));
    }

    private String normalizeOrganizationLabel(String value) {
        if (value == null) {
            return "";
        }
        return Normalizer.normalize(value, Normalizer.Form.NFKC)
                .replace("Part", "パート")
                .replace("part", "パート")
                .replaceAll("\\s+", "")
                .trim();
    }

    /** 요청 하나에서 조직도를 한 번만 읽기 위한 스냅샷. */
    private Org loadOrg() {
        List<Group> groups = groupRepository.findAllByOrderByCreatedAtAsc();
        return new Org(
                employeeRepository.findAll().stream()
                        .collect(Collectors.toMap(Employee::getId, Function.identity(), (left, right) -> left)),
                groups,
                groups.stream().collect(Collectors.toMap(Group::getId, Function.identity(), (left, right) -> left))
        );
    }

    private record Org(Map<Long, Employee> employeesById, List<Group> groups, Map<Long, Group> groupsById) {
        Employee employee(Long id) {
            return id == null ? null : employeesById.get(id);
        }

        Employee requireEmployee(Long id) {
            Employee employee = employee(id);
            if (employee == null) {
                throw new CustomException(ErrorCode.ACCOUNT_NOT_FOUND);
            }
            return employee;
        }
    }

    /** 1차 승인자와 상위 승인자(1단계 승인이면 null). */
    private record ApproverIds(Long first, Long upper) {
        static final ApproverIds NONE = new ApproverIds(null, null);

        boolean contains(Long employeeId) {
            return employeeId != null && (employeeId.equals(first) || employeeId.equals(upper));
        }
    }

    // ───────────────────────── 응답/메일 ─────────────────────────

    private Employee requireCaller(Authentication authentication) {
        if (authentication == null || authentication.getName() == null || authentication.getName().isBlank()) {
            throw new CustomException(ErrorCode.MISSING_TOKEN);
        }
        return employeeRepository.findByEmployeeNumber(authentication.getName().trim())
                .orElseThrow(() -> new CustomException(ErrorCode.ACCOUNT_NOT_FOUND));
    }

    private LeaveResponse toResponse(Leave leave, Employee caller, Org org) {
        Employee employee = org.requireEmployee(leave.getEmployeeId());
        ApproverIds approvers = approversOf(leave, org);
        Employee firstApprover = org.employee(approvers.first());
        Employee upperApprover = org.employee(approvers.upper());
        boolean assignedToMe = caller != null && approvers.contains(caller.getId());
        return new LeaveResponse(
                leave.getId(),
                employee.getId(),
                employee.getName(),
                employee.getDepartment(),
                leave.getLeaveType(),
                leave.getStartDate().toString(),
                leave.getEndDate().toString(),
                leave.getDays(),
                leave.getReason(),
                leave.getRejectReason(),
                leave.getStatus(),
                leave.getAppliedAt().toString(),
                approvers.first(),
                firstApprover == null ? null : firstApprover.getName(),
                approvers.upper(),
                upperApprover == null ? null : upperApprover.getName(),
                assignedToMe,
                canActOnCurrentStage(leave, caller, approvers)
        );
    }

    private LeaveApproverPreviewResponse.Approver toApproverSummary(Employee employee) {
        if (employee == null) return null;
        return new LeaveApproverPreviewResponse.Approver(
                employee.getId(), employee.getName(), employee.getDepartment(), employee.getPosition());
    }

    private void sendLeaveRequestMail(Employee employee, Leave leave, Employee leader, Org org) {
        if (leader == null || leader.getEmail() == null || leader.getEmail().isBlank()) {
            return;
        }
        // 메일 내용은 트랜잭션 안에서 미리 구성하고, 실제 발송은 커밋 후 1회만 수행한다.
        String to = leader.getEmail();
        String cc = resolvePresident(org).map(Employee::getEmail).orElse(null);
        String subject = "【休暇申請】" + employee.getName() + " さん";
        String body = buildLeaveRequestMailBody(employee, leave, leader);
        runAfterCommit(() -> leaveMailSender.send(to, cc, subject, body));
    }

    /** 트랜잭션이 있으면 커밋 후에, 없으면 즉시 실행한다. */
    private void runAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    private String buildLeaveRequestMailBody(Employee employee, Leave leave, Employee leader) {
        String approvalUrl = buildApprovalUrl(leave.getId());
        List<String> lines = new ArrayList<>(List.of(
                "━━━━━━━━━━━━━━━━━━━━━━━━━━━━",
                "休暇申請通知",
                "━━━━━━━━━━━━━━━━━━━━━━━━━━━━",
                "承認者      : " + (STATUS_APPROVED.equals(leave.getStatus()) ? "不要（自動承認）" : leader.getName()),
                "状態        : " + leave.getStatus(),
                "申請者      : " + employee.getName(),
                "所属部署    : " + employee.getDepartment(),
                "休暇種類    : " + leave.getLeaveType(),
                "期間        : " + leave.getStartDate() + " ~ " + leave.getEndDate(),
                "日数        : " + formatLeaveDays(leave.getDays()) + "日",
                "申請理由    : " + (leave.getReason() == null || leave.getReason().isBlank() ? "-" : leave.getReason()),
                ""
        ));
        if (approvalUrl != null) {
            lines.add("確認URL    : " + approvalUrl);
            lines.add("");
        }
        lines.add("社内システムで内容をご確認ください。");
        return String.join("\n", lines);
    }

    private String buildApprovalUrl(Long leaveId) {
        if (frontendBaseUrl == null || frontendBaseUrl.isBlank()) {
            return null;
        }
        String normalizedBaseUrl = frontendBaseUrl.endsWith("/")
                ? frontendBaseUrl.substring(0, frontendBaseUrl.length() - 1)
                : frontendBaseUrl;
        return normalizedBaseUrl + "/admin/leave/detail?id=" + leaveId;
    }

    // ───────────────────────── 잔여일수/일수 계산 ─────────────────────────

    private void validateLeaveDaysWithinBalance(Employee employee, String leaveType, Double requestedDays) {
        validateLeaveDaysWithinBalance(employee, leaveType, requestedDays, null);
    }

    private void validateLeaveDaysWithinBalance(Employee employee, String leaveType, Double requestedDays, Long excludedLeaveId) {
        double days = requestedDays == null ? 0 : requestedDays;
        if (days <= 0) {
            return;
        }

        if (!requiresLeaveBalance(leaveType)) {
            return;
        }

        double remainingDays = calculateRemainingLeaveDays(employee, excludedLeaveId);
        if (days > remainingDays) {
            throw new CustomException(ErrorCode.INSUFFICIENT_LEAVE_BALANCE);
        }
    }

    private double calculateRemainingLeaveDays(Employee employee, Long excludedLeaveId) {
        if (employee.getJoinDate() == null) {
            return employee.getAnnualLeaveDays() == null ? 0 : employee.getAnnualLeaveDays();
        }

        LocalDate today = LocalDate.now();
        LocalDate joinDate = employee.getJoinDate();
        List<LeavePool> pools = new ArrayList<>();

        // 입사일 5일 + 입사 6개월 5일(초기 10일), 이후 매 입사 기념일마다 11/12/14/16/18/20일 누적(시효 2년).
        addLeavePoolIfActive(pools, joinDate, 5, today);
        addLeavePoolIfActive(pools, joinDate.plusMonths(6), 5, today);
        for (int year = 1; ; year++) {
            LocalDate grantDate = joinDate.plusYears(year);
            if (grantDate.isAfter(today)) {
                break;
            }
            addLeavePoolIfActive(pools, grantDate, getGrantDays(year), today);
        }

        List<Leave> reservedLeaves = leaveRepository.findAllByOrderByCreatedAtDesc().stream()
                .filter(leave -> leave.getEmployeeId().equals(employee.getId()))
                .filter(leave -> excludedLeaveId == null || !excludedLeaveId.equals(leave.getId()))
                .filter(leave -> BALANCE_RESERVED_STATUSES.contains(leave.getStatus()))
                .filter(this::requiresLeaveBalance)
                .sorted(Comparator.comparing(Leave::getStartDate))
                .toList();

        for (Leave leave : reservedLeaves) {
            double daysLeft = leave.getDays() == null ? 0 : leave.getDays();
            for (LeavePool pool : pools) {
                if (daysLeft <= 0) {
                    break;
                }
                if ((leave.getStartDate().isEqual(pool.grantDate) || leave.getStartDate().isAfter(pool.grantDate))
                        && leave.getStartDate().isBefore(pool.expiryDate)
                        && pool.remainingDays > 0) {
                    double deduct = Math.min(daysLeft, pool.remainingDays);
                    pool.remainingDays -= deduct;
                    daysLeft -= deduct;
                }
            }
        }

        return pools.stream()
                .mapToDouble(pool -> pool.remainingDays)
                .sum();
    }

    private boolean requiresLeaveBalance(Leave leave) {
        return leave != null && requiresLeaveBalance(leave.getLeaveType());
    }

    private boolean requiresLeaveBalance(String leaveType) {
        if (leaveType == null || leaveType.isBlank()) {
            return false;
        }

        return BALANCE_DEDUCTING_LEAVE_TYPES.contains(leaveType.trim());
    }

    private String formatLeaveDays(Double days) {
        if (days == null) {
            return "0";
        }
        if (days.doubleValue() == Math.rint(days.doubleValue())) {
            return String.valueOf(days.intValue());
        }
        return String.valueOf(days);
    }

    private int getGrantDays(int index) {
        return GRANT_SCHEDULE[Math.min(index, GRANT_SCHEDULE.length - 1)];
    }

    /** 부여일이 지났고(부여됨) 아직 만료(부여일+2년)되지 않은 풀만 추가한다. */
    private void addLeavePoolIfActive(List<LeavePool> pools, LocalDate grantDate, int days, LocalDate today) {
        if (grantDate.isAfter(today)) {
            return; // 아직 부여 전
        }
        LocalDate expiryDate = grantDate.plusYears(2);
        if (!expiryDate.isAfter(today)) {
            return; // 이미 만료
        }
        pools.add(new LeavePool(grantDate, expiryDate, days));
    }

    private double calcDays(String leaveType, LocalDate start, LocalDate end) {
        if (HALF_DAY_TYPES.contains(leaveType)) {
            return 0.5;
        }
        if (end.isBefore(start)) {
            return 0;
        }

        Set<LocalDate> holidays = leaveHoliday.getHolidays(start, end);
        double days = 0;
        for (LocalDate date = start; !date.isAfter(end); date = date.plusDays(1)) {
            DayOfWeek dayOfWeek = date.getDayOfWeek();
            boolean weekend = dayOfWeek == DayOfWeek.SATURDAY || dayOfWeek == DayOfWeek.SUNDAY;
            if (!weekend && !holidays.contains(date)) {
                days++;
            }
        }
        return days;
    }

    public Map<String, Object> calcDaysPreview(String leaveType, String startDate, String endDate) {
        LocalDate start = LocalDate.parse(startDate);
        LocalDate end = HALF_DAY_TYPES.contains(leaveType) ? start : LocalDate.parse(endDate);
        return Map.of("days", calcDays(leaveType, start, end));
    }

    private static final class LeavePool {
        private final LocalDate grantDate;
        private final LocalDate expiryDate;
        private double remainingDays;

        private LeavePool(LocalDate grantDate, LocalDate expiryDate, double remainingDays) {
            this.grantDate = grantDate;
            this.expiryDate = expiryDate;
            this.remainingDays = remainingDays;
        }
    }
}
