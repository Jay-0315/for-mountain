"use client";

import { useRouter, useSearchParams } from "next/navigation";
import { Suspense, useState, useEffect, useCallback } from "react";
import {
  calcLeaveDays,
  canViewAllLeaves,
  isAutoApprovedLeave,
  cancelLeave,
  createLeave,
  fetchEmployees,
  fetchGroups,
  fetchLeaves,
  resolveApprovalLeaderId,
  resolveUpperApprovalLeaderId,
  type EmployeeDto,
  type GroupDto,
  type LeaveDto,
  updateLeaveStatus,
} from "@/lib/api";
import CommonModal from "./components/CommonModal";
import { calcLeavePools, formatDateDisplay, type LeavePool } from "@/lib/leaveUtils";
import { getSessionPayload } from "@/lib/session";

const STATUS_COLOR: Record<string, string> = {
  待機中: "bg-yellow-100 text-yellow-700",
  上位承認待ち: "bg-sky-100 text-sky-700",
  承認:   "bg-green-100 text-green-700",
  拒否:   "bg-red-100 text-red-600",
};

const LEAVE_TYPES = [
  "有給",
  "午前給(有給)",
  "午後給(有給)",
  "代休",
  "慶弔休暇",
  "病気休暇",
  "特別休暇",
  "夏季休暇",
  "年末年始休暇",
  "福利厚生休暇",
  "法定休暇(有給外)",
  "その他",
] as const;
type LeaveType = "" | (typeof LEAVE_TYPES)[number];
type FilterStatus = "すべて" | "待機中" | "上位承認待ち" | "承認" | "拒否";
type ScopeFilter = "全て" | "自分の申請" | "承認対象";
type PageView = "list" | "apply";
const CANCELLABLE_STATUS: LeaveDto["status"] = "待機中";

function isHalfDayLeave(leaveType: string) {
  return leaveType === "午前給(有給)" || leaveType === "午後給(有給)";
}

function formatLeaveDays(days: number): string {
  return Number.isInteger(days) ? String(days) : days.toFixed(1);
}

function getTodayDateString() {
  const now = new Date();
  const year = now.getFullYear();
  const month = `${now.getMonth() + 1}`.padStart(2, "0");
  const day = `${now.getDate()}`.padStart(2, "0");
  return `${year}-${month}-${day}`;
}

function LeaveBalanceSummary({ pools }: { pools: LeavePool[] }) {
  if (pools.length === 0) return null;

  return (
    <div className="space-y-3">
      {pools.map((pool, index) => {
        const totalDays = pool.remainingDays + pool.usedDays;

        return (
          <div
            key={`${pool.expiryDate.toISOString()}-${index}`}
            className="rounded-2xl border border-orange-200 bg-orange-50 p-4 shadow-sm"
          >
            <p className="text-base font-bold text-orange-500">
              {formatDateDisplay(pool.expiryDate)}までに {formatLeaveDays(pool.remainingDays)}日 消化が必要です！
            </p>
            <p className="mt-2 text-sm font-semibold text-orange-500">
              残: {formatLeaveDays(pool.remainingDays)}日/{formatLeaveDays(totalDays)}日
            </p>
          </div>
        );
      })}
    </div>
  );
}

function ApplyForm({
  employee,
  employees,
  groups,
  myPools,
  onDone,
  onCancel,
  initialStartDate,
  initialEndDate,
}: {
  employee: EmployeeDto | null;
  employees: EmployeeDto[];
  groups: GroupDto[];
  myPools: LeavePool[];
  onDone: () => void;
  onCancel: () => void;
  initialStartDate?: string;
  initialEndDate?: string;
}) {
  const [token, setToken]           = useState("");
  const [leaveType, setLeaveType]   = useState<LeaveType>("");
  const [startDate, setStartDate]   = useState(initialStartDate ?? "");
  const [endDate, setEndDate]       = useState(initialEndDate ?? initialStartDate ?? "");
  const [reason, setReason]         = useState("");
  const [loading, setLoading]       = useState(false);
  const [error, setError]           = useState("");
  const [today, setToday]           = useState("");
  const [days, setDays]             = useState(0);

  useEffect(() => {
    setToken(sessionStorage.getItem("admin_token") ?? "");
    setToday(getTodayDateString());
  }, []);

  useEffect(() => {
    if (isHalfDayLeave(leaveType) && startDate) {
      setEndDate(startDate);
    }
  }, [leaveType, startDate]);

  useEffect(() => {
    if (!leaveType || !startDate || !endDate || !token) {
      setDays(0);
      return;
    }

    const timer = setTimeout(async () => {
      try {
        const actualEndDate = isHalfDayLeave(leaveType) ? startDate : endDate;
        const data = await calcLeaveDays(token, { leaveType, startDate, endDate: actualEndDate });
        setDays(data.days ?? 0);
      } catch {
        setDays(0);
      }
    }, 400);

    return () => clearTimeout(timer);
  }, [leaveType, startDate, endDate, token]);

  const employeeById = new Map(employees.map((item) => [item.id, item]));
  const autoApproved = isAutoApprovedLeave(employee, groups);
  const firstApproverId = autoApproved ? null : resolveApprovalLeaderId(employee, groups, employees);
  const upperApproverId = autoApproved ? null : resolveUpperApprovalLeaderId(employee, groups, employees);
  const firstApprover = firstApproverId != null ? employeeById.get(firstApproverId) ?? null : null;
  const upperApprover = upperApproverId != null ? employeeById.get(upperApproverId) ?? null : null;
  const approvers = [
    { label: "承認者", employee: firstApprover },
    { label: "上位承認者", employee: upperApprover },
  ];

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError("");
    if (!employee) { setError("現在のログイン情報に紐づく社員情報がありません。"); return; }
    if (!leaveType) { setError("休暇種類を選択してください。"); return; }
    const actualEndDate = isHalfDayLeave(leaveType) ? startDate : endDate;
    if (today && startDate < today) { setError("開始日は本日以降を選択してください。"); return; }
    if (actualEndDate < startDate) { setError("終了日は開始日以降にしてください。"); return; }
    if (!reason.trim()) { setError("申請理由を入力してください。"); return; }

    setLoading(true);
    try {
      await createLeave(token, {
        leaveType,
        startDate,
        endDate: actualEndDate,
        days,
        reason,
      });
      onDone();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "申請に失敗しました。");
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className="max-w-2xl space-y-6">
      <div className="flex items-center gap-3">
        <button onClick={onCancel} className="p-1.5 text-slate-400 hover:text-slate-900">
          <svg className="w-5 h-5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
            <path strokeLinecap="round" strokeLinejoin="round" strokeWidth={2} d="M15 19l-7-7 7-7" />
          </svg>
        </button>
        <h2 className="text-base font-semibold text-slate-900">休暇申請</h2>
      </div>

      <form onSubmit={handleSubmit} className="bg-white rounded-2xl border border-slate-100 shadow-sm p-6 space-y-5">
        <div>
          <label className="block text-sm font-medium text-slate-700 mb-2">承認者</label>
          {autoApproved ? (
            <div className="rounded-xl border border-emerald-200 bg-emerald-50 px-4 py-2.5 text-sm text-emerald-700">
              グループ長以上の申請は、承認者不要で即時承認されます。
            </div>
          ) : (
            <div className="divide-y divide-slate-100 overflow-hidden rounded-xl border border-slate-200 bg-slate-50">
              {approvers.map(({ label, employee: approver }) => (
                <div key={label} className="flex items-center gap-3 px-3 py-2.5">
                  <span className="shrink-0 rounded-md bg-white px-2 py-0.5 text-[11px] font-semibold text-slate-500 ring-1 ring-slate-200">
                    {label}
                  </span>
                  {approver ? (
                    <p className="min-w-0 truncate text-sm text-slate-900">
                      <span className="font-medium">{approver.name}</span>
                      <span className="ml-2 text-xs text-slate-400">{approver.department} / {approver.position}</span>
                    </p>
                  ) : (
                    <p className="text-sm text-slate-400">{label}が設定されていません</p>
                  )}
                </div>
              ))}
            </div>
          )}
        </div>

        <LeaveBalanceSummary pools={myPools} />

        <div>
          <label className="block text-sm font-medium text-slate-700 mb-1.5">休暇種類</label>
          <select
            value={leaveType}
            onChange={(e) => setLeaveType(e.target.value as LeaveType)}
            required
            className="w-full px-4 py-3 rounded-xl border border-slate-200 bg-white text-sm text-slate-900 focus:outline-none focus:ring-2 focus:ring-orange-400"
          >
            <option value="">選択ください</option>
            {LEAVE_TYPES.map((type) => (
              <option key={type} value={type}>
                {type}
              </option>
            ))}
          </select>
        </div>

        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 sm:gap-4">
          <div className="min-w-0">
            <label className="block text-sm font-medium text-slate-700 mb-1.5">開始日</label>
            <input type="date" value={startDate} min={today || undefined} required
              onChange={(e) => { setStartDate(e.target.value); if ((endDate && e.target.value > endDate) || isHalfDayLeave(leaveType)) setEndDate(e.target.value); }}
              className="block w-full min-w-0 max-w-full box-border px-4 py-3 rounded-xl border border-slate-200 text-slate-900 focus:outline-none focus:ring-2 focus:ring-orange-400 text-sm" />
          </div>
          <div className="min-w-0">
            <label className="block text-sm font-medium text-slate-700 mb-1.5">終了日</label>
            <input type="date" value={endDate} min={startDate || today || undefined} required disabled={isHalfDayLeave(leaveType)} onChange={(e) => setEndDate(e.target.value)}
              className="block w-full min-w-0 max-w-full box-border px-4 py-3 rounded-xl border border-slate-200 text-slate-900 focus:outline-none focus:ring-2 focus:ring-orange-400 text-sm" />
          </div>
        </div>

        {days > 0 && (
          <div className="flex items-center gap-2 px-4 py-2.5 bg-orange-50 rounded-xl">
            <svg className="w-4 h-4 text-orange-500" fill="none" stroke="currentColor" viewBox="0 0 24 24">
              <path strokeLinecap="round" strokeLinejoin="round" strokeWidth={2} d="M8 7V3m8 4V3m-9 8h10M5 21h14a2 2 0 002-2V7a2 2 0 00-2-2H5a2 2 0 00-2 2v12a2 2 0 002 2z" />
            </svg>
            <span className="text-sm font-semibold text-orange-700">{formatLeaveDays(days)}日間</span>
          </div>
        )}

        <div>
          <label className="block text-sm font-medium text-slate-700 mb-1.5">
            申請理由 <span className="text-rose-500 font-normal">(必須)</span>
          </label>
          <textarea value={reason} onChange={(e) => setReason(e.target.value)} rows={3} required
            placeholder="例：私用のため、体調不良のため"
            className="w-full px-4 py-3 rounded-xl border border-slate-200 text-slate-900 focus:outline-none focus:ring-2 focus:ring-orange-400 placeholder:text-slate-300 text-sm resize-none" />
        </div>

        {error && <p className="text-red-500 text-xs bg-red-50 px-3 py-2 rounded-lg">{error}</p>}

        <div className="flex gap-3 justify-end">
          <button type="button" onClick={onCancel}
            className="admin-btn-secondary px-5 py-2.5">
            キャンセル
          </button>
          <button type="submit" disabled={loading}
            className="admin-btn-primary px-5 py-2.5">
            {loading ? "申請中..." : "申請する"}
          </button>
        </div>
      </form>
    </div>
  );
}

function LeavePageContent() {
  const router = useRouter();
  const searchParams = useSearchParams();
  const [records, setRecords]           = useState<LeaveDto[]>([]);
  const [employees, setEmployees]       = useState<EmployeeDto[]>([]);
  const [groups, setGroups]             = useState<GroupDto[]>([]);
  const [loading, setLoading]           = useState(true);
  const [token, setToken]               = useState("");
  const [showModal, setShowModal]       = useState(false);
  const [selectedLeave, setSelectedLeave] = useState<LeaveDto | null>(null);
  const [modalAction, setModalAction]   = useState<"承認" | "拒否" | null>(null);
  const [rejectReason, setRejectReason] = useState("");

  useEffect(() => {
    const t = sessionStorage.getItem("admin_token") ?? "";
    setToken(t);
  }, []);
  const [filterStatus, setFilterStatus] = useState<FilterStatus>("すべて");
  const [scopeFilter, setScopeFilter]   = useState<ScopeFilter>("全て");
  const [view, setView]                 = useState<PageView>("list");
  const requestedView = searchParams?.get("view");
  const prefilledStartDate = searchParams?.get("startDate") ?? "";
  const prefilledEndDate = searchParams?.get("endDate") ?? prefilledStartDate;

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const token = sessionStorage.getItem("admin_token") ?? "";
      const [leaves, employees, groups] = await Promise.all([fetchLeaves(undefined, token), fetchEmployees(token), fetchGroups(token)]);
      setRecords(leaves);
      setEmployees(employees);
      setGroups(groups);
    } catch {
      setRecords([]);
      setGroups([]);
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => { load(); }, [load]);

  useEffect(() => {
    if (requestedView === "apply") {
      setView("apply");
    }
  }, [requestedView]);

  const currentEmployeeNumber = token ? getSessionPayload(token).sub : "";
  const currentEmployee = employees.find((employee) => {
    return employee.employeeNumber === currentEmployeeNumber;
  }) ?? null;

  const myPools = currentEmployee?.joinDate
    ? calcLeavePools(
        currentEmployee.joinDate,
        records.filter((record) => record.employeeId === currentEmployee.id && record.status === "承認"),
        new Date()
      )
    : [];

  const employeeById = new Map(employees.map((employee) => [employee.id, employee]));
  const canViewManagedLeave = (leave: LeaveDto) => {
    if (!currentEmployee) return false;
    const applicant = employeeById.get(leave.employeeId);
    return (
      resolveApprovalLeaderId(applicant, groups, employees) === currentEmployee.id
      || resolveUpperApprovalLeaderId(applicant, groups, employees) === currentEmployee.id
    );
  };

  const canApproveLeave = (leave: LeaveDto) => {
    // 각 단계의 지정 승인자만 승인/거부 가능 (ADMIN 역할이어도 우회 불가).
    if (!currentEmployee) return false;
    const applicant = employeeById.get(leave.employeeId);
    if (leave.status === "待機中") {
      return resolveApprovalLeaderId(applicant, groups, employees) === currentEmployee.id;
    }
    if (leave.status === "上位承認待ち") {
      return resolveUpperApprovalLeaderId(applicant, groups, employees) === currentEmployee.id;
    }
    return (
      resolveApprovalLeaderId(applicant, groups, employees) === currentEmployee.id
      || resolveUpperApprovalLeaderId(applicant, groups, employees) === currentEmployee.id
    );
  };

  // 전체 열람 권한과 승인 권한은 별도로 판정한다.
  const visibleRecords = records.filter((r) => canViewAllLeaves(currentEmployee, groups) || r.employeeId === currentEmployee?.id || canViewManagedLeave(r));

  const isOwnLeave = (leave: LeaveDto) =>
    currentEmployee != null && leave.employeeId === currentEmployee.id;

  const ownCount = visibleRecords.filter(isOwnLeave).length;
  const approvalCount = visibleRecords.filter((r) => !isOwnLeave(r) && canViewManagedLeave(r)).length;
  // 承認対象（自分以外の申請）が存在する場合のみ区分タブを表示する
  const hasApprovalScope = approvalCount > 0;

  const scopedRecords = visibleRecords.filter((r) => {
    if (scopeFilter === "自分の申請") return isOwnLeave(r);
    if (scopeFilter === "承認対象") return !isOwnLeave(r) && canViewManagedLeave(r);
    return true;
  });

  // 헤더 안내는 "내가 승인할 대기 건"만 카운트 (지정 승인자 기준)
  const pendingCount = visibleRecords.filter(
    (r) => (r.status === "待機中" || r.status === "上位承認待ち") && canApproveLeave(r)
  ).length;

  const handleStatusUpdate = async (id: number, status: LeaveDto["status"], rejectReason?: string) => {
    try {
      const updated = await updateLeaveStatus(token, id, status, rejectReason);
      setRecords((prev) => prev.map((r) => r.id === id ? updated : r));
      setTimeout(() => load(), 500);
    } catch { /* ignore */ }
  };

  const openRejectModal = (leave: LeaveDto) => {
    setSelectedLeave(leave);
    setModalAction("拒否");
    setRejectReason("");
    setShowModal(true);
  };

  const closeModal = () => {
    setShowModal(false);
    setSelectedLeave(null);
    setModalAction(null);
    setRejectReason("");
  };

  const handleCancelLeave = async (id: number) => {
    if (!confirm("この休暇申請を取り消しますか？")) return;
    try {
      await cancelLeave(token, id);
      setRecords((prev) => prev.filter((r) => r.id !== id));
    } catch (err: unknown) {
      alert(err instanceof Error ? err.message : "休暇の取消に失敗しました。");
    }
  };

  const filtered = scopedRecords.filter((r) => {
    if (filterStatus !== "すべて" && r.status !== filterStatus) return false;
    return true;
  });

  if (view === "apply") {
    return (
      <ApplyForm employee={currentEmployee}
        employees={employees}
        groups={groups}
        myPools={myPools}
        initialStartDate={prefilledStartDate}
        initialEndDate={prefilledEndDate}
        onDone={() => { setView("list"); load(); }}
        onCancel={() => setView("list")} />
    );
  }

  return (
    <div className="max-w-5xl space-y-5">
      <div className="rounded-2xl overflow-hidden border border-slate-100 bg-white shadow-sm">
        <div className="h-1 bg-gradient-to-r from-rose-400 to-red-300" />
        <div className="flex items-center justify-between gap-4 px-5 py-4">
          <div>
            <h2 className="text-lg font-bold text-slate-900">休暇管理</h2>
            {pendingCount > 0 ? (
              <p className="mt-0.5 text-xs font-medium text-rose-500">未承認の申請が {pendingCount} 件あります</p>
            ) : (
              <p className="mt-0.5 text-sm text-slate-500">休暇申請の承認・管理を行います。</p>
            )}
          </div>
          <button onClick={() => setView("apply")}
            className="admin-btn-primary inline-flex shrink-0 items-center justify-center gap-2 px-4 py-2">
            <svg className="w-4 h-4" fill="none" stroke="currentColor" viewBox="0 0 24 24">
              <path strokeLinecap="round" strokeLinejoin="round" strokeWidth={2} d="M12 4v16m8-8H4" />
            </svg>
            休暇申請
          </button>
        </div>
      </div>

      <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
        {(["待機中", "上位承認待ち", "承認", "拒否"] as const).map((status) => {
          const count = scopedRecords.filter((r) => r.status === status).length;
          const color =
            status === "待機中" ? "bg-orange-100" : status === "上位承認待ち" ? "bg-sky-100" : status === "承認" ? "bg-green-100" : "bg-red-100";
          const iconColor =
            status === "待機中" ? "text-orange-500" : status === "上位承認待ち" ? "text-sky-500" : status === "承認" ? "text-green-500" : "text-red-500";
          const isActive = filterStatus === status;
          return (
            <button
              key={status}
              type="button"
              onClick={() => setFilterStatus(isActive ? "すべて" : status)}
              aria-pressed={isActive}
              className={`rounded-2xl border bg-white p-4 text-left shadow-sm transition-all hover:shadow-md sm:p-5
                ${isActive ? "border-rose-300 ring-2 ring-rose-200" : "border-slate-100 hover:border-slate-200"}`}
            >
              <div className="flex items-start gap-3 sm:gap-4">
                <div className={`flex h-12 w-12 shrink-0 items-center justify-center rounded-xl ${color}`}>
                  <svg className={`h-6 w-6 ${iconColor}`} fill="none" stroke="currentColor" viewBox="0 0 24 24">
                    {status === "待機中" || status === "上位承認待ち" ? (
                      <path strokeLinecap="round" strokeLinejoin="round" strokeWidth={1.8} d="M12 8v4l3 3m6-3a9 9 0 11-18 0 9 9 0 0118 0z" />
                    ) : status === "承認" ? (
                      <path strokeLinecap="round" strokeLinejoin="round" strokeWidth={1.8} d="M9 12l2 2 4-4m5 2a9 9 0 11-18 0 9 9 0 0118 0z" />
                    ) : (
                      <path strokeLinecap="round" strokeLinejoin="round" strokeWidth={1.8} d="M12 8v4m0 4h.01M10.29 3.86l-7.5 13A1 1 0 003.66 18h16.68a1 1 0 00.87-1.14l-7.5-13a1 1 0 00-1.74 0z" />
                    )}
                  </svg>
                </div>
                <div className="min-w-0">
                  <p className="text-xs font-medium text-slate-500">{status}</p>
                  <p className="mt-1 text-2xl font-bold text-slate-900">{count}</p>
                </div>
              </div>
            </button>
          );
        })}
      </div>

      {hasApprovalScope && (
        <div className="inline-flex w-full rounded-xl border border-slate-200 bg-slate-50 p-1 sm:w-auto">
          {(["全て", "自分の申請", "承認対象"] as ScopeFilter[]).map((s) => {
            const scopeCount = s === "自分の申請" ? ownCount : s === "承認対象" ? approvalCount : visibleRecords.length;
            return (
              <button key={s} onClick={() => setScopeFilter(s)}
                className={`flex-1 whitespace-nowrap rounded-lg px-4 py-2 text-xs font-semibold transition-colors sm:flex-none
                  ${scopeFilter === s ? "bg-white text-rose-600 shadow-sm" : "text-slate-500 hover:text-slate-700"}`}>
                {s}
                <span className={`ml-1.5 ${scopeFilter === s ? "text-rose-400" : "text-slate-400"}`}>{scopeCount}</span>
              </button>
            );
          })}
        </div>
      )}

      <div className="flex flex-col sm:flex-row gap-3 items-start sm:items-center">
        <div className="flex gap-2 flex-wrap">
          {(["すべて", "待機中", "上位承認待ち", "承認", "拒否"] as FilterStatus[]).map((s) => (
            <button key={s} onClick={() => setFilterStatus(s)}
              className={`px-3.5 py-1.5 rounded-full text-xs font-semibold border transition-colors
                ${filterStatus === s ? "admin-pill-active" : "admin-pill"}`}>
              {s}
            </button>
          ))}
        </div>
      </div>

      <div className="space-y-3 sm:hidden">
        {filtered.length === 0 && !loading ? (
          <div className="rounded-2xl border border-slate-100 bg-white px-5 py-10 text-center text-sm text-slate-400 shadow-sm">
            該当する申請がありません。
          </div>
        ) : null}

        {filtered.map((req) => (
          <div
            key={req.id}
            onClick={() => router.push(`/admin/leave/detail?id=${req.id}`)}
            className="rounded-2xl border border-slate-100 bg-white p-4 shadow-sm"
          >
            <div className="flex items-start justify-between gap-3">
              <div className="min-w-0">
                <p className="truncate text-sm font-semibold text-slate-900">{req.employeeName}</p>
                <p className="mt-1 text-xs text-slate-400">{req.department}</p>
              </div>
              <span className={`shrink-0 rounded-full px-2.5 py-1 text-xs font-semibold ${STATUS_COLOR[req.status] ?? ""}`}>
                {req.status}
              </span>
            </div>

            <div className="mt-4 space-y-2 text-xs text-slate-600">
              <div className="flex items-center justify-between gap-3">
                <span className="text-slate-400">休暇種類</span>
                <span className="truncate text-right font-medium text-slate-700">{req.leaveType}</span>
              </div>
              <div className="flex items-center justify-between gap-3">
                <span className="text-slate-400">期間</span>
                <span className="text-right font-mono text-slate-700">
                  {req.startDate} {req.startDate !== req.endDate ? `〜 ${req.endDate}` : ""}
                </span>
              </div>
              <div className="flex items-center justify-between gap-3">
                <span className="text-slate-400">日数</span>
                <span className="font-medium text-slate-700">{req.days}日</span>
              </div>
              <div className="flex items-center justify-between gap-3">
                <span className="text-slate-400">申請日</span>
                <span className="font-mono text-slate-500">{req.appliedAt}</span>
              </div>
            </div>

            <div className="mt-4 border-t border-slate-100 pt-4">
              {canApproveLeave(req) ? (
                req.status === "待機中" || req.status === "上位承認待ち" ? (
                  <div className="flex gap-2">
                    <button
                      onClick={(event) => {
                        event.stopPropagation();
                        handleStatusUpdate(req.id, "承認");
                      }}
                      className="flex-1 rounded-lg border border-emerald-200 px-3 py-2 text-xs font-semibold text-emerald-600 transition-colors hover:bg-emerald-50"
                    >
                      承認
                    </button>
                    <button
                      onClick={(event) => {
                        event.stopPropagation();
                        openRejectModal(req);
                      }}
                      className="flex-1 rounded-lg border border-rose-200 px-3 py-2 text-xs font-semibold text-rose-600 transition-colors hover:bg-rose-50"
                    >
                      拒否
                    </button>
                  </div>
                ) : (
                  <button
                    onClick={(event) => {
                      event.stopPropagation();
                      if (!confirm("この休暇申請を待機中に戻しますか？")) return;
                      handleStatusUpdate(req.id, "待機中");
                    }}
                    className="w-full rounded-lg border border-slate-200 px-3 py-2 text-xs font-semibold text-slate-500 transition-colors hover:bg-slate-50"
                  >
                    待機中に戻す
                  </button>
                )
              ) : currentEmployee && req.employeeId === currentEmployee.id && req.status === CANCELLABLE_STATUS ? (
                <button
                  onClick={(event) => {
                    event.stopPropagation();
                    handleCancelLeave(req.id);
                  }}
                  className="w-full rounded-lg border border-slate-200 px-3 py-2 text-xs font-semibold text-slate-500 transition-colors hover:bg-slate-50"
                >
                  取消
                </button>
              ) : (
                <button
                  onClick={(event) => {
                    event.stopPropagation();
                    router.push(`/admin/leave/detail?id=${req.id}`);
                  }}
                  className="w-full rounded-lg border border-slate-200 px-3 py-2 text-xs font-semibold text-slate-500 transition-colors hover:bg-slate-50"
                >
                  詳細を見る
                </button>
              )}
            </div>
          </div>
        ))}
      </div>

      <div className="hidden overflow-hidden rounded-2xl border border-slate-100 bg-white shadow-sm sm:block">
        <div className="border-b border-rose-100 bg-gradient-to-r from-rose-50/60 to-white px-5 py-3">
          <p className="text-xs font-semibold text-rose-600">{filtered.length} 件</p>
        </div>
        {loading ? (
          <div className="p-12 text-center">
            <div className="w-6 h-6 border-2 border-orange-400 border-t-transparent rounded-full animate-spin mx-auto" />
          </div>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full text-sm">
              <thead>
                <tr className="border-b border-rose-100 bg-gradient-to-r from-rose-50/60 to-white">
                  <th className="px-5 py-3 text-left text-xs font-semibold text-rose-600">氏名</th>
                  <th className="px-5 py-3 text-left text-xs font-semibold text-rose-600 hidden sm:table-cell">部署</th>
                  <th className="px-5 py-3 text-left text-xs font-semibold text-rose-600">休暇種類</th>
                  <th className="px-5 py-3 text-left text-xs font-semibold text-rose-600 hidden md:table-cell">期間</th>
                  <th className="px-5 py-3 text-left text-xs font-semibold text-rose-600 hidden lg:table-cell">日数</th>
                  <th className="px-5 py-3 text-left text-xs font-semibold text-rose-600">状態</th>
                  <th className="hidden px-5 py-3 text-xs font-semibold text-rose-600 text-right sm:table-cell">操作</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-50">
                {filtered.map((req) => (
                  <tr
                    key={req.id}
                    onClick={() => router.push(`/admin/leave/detail?id=${req.id}`)}
                    className="cursor-pointer hover:bg-slate-50"
                  >
                    <td className="px-5 py-3.5">
                      <p className="text-slate-900 font-medium hover:text-orange-500">{req.employeeName}</p>
                      <p className="text-slate-400 text-xs mt-0.5 font-mono">{req.appliedAt}</p>
                    </td>
                    <td className="px-5 py-3.5 hidden sm:table-cell">
                      <span className="text-slate-500 text-xs">{req.department}</span>
                    </td>
                    <td className="px-5 py-3.5">
                      <span className="text-left text-slate-700 text-xs font-medium hover:text-orange-500">
                        {req.leaveType}
                      </span>
                    </td>
                    <td className="px-5 py-3.5 hidden md:table-cell">
                      <p className="text-slate-700 text-xs font-mono">{req.startDate}</p>
                      {req.startDate !== req.endDate && <p className="text-slate-400 text-xs font-mono">〜 {req.endDate}</p>}
                    </td>
                    <td className="px-5 py-3.5 hidden lg:table-cell">
                      <span className="text-slate-700 text-xs">{req.days}日</span>
                    </td>
                    <td className="px-5 py-3.5">
                      <span className={`text-xs px-2.5 py-1 rounded-full font-semibold ${STATUS_COLOR[req.status] ?? ""}`}>
                        {req.status}
                      </span>
                    </td>
                    <td className="hidden px-5 py-3.5 sm:table-cell">
                      {canApproveLeave(req) ? (
                        req.status === "待機中" || req.status === "上位承認待ち" ? (
                          <div className="flex items-center gap-2 justify-end">
                            <button onClick={(event) => {
                                event.stopPropagation();
                                handleStatusUpdate(req.id, "承認");
                              }}
                              className="rounded-lg border border-emerald-200 px-2 py-1 text-xs font-semibold text-emerald-500 transition-colors hover:bg-emerald-50 hover:text-emerald-600">
                              承認
                            </button>
                            <button onClick={(event) => {
                              event.stopPropagation();
                              openRejectModal(req);
                            }}
                              className="rounded-lg border border-rose-200 px-2 py-1 text-xs font-semibold text-rose-500 transition-colors hover:bg-rose-50 hover:text-rose-600">
                              拒否
                            </button>
                          </div>
                        ) : (
                          <div className="flex justify-end">
                            <button onClick={(event) => {
                              event.stopPropagation();
                              if (!confirm("この休暇申請を待機中に戻しますか？")) return;
                              handleStatusUpdate(req.id, "待機中");
                            }}
                              className="text-xs text-slate-400 hover:text-slate-600 px-2 py-1">
                              取消
                            </button>
                          </div>
                        )
                      ) : (
                        <div className="flex justify-end">
                          {currentEmployee && req.employeeId === currentEmployee.id && req.status === CANCELLABLE_STATUS ? (
                            <button
                              onClick={(event) => {
                                event.stopPropagation();
                                handleCancelLeave(req.id);
                              }}
                              className="text-xs text-slate-400 hover:text-slate-600 px-2 py-1"
                            >
                              取消
                            </button>
                          ) : (
                            <span className="px-2 py-1 text-xs text-slate-300">-</span>
                          )}
                        </div>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
            {filtered.length === 0 && (
              <p className="px-5 py-10 text-center text-sm text-slate-400">該当する申請がありません。</p>
            )}
          </div>
        )}
      </div>

      <CommonModal
        show={showModal}
        title="休暇申請の拒否"
        applicantName={selectedLeave?.employeeName ?? ""}
        applicationReason={selectedLeave?.reason ?? ""}
        action={modalAction}
        rejectReason={rejectReason}
        onRejectReasonChange={setRejectReason}
        onClose={closeModal}
        onConfirm={async () => {
          if (!selectedLeave || !modalAction) return;
          await handleStatusUpdate(selectedLeave.id, modalAction, rejectReason.trim());
          closeModal();
        }}
      />
    </div>
  );
}

export default function LeavePage() {
  return (
    <Suspense fallback={<div className="flex min-h-[360px] items-center justify-center"><div className="h-7 w-7 rounded-full border-2 border-orange-400 border-t-transparent animate-spin" /></div>}>
      <LeavePageContent />
    </Suspense>
  );
}
