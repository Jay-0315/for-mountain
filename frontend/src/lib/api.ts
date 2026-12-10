// 정적 배포: /api/v1/... → .htaccess → proxy.php → localhost:8081
const API_BASE = "";
const DEFAULT_BOARD_AUTHOR = "株式会社MOUNTAIN";

function withQuery(path: string, params: URLSearchParams) {
  const query = params.toString();
  return query ? `${path}?${query}` : path;
}

async function errorMessage(res: Response, fallback: string) {
  const json = await res.json().catch(() => ({}));
  return (json as { message?: string }).message ?? fallback;
}

// ── Types ───────────────────────────────────────────────────
export type BoardPost = {
  id: number;
  title: string;
  content: string;
  author: string;
  category: string;
  imageName: string | null;
  imageData: string | null;
  videoName: string | null;
  videoData: string | null;
  attachmentName: string | null;
  attachmentData: string | null;
  createdAt: string;
  updatedAt: string;
};

export type BoardListResponse = {
  posts: BoardPost[];
  totalElements: number;
  totalPages: number;
  currentPage: number;
  last: boolean;
};

export type UploadResponse = {
  fileUrl: string;
};

export type CreateEmployeeAccountResponse = {
  username: string;
  name: string;
  setupToken: string;
  setupTokenExpiresAt: string;
};

// ── Public (no auth) ─────────────────────────────────────────
export async function fetchBoardList(
  page = 0,
  size = 10,
  category?: string
): Promise<BoardListResponse> {
  const params = new URLSearchParams({ page: String(page), size: String(size) });
  if (category) params.set("category", category);
  const res = await fetch(`${API_BASE}${withQuery("/api/v1/board", params)}`);
  if (!res.ok) throw new Error("Failed to fetch board list");
  return res.json();
}

export async function fetchBoardDetail(id: number): Promise<BoardPost> {
  const res = await fetch(`${API_BASE}/api/v1/board/${id}`);
  if (!res.ok) throw new Error("Failed to fetch board post");
  return res.json();
}

// ── Admin (requires JWT) ─────────────────────────────────────
export async function adminLogin(
  username: string,
  password: string
): Promise<{ token: string; tokenType: string }> {
  const res = await fetch(`${API_BASE}/api/v1/auth/login`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ username, password }),
  });
  if (!res.ok) {
    const json = await res.json().catch(() => ({}));
    throw new Error((json as { message?: string }).message ?? "Login failed");
  }
  return res.json();
}

export async function getLineWorksAuthorizationUrl(): Promise<string> {
  const res = await fetch(`${API_BASE}/api/v1/auth/lineworks/authorize`);
  if (!res.ok) throw new Error("LINE WORKS OAuth is unavailable");
  const data = await res.json() as { authorizationUrl: string };
  return data.authorizationUrl;
}

export async function exchangeLineWorksOAuth(code: string, state: string): Promise<{ token: string; tokenType: string }> {
  const params = new URLSearchParams({ code, state });
  const res = await fetch(`${API_BASE}/api/v1/auth/lineworks/exchange?${params.toString()}`, { method: "POST" });
  if (!res.ok) {
    const json = await res.json().catch(() => ({}));
    throw new Error((json as { message?: string }).message ?? "LINE WORKS login failed");
  }
  return res.json();
}

function authHeaders(token: string) {
  return {
    "Content-Type": "application/json",
    Authorization: `Bearer ${token}`,
  };
}

function authRequestHeaders(token?: string) {
  return token ? { Authorization: `Bearer ${token}` } : undefined;
}

export async function createBoardPost(
  token: string,
  data: {
    title: string;
    content: string;
    author: string;
    category: string;
    imageName: string | null;
    imageData: string | null;
    videoName: string | null;
    videoData: string | null;
    attachmentName: string | null;
    attachmentData: string | null;
  }
): Promise<BoardPost> {
  const res = await fetch(`${API_BASE}/api/v1/board`, {
    method: "POST",
    headers: authHeaders(token),
    body: JSON.stringify({
      ...data,
      author: data.author.trim() || DEFAULT_BOARD_AUTHOR,
    }),
  });
  if (!res.ok) throw new Error(await errorMessage(res, "Failed to create post"));
  return res.json();
}

export async function updateBoardPost(
  token: string,
  id: number,
  data: {
    title: string;
    content: string;
    category: string;
    imageName: string | null;
    imageData: string | null;
    videoName: string | null;
    videoData: string | null;
    attachmentName: string | null;
    attachmentData: string | null;
  }
): Promise<BoardPost> {
  const res = await fetch(`${API_BASE}/api/v1/board/${id}`, {
    method: "PUT",
    headers: authHeaders(token),
    body: JSON.stringify(data),
  });
  if (!res.ok) throw new Error("Failed to update post");
  return res.json();
}

export async function deleteBoardPost(token: string, id: number): Promise<void> {
  const res = await fetch(`${API_BASE}/api/v1/board/${id}`, {
    method: "DELETE",
    headers: authHeaders(token),
  });
  if (!res.ok) throw new Error("Failed to delete post");
}

export async function uploadFileToBackend(
  token: string,
  file: File,
  directory: string
): Promise<string> {
  const formData = new FormData();
  formData.append("file", file);
  formData.append("directory", directory);
  const res = await fetch(`${API_BASE}/api/v1/uploads`, {
    method: "POST",
    headers: { Authorization: `Bearer ${token}` },
    body: formData,
  });
  if (!res.ok) {
    const json = await res.json().catch(() => ({}));
    throw new Error((json as { message?: string }).message ?? "Failed to upload file");
  }
  const data: UploadResponse = await res.json();
  return data.fileUrl;
}

export async function createEmployeeAccount(
  token: string,
  employeeNumber: string
): Promise<CreateEmployeeAccountResponse> {
  const res = await fetch(`${API_BASE}/api/v1/admin/accounts`, {
    method: "POST",
    headers: authHeaders(token),
    body: JSON.stringify({ employeeNumber }),
  });
  if (!res.ok) {
    const json = await res.json().catch(() => ({}));
    throw new Error((json as { message?: string }).message ?? "Failed to create account");
  }
  return res.json();
}

export async function setupInitialPassword(params: {
  username: string;
  setupToken: string;
  newPassword: string;
}): Promise<void> {
  const res = await fetch(`${API_BASE}/api/v1/auth/password/setup`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(params),
  });
  if (!res.ok) {
    const json = await res.json().catch(() => ({}));
    throw new Error((json as { message?: string }).message ?? "Failed to set password");
  }
}

export async function requestPasswordReset(username: string): Promise<void> {
  const res = await fetch(`${API_BASE}/api/v1/auth/password/reset-request`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ username }),
  });
  if (!res.ok) {
    const json = await res.json().catch(() => ({}));
    throw new Error((json as { message?: string }).message ?? "Failed to request password reset");
  }
}

export async function changePassword(
  token: string,
  currentPassword: string,
  newPassword: string
): Promise<void> {
  const res = await fetch(`${API_BASE}/api/v1/auth/password/change`, {
    method: "POST",
    headers: authHeaders(token),
    body: JSON.stringify({ currentPassword, newPassword }),
  });
  if (!res.ok) {
    const json = await res.json().catch(() => ({}));
    throw new Error((json as { message?: string }).message ?? "Failed to change password");
  }
}

// ── Employee ─────────────────────────────────────────────────
export type EmployeeDto = {
  id: number;
  employeeNumber: string;
  name: string;
  nameKana: string;
  nationality: string;
  birthDate: string;
  department: string;
  position: string;
  jobTitle: string;
  joinDate: string;
  email: string;
  lineWorksUserId?: string | null;
  lineWorksExternalKey?: string | null;
  status: string;
  profileComplete?: boolean;
  annualLeaveDays: number | null;
};

function collapseWhitespace(value: string) {
  return value.replace(/\s+/g, " ").trim();
}

function stripWhitespace(value: string) {
  return value.replace(/\s+/g, "").trim();
}

function normalizeEmployee(employee: EmployeeDto): EmployeeDto {
  return {
    ...employee,
    employeeNumber: collapseWhitespace(employee.employeeNumber),
    name: collapseWhitespace(employee.name),
    nameKana: collapseWhitespace(employee.nameKana),
    nationality: collapseWhitespace(employee.nationality),
    department: collapseWhitespace(employee.department),
    position: collapseWhitespace(employee.position),
    jobTitle: collapseWhitespace(employee.jobTitle),
    email: collapseWhitespace(employee.email),
    status: stripWhitespace(employee.status),
  };
}

export async function fetchEmployees(token: string, params?: {
  status?: string;
  department?: string;
  keyword?: string;
}): Promise<EmployeeDto[]> {
  const q = new URLSearchParams();
  if (params?.status)     q.set("status", params.status);
  if (params?.department) q.set("department", params.department);
  if (params?.keyword)    q.set("keyword", params.keyword);
  const res = await fetch(`${API_BASE}${withQuery("/api/v1/employees", q)}`, {
    headers: authRequestHeaders(token),
  });
  if (!res.ok) throw new Error("Failed to fetch employees");
  const employees = (await res.json()) as EmployeeDto[];
  return employees.map(normalizeEmployee);
}

export async function createEmployee(
  token: string,
  data: Omit<EmployeeDto, "id">
): Promise<EmployeeDto> {
  const res = await fetch(`${API_BASE}/api/v1/employees`, {
    method: "POST",
    headers: authHeaders(token),
    body: JSON.stringify(data),
  });
  if (!res.ok) throw new Error("Failed to create employee");
  return res.json();
}

export async function updateEmployee(
  token: string,
  id: number,
  data: Partial<Omit<EmployeeDto, "id">>
): Promise<EmployeeDto> {
  const res = await fetch(`${API_BASE}/api/v1/employees/${id}`, {
    method: "PUT",
    headers: authHeaders(token),
    body: JSON.stringify(data),
  });
  if (!res.ok) throw new Error("Failed to update employee");
  return res.json();
}

export async function deleteEmployee(token: string, id: number): Promise<void> {
  const res = await fetch(`${API_BASE}/api/v1/employees/${id}`, {
    method: "DELETE",
    headers: authHeaders(token),
  });
  if (!res.ok) throw new Error("Failed to delete employee");
}

export type LineWorksSyncResponse = {
  enabled: boolean;
  mode: string;
  usersFetched: number;
  employeesLinked: number;
  employeesAlreadyLinked: number;
  employeesCreated: number;
  employeesSkipped: number;
  orgUnitsFetched: number;
  groupsLinked: number;
  groupsAlreadyLinked: number;
  groupMembersSynced: number;
  groupMembersSkipped: number;
  message: string;
};

export type LineWorksDirectoryCompareResponse = {
  enabled: boolean;
  usersFetched: number;
  orgUnitsFetched: number;
  employeeDiffs: {
    employeeId: number;
    employeeNumber: string;
    lineWorksUserId: string;
    fields: { field: string; currentValue: string; lineWorksValue: string }[];
  }[];
  groupDiffs: {
    groupId: number;
    groupName: string;
    lineWorksOrgUnitId: string;
    fields: { field: string; currentValue: string; lineWorksValue: string }[];
  }[];
  groupMembershipDiffs: {
    groupId: number;
    groupName: string;
    lineWorksOrgUnitId: string;
    addedEmployees: { employeeId: number; employeeNumber: string; name: string; email: string }[];
    removedEmployees: { employeeId: number; employeeNumber: string; name: string; email: string }[];
    unmatchedMembers: { lineWorksUserId: string; externalKey: string }[];
  }[];
  unmatchedLineWorksUsers: {
    userId: string;
    externalKey: string;
    email: string;
    name: string;
  }[];
  unmatchedEmployees: {
    employeeId: number;
    employeeNumber: string;
    email: string;
    name: string;
  }[];
  unmatchedOrgUnits: { lineWorksOrgUnitId: string; externalKey: string; name: string }[];
  unmatchedGroups: { groupId: number; name: string }[];
  message: string;
};

export async function syncLineWorksDirectory(token: string): Promise<LineWorksSyncResponse> {
  const res = await fetch(`${API_BASE}/api/v1/lineworks/sync/directory`, {
    method: "POST",
    headers: authHeaders(token),
  });
  if (!res.ok) throw new Error("Failed to sync LINE WORKS directory");
  return res.json();
}

export async function compareLineWorksDirectory(token: string): Promise<LineWorksDirectoryCompareResponse> {
  const res = await fetch(`${API_BASE}/api/v1/lineworks/sync/directory/compare`, {
    method: "POST",
    headers: authHeaders(token),
  });
  if (!res.ok) throw new Error("Failed to compare LINE WORKS directory");
  return res.json();
}

// ── Group ────────────────────────────────────────────────────
export type GroupDto = {
  id: number;
  name: string;
  description: string;
  leaderId: number | null;
  leaderName: string;
  memberIds: number[];
  parentGroupId: number | null;
  displayOrder?: number | null;
  color?: string | null;
  /** 휴가 승인 라인에서 제외할 그룹(예: 本部) 여부. */
  excludeFromApproval?: boolean | null;
  lineWorksOrgUnitId?: string | null;
  lineWorksExternalKey?: string | null;
};

export async function fetchGroups(token: string): Promise<GroupDto[]> {
  const res = await fetch(`${API_BASE}/api/v1/groups`, {
    headers: authRequestHeaders(token),
  });
  if (!res.ok) throw new Error("Failed to fetch groups");
  return res.json();
}

/** 해당 직원이 리더인 그룹 + 모든 하위 그룹의 memberIds를 합산 */
export function resolveLeaderMemberIds(groups: GroupDto[], employeeId: number): number[] | null {
  const myGroups = groups.filter((g) => g.leaderId === employeeId);
  if (myGroups.length === 0) return null;

  const allIds = new Set<number>();
  const queue = [...myGroups];
  const visited = new Set<number>();

  while (queue.length > 0) {
    const group = queue.shift()!;
    if (visited.has(group.id)) continue;
    visited.add(group.id);
    group.memberIds.forEach((id) => allIds.add(id));
    groups
      .filter((g) => g.parentGroupId === group.id)
      .forEach((child) => queue.push(child));
  }

  return Array.from(allIds);
}

export function isAutoApprovedLeave(
  employee: Pick<EmployeeDto, "id" | "position"> | null | undefined,
  groups: GroupDto[]
): boolean {
  if (!employee) return false;
  return ["代表取締役", "取締役", "専務", "常務", "本部長", "部長", "グループ長"].includes(normalizeApprovalLabel(employee.position))
    || groups.some((group) => group.leaderId === employee.id);
}

export function canViewAllLeaves(
  employee: Pick<EmployeeDto, "id" | "department" | "position"> | null | undefined,
  groups: GroupDto[]
): boolean {
  if (!employee) return false;
  return normalizeApprovalLabel(employee.position) === "代表取締役"
    || normalizeApprovalLabel(employee.department).startsWith("営業")
    || groups.some((group) => normalizeApprovalLabel(group.name).startsWith("営業")
      && (group.leaderId === employee.id || group.memberIds.includes(employee.id)));
}

/**
 * 신청자의 부서 그룹부터 상위 그룹으로 올라가며 승인자(각 그룹의 리더) ID 목록을 만든다.
 * 신청자 본인이 리더인 그룹은 건너뛰어 본인 승인을 방지한다.
 * 조직에서 승인자를 찾지 못한 경우에만 대표를 대체 승인자로 추가한다.
 */
export function resolveApprovalChain(
  employee: Pick<EmployeeDto, "id" | "department"> | null | undefined,
  groups: GroupDto[],
  employees: Pick<EmployeeDto, "id" | "position" | "status">[] = []
): number[] {
  if (!employee) return [];
  const chain: number[] = [];
  const visited = new Set<number>();
  const normalizedDepartment = normalizeApprovalLabel(employee.department);
  let group = groups.find((g) => normalizeApprovalLabel(g.name) === normalizedDepartment) ?? null;
  while (group && !visited.has(group.id)) {
    visited.add(group.id);
    // 승인 라인에서 제외된 그룹(예: 本部)은 리더를 건너뛰고 상위로 통과시킨다.
    const leaderId = group.excludeFromApproval ? null : group.leaderId;
    if (leaderId != null && leaderId !== employee.id && !chain.includes(leaderId)) {
      chain.push(leaderId);
    }
    const parentId = group.parentGroupId;
    group = parentId == null ? null : groups.find((g) => g.id === parentId) ?? null;
  }
  // 본인과 승인 제외 그룹을 건너뛴 뒤 승인자가 없을 때만 대표에게 보낸다.
  if (chain.length === 0) {
    const president = employees.find(
      (item) => normalizeApprovalLabel(item.position) === normalizeApprovalLabel("代表取締役")
        && normalizeApprovalLabel(item.status) === normalizeApprovalLabel("在籍")
    );
    if (president && president.id !== employee.id) {
      chain.push(president.id);
    }
  }
  return chain;
}

function normalizeApprovalLabel(value: string | null | undefined): string {
  return (value ?? "")
    .normalize("NFKC")
    .replace(/Part/gi, "パート")
    .replace(/\s+/g, "")
    .trim();
}

export function resolveApprovalLeaderId(
  employee: Pick<EmployeeDto, "id" | "department"> | null | undefined,
  groups: GroupDto[],
  employees: Pick<EmployeeDto, "id" | "position" | "status">[] = []
): number | null {
  return resolveApprovalChain(employee, groups, employees)[0] ?? null;
}

export function resolveUpperApprovalLeaderId(
  employee: Pick<EmployeeDto, "id" | "department"> | null | undefined,
  groups: GroupDto[],
  employees: Pick<EmployeeDto, "id" | "position" | "status">[] = []
): number | null {
  const chain = resolveApprovalChain(employee, groups, employees);
  if (chain.length < 2) return null;
  // 조직에서 수집한 승인자 중 최상위 승인자를 사용한다.
  return chain[chain.length - 1];
}

export async function createGroup(
  token: string,
  data: { name: string; description: string; leaderId: number | null; memberIds: number[]; parentGroupId?: number | null; color?: string | null; excludeFromApproval?: boolean | null }
): Promise<GroupDto> {
  const res = await fetch(`${API_BASE}/api/v1/groups`, {
    method: "POST",
    headers: authHeaders(token),
    body: JSON.stringify(data),
  });
  if (!res.ok) throw new Error("Failed to create group");
  return res.json();
}

export async function updateGroup(
  token: string,
  id: number,
  data: { name: string; description: string; leaderId: number | null; memberIds: number[]; parentGroupId?: number | null; color?: string | null; excludeFromApproval?: boolean | null }
): Promise<GroupDto> {
  const res = await fetch(`${API_BASE}/api/v1/groups/${id}`, {
    method: "PUT",
    headers: authHeaders(token),
    body: JSON.stringify(data),
  });
  if (!res.ok) {
    const json = await res.json().catch(() => ({}));
    throw new Error((json as { message?: string }).message ?? "Failed to update group");
  }
  return res.json();
}

export async function deleteGroup(token: string, id: number): Promise<void> {
  const res = await fetch(`${API_BASE}/api/v1/groups/${id}`, {
    method: "DELETE",
    headers: authHeaders(token),
  });
  if (!res.ok) throw new Error("Failed to delete group");
}

export async function moveGroup(token: string, id: number, parentGroupId: number | null, beforeGroupId: number | null): Promise<void> {
  const res = await fetch(`${API_BASE}/api/v1/groups/${id}/move`, {
    method: "PUT",
    headers: authHeaders(token),
    body: JSON.stringify({ parentGroupId, beforeGroupId }),
  });
  if (!res.ok) throw new Error("Failed to move group");
}

// ── Leave ────────────────────────────────────────────────────
export type LeaveDto = {
  id: number;
  employeeId: number;
  employeeName: string;
  department: string;
  leaveType: string;
  startDate: string;
  endDate: string;
  days: number;
  reason: string;
  rejectReason?: string | null;
  status: string;
  appliedAt: string;
};

function normalizeLeaveStatus(status: string) {
  if (status === "否認" || status === "却下") {
    return "拒否";
  }
  return status;
}

function normalizeLeave(leave: LeaveDto): LeaveDto {
  return {
    ...leave,
    status: normalizeLeaveStatus(leave.status),
  };
}

export async function fetchLeaves(params?: {
  status?: string;
  department?: string;
}, token?: string): Promise<LeaveDto[]> {
  const q = new URLSearchParams();
  if (params?.status)     q.set("status", params.status);
  if (params?.department) q.set("department", params.department);
  const res = await fetch(`${API_BASE}${withQuery("/api/v1/leaves", q)}`, {
    headers: authRequestHeaders(token),
  });
  if (!res.ok) throw new Error("Failed to fetch leaves");
  const leaves = (await res.json()) as LeaveDto[];
  return leaves.map(normalizeLeave);
}

// 신청자는 서버가 토큰에서 결정한다. employeeId 는 보내지 않는다.
export async function createLeave(
  token: string,
  data: { leaveType: string; startDate: string; endDate: string; days: number; reason: string }
): Promise<LeaveDto> {
  const res = await fetch(`${API_BASE}/api/v1/leaves`, {
    method: "POST",
    headers: authHeaders(token),
    body: JSON.stringify(data),
  });
  if (!res.ok) {
    let message = "Failed to create leave";
    try {
      const error = (await res.json()) as { message?: string };
      message = error.message || message;
    } catch {
      // Ignore JSON parse failures and fall back to the generic message.
    }
    throw new Error(message);
  }
  return normalizeLeave((await res.json()) as LeaveDto);
}

export async function updateLeaveStatus(
  token: string,
  id: number,
  status: string,
  rejectReason?: string
): Promise<LeaveDto> {
  const res = await fetch(`${API_BASE}/api/v1/leaves/${id}/status`, {
    method: "PATCH",
    headers: authHeaders(token),
    body: JSON.stringify({ status, rejectReason }),
  });
  if (!res.ok) throw new Error("Failed to update leave status");
  return normalizeLeave((await res.json()) as LeaveDto);
}

export async function calcLeaveDays(
  token: string,
  params: { leaveType: string; startDate: string; endDate: string }
): Promise<{ days: number }> {
  const q = new URLSearchParams(params);
  const res = await fetch(`${API_BASE}/api/v1/leaves/calc-days?${q}`, {
    headers: authRequestHeaders(token),
  });
  if (!res.ok) throw new Error("Failed to calculate leave days");
  return res.json();
}

export async function cancelLeave(token: string, id: number): Promise<void> {
  const res = await fetch(`${API_BASE}/api/v1/leaves/${id}`, {
    method: "DELETE",
    headers: authHeaders(token),
  });
  if (!res.ok) throw new Error("Failed to cancel leave");
}

// ── InternalAnnouncement ─────────────────────────────────────
export type AnnouncementDto = {
  id: number;
  title: string;
  content: string;
  author: string;
  pinned: boolean;
  createdAt: string;
};

export async function fetchAnnouncements(token: string): Promise<AnnouncementDto[]> {
  const res = await fetch(`${API_BASE}/api/v1/announcements`, {
    headers: authRequestHeaders(token),
  });
  if (!res.ok) throw new Error("Failed to fetch announcements");
  return res.json();
}

export async function createAnnouncement(
  token: string,
  data: { title: string; content: string; author: string; pinned: boolean }
): Promise<AnnouncementDto> {
  const res = await fetch(`${API_BASE}/api/v1/announcements`, {
    method: "POST",
    headers: authHeaders(token),
    body: JSON.stringify(data),
  });
  if (!res.ok) throw new Error("Failed to create announcement");
  return res.json();
}

export async function updateAnnouncement(
  token: string,
  id: number,
  data: { title: string; content: string; author: string; pinned: boolean }
): Promise<AnnouncementDto> {
  const res = await fetch(`${API_BASE}/api/v1/announcements/${id}`, {
    method: "PUT",
    headers: authHeaders(token),
    body: JSON.stringify(data),
  });
  if (!res.ok) throw new Error("Failed to update announcement");
  return res.json();
}

export async function deleteAnnouncement(token: string, id: number): Promise<void> {
  const res = await fetch(`${API_BASE}/api/v1/announcements/${id}`, {
    method: "DELETE",
    headers: authHeaders(token),
  });
  if (!res.ok) throw new Error("Failed to delete announcement");
}

// ── DeptNotice ───────────────────────────────────────────────
export type DeptNoticeDto = {
  id: number;
  department: string;
  title: string;
  content: string;
  author: string;
  createdAt: string;
};

export type PartnerCardDto = {
  id: number;
  imageSrc: string;
  linkUrl: string;
  sortOrder: number;
  createdAt: string;
  updatedAt: string;
};

export type ProductCardDto = {
  id: number;
  label: string;
  title: string;
  description: string;
  metric: string;
  accent: "orange" | "yellow" | "green" | "red";
  icon: string;
  sortOrder: number;
  createdAt: string;
  updatedAt: string;
};

export type ServiceCategoryDto = {
  id: number;
  slug: string;
  name: string;
  iconKey: string;
  sortOrder: number;
  createdAt: string;
  updatedAt: string;
};

export type MediaAsset = {
  name: string | null;
  url: string;
};

export type ServiceContentBlock = {
  type: "text" | "image" | "video" | "attachment";
  content: string | null;
  name: string | null;
  url: string | null;
};

export type ServiceItemDto = {
  id: number;
  category: string;
  title: string;
  summary: string | null;
  content: string;
  contentBlocks: ServiceContentBlock[];
  videoName: string | null;
  videoData: string | null;
  videoAssets: MediaAsset[];
  linkUrl: string | null;
  imageName: string | null;
  imageData: string | null;
  imageAssets: MediaAsset[];
  attachmentName: string | null;
  attachmentData: string | null;
  attachmentAssets: MediaAsset[];
  sortOrder: number;
  createdAt: string;
  updatedAt: string;
};

export async function fetchDeptNotices(token: string, department?: string): Promise<DeptNoticeDto[]> {
  const q = new URLSearchParams();
  if (department) q.set("department", department);
  const res = await fetch(`${API_BASE}${withQuery("/api/v1/dept-notices", q)}`, {
    headers: authRequestHeaders(token),
  });
  if (!res.ok) throw new Error("Failed to fetch dept notices");
  return res.json();
}

export async function createDeptNotice(
  token: string,
  data: { department: string; title: string; content: string; author: string }
): Promise<DeptNoticeDto> {
  const res = await fetch(`${API_BASE}/api/v1/dept-notices`, {
    method: "POST",
    headers: authHeaders(token),
    body: JSON.stringify(data),
  });
  if (!res.ok) throw new Error("Failed to create dept notice");
  return res.json();
}

export async function updateDeptNotice(
  token: string,
  id: number,
  data: { department: string; title: string; content: string; author: string }
): Promise<DeptNoticeDto> {
  const res = await fetch(`${API_BASE}/api/v1/dept-notices/${id}`, {
    method: "PUT",
    headers: authHeaders(token),
    body: JSON.stringify(data),
  });
  if (!res.ok) throw new Error("Failed to update dept notice");
  return res.json();
}

export async function deleteDeptNotice(token: string, id: number): Promise<void> {
  const res = await fetch(`${API_BASE}/api/v1/dept-notices/${id}`, {
    method: "DELETE",
    headers: authHeaders(token),
  });
  if (!res.ok) throw new Error("Failed to delete dept notice");
}

export async function fetchPartnerCards(): Promise<PartnerCardDto[]> {
  const res = await fetch(`${API_BASE}/api/v1/partner-cards`);
  if (!res.ok) throw new Error("Failed to fetch partner cards");
  return res.json();
}

export async function createPartnerCard(
  token: string,
  data: { imageSrc: string; linkUrl: string }
): Promise<PartnerCardDto> {
  const res = await fetch(`${API_BASE}/api/v1/partner-cards`, {
    method: "POST",
    headers: authHeaders(token),
    body: JSON.stringify(data),
  });
  if (!res.ok) throw new Error("Failed to create partner card");
  return res.json();
}

export async function updatePartnerCard(
  token: string,
  id: number,
  data: { imageSrc: string; linkUrl: string }
): Promise<PartnerCardDto> {
  const res = await fetch(`${API_BASE}/api/v1/partner-cards/${id}`, {
    method: "PUT",
    headers: authHeaders(token),
    body: JSON.stringify(data),
  });
  if (!res.ok) throw new Error("Failed to update partner card");
  return res.json();
}

export async function deletePartnerCard(token: string, id: number): Promise<void> {
  const res = await fetch(`${API_BASE}/api/v1/partner-cards/${id}`, {
    method: "DELETE",
    headers: authHeaders(token),
  });
  if (!res.ok) throw new Error("Failed to delete partner card");
}

export async function reorderPartnerCards(token: string, orderedIds: number[]): Promise<PartnerCardDto[]> {
  const res = await fetch(`${API_BASE}/api/v1/partner-cards/order`, {
    method: "PATCH",
    headers: authHeaders(token),
    body: JSON.stringify({ orderedIds }),
  });
  if (!res.ok) throw new Error("Failed to reorder partner cards");
  return res.json();
}

export async function fetchProductCards(): Promise<ProductCardDto[]> {
  const res = await fetch(`${API_BASE}/api/v1/product-cards`);
  if (!res.ok) throw new Error("Failed to fetch product cards");
  return res.json();
}

export async function createProductCard(
  token: string,
  data: {
    label: string;
    title: string;
    description: string;
    metric: string;
    accent: ProductCardDto["accent"];
    icon: string;
  }
): Promise<ProductCardDto> {
  const res = await fetch(`${API_BASE}/api/v1/product-cards`, {
    method: "POST",
    headers: authHeaders(token),
    body: JSON.stringify(data),
  });
  if (!res.ok) throw new Error("Failed to create product card");
  return res.json();
}

export async function updateProductCard(
  token: string,
  id: number,
  data: {
    label: string;
    title: string;
    description: string;
    metric: string;
    accent: ProductCardDto["accent"];
    icon: string;
  }
): Promise<ProductCardDto> {
  const res = await fetch(`${API_BASE}/api/v1/product-cards/${id}`, {
    method: "PUT",
    headers: authHeaders(token),
    body: JSON.stringify(data),
  });
  if (!res.ok) throw new Error("Failed to update product card");
  return res.json();
}

export async function deleteProductCard(token: string, id: number): Promise<void> {
  const res = await fetch(`${API_BASE}/api/v1/product-cards/${id}`, {
    method: "DELETE",
    headers: authHeaders(token),
  });
  if (!res.ok) throw new Error("Failed to delete product card");
}

export async function reorderProductCards(token: string, orderedIds: number[]): Promise<ProductCardDto[]> {
  const res = await fetch(`${API_BASE}/api/v1/product-cards/order`, {
    method: "PATCH",
    headers: authHeaders(token),
    body: JSON.stringify({ orderedIds }),
  });
  if (!res.ok) throw new Error("Failed to reorder product cards");
  return res.json();
}

export async function fetchServiceItems(category?: string): Promise<ServiceItemDto[]> {
  const q = new URLSearchParams();
  if (category) q.set("category", category);
  const res = await fetch(`${API_BASE}${withQuery("/api/v1/service-items", q)}`);
  if (!res.ok) throw new Error("Failed to fetch service items");
  return res.json();
}

export async function fetchServiceCategories(): Promise<ServiceCategoryDto[]> {
  const res = await fetch(`${API_BASE}/api/v1/service-categories`);
  if (!res.ok) throw new Error("Failed to fetch service categories");
  return res.json();
}

export async function createServiceCategory(
  token: string,
  data: { name: string; iconKey: string }
): Promise<ServiceCategoryDto> {
  const res = await fetch(`${API_BASE}/api/v1/service-categories`, {
    method: "POST",
    headers: authHeaders(token),
    body: JSON.stringify(data),
  });
  if (!res.ok) throw new Error("Failed to create service category");
  return res.json();
}

export async function updateServiceCategory(
  token: string,
  id: number,
  data: { name: string; iconKey: string }
): Promise<ServiceCategoryDto> {
  const res = await fetch(`${API_BASE}/api/v1/service-categories/${id}`, {
    method: "PUT",
    headers: authHeaders(token),
    body: JSON.stringify(data),
  });
  if (!res.ok) throw new Error("Failed to update service category");
  return res.json();
}

export async function deleteServiceCategory(token: string, id: number): Promise<void> {
  const res = await fetch(`${API_BASE}/api/v1/service-categories/${id}`, {
    method: "DELETE",
    headers: authHeaders(token),
  });
  if (!res.ok) throw new Error("Failed to delete service category");
}

export async function fetchServiceItemDetail(id: number): Promise<ServiceItemDto> {
  const res = await fetch(`${API_BASE}/api/v1/service-items/${id}`);
  if (!res.ok) throw new Error("Failed to fetch service item");
  return res.json();
}

export async function createServiceItem(
  token: string,
  data: {
    category: string;
    title: string;
    summary: string | null;
    content: string;
    contentBlocks: ServiceContentBlock[];
    videoName: string | null;
    videoData: string | null;
    videoAssets: MediaAsset[];
    linkUrl: string | null;
    imageName: string | null;
    imageData: string | null;
    imageAssets: MediaAsset[];
    attachmentName: string | null;
    attachmentData: string | null;
    attachmentAssets: MediaAsset[];
  }
): Promise<ServiceItemDto> {
  const res = await fetch(`${API_BASE}/api/v1/service-items`, {
    method: "POST",
    headers: authHeaders(token),
    body: JSON.stringify(data),
  });
  if (!res.ok) throw new Error("Failed to create service item");
  return res.json();
}

export async function updateServiceItem(
  token: string,
  id: number,
  data: {
    category: string;
    title: string;
    summary: string | null;
    content: string;
    contentBlocks: ServiceContentBlock[];
    videoName: string | null;
    videoData: string | null;
    videoAssets: MediaAsset[];
    linkUrl: string | null;
    imageName: string | null;
    imageData: string | null;
    imageAssets: MediaAsset[];
    attachmentName: string | null;
    attachmentData: string | null;
    attachmentAssets: MediaAsset[];
  }
): Promise<ServiceItemDto> {
  const res = await fetch(`${API_BASE}/api/v1/service-items/${id}`, {
    method: "PUT",
    headers: authHeaders(token),
    body: JSON.stringify(data),
  });
  if (!res.ok) throw new Error("Failed to update service item");
  return res.json();
}

export async function deleteServiceItem(token: string, id: number): Promise<void> {
  const res = await fetch(`${API_BASE}/api/v1/service-items/${id}`, {
    method: "DELETE",
    headers: authHeaders(token),
  });
  if (!res.ok) throw new Error("Failed to delete service item");
}

export async function reorderServiceItems(token: string, orderedIds: number[]): Promise<ServiceItemDto[]> {
  const res = await fetch(`${API_BASE}/api/v1/service-items/order`, {
    method: "PATCH",
    headers: authHeaders(token),
    body: JSON.stringify({ orderedIds }),
  });
  if (!res.ok) throw new Error("Failed to reorder service items");
  return res.json();
}
