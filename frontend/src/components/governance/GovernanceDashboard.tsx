import React, { useState, useEffect, useCallback } from 'react';
import {
  ShieldCheck,
  Gauge,
  RotateCw,
  Pause,
  Play,
  CheckCircle2,
  XCircle,
  Clock,
  RefreshCw,
  Lock,
  AlertTriangle,
  Plus,
} from 'lucide-react';
import {
  GovernanceApprovalDto,
  QuotaTier,
  ReplayCycleResultDto,
  ReplaySchedulerStatusDto,
  TenantQuotaPolicyDto,
} from '../../types/governance';
import {
  approveGovernanceRequest,
  fetchGovernanceApprovals,
  fetchReplaySchedulerStatus,
  fetchTenantQuotas,
  pauseReplayScheduler,
  rejectGovernanceRequest,
  resumeReplayScheduler,
  triggerReplayCycleNow,
  upsertTenantQuota,
} from '../../services/governanceApi';
import { useAuth } from '../../context/AuthContext';

interface GovernanceDashboardProps {
  lastEventTimestamp?: string;
}

const TIER_DEFAULTS: Record<QuotaTier, { sustained: number; burst: number }> = {
  STANDARD: { sustained: 100, burst: 200 },
  GROWTH: { sustained: 1000, burst: 2000 },
  ENTERPRISE: { sustained: 5000, burst: 10000 },
  CUSTOM: { sustained: 250, burst: 500 },
};

export const GovernanceDashboard: React.FC<GovernanceDashboardProps> = ({
  lastEventTimestamp,
}) => {
  const { profile, hasRole } = useAuth();
  const isAdmin = hasRole('ROLE_ADMIN');

  // Approvals state
  const [approvals, setApprovals] = useState<GovernanceApprovalDto[]>([]);
  const [approvalStatusFilter, setApprovalStatusFilter] = useState<string>('PENDING_APPROVAL');
  const [decisionReason, setDecisionReason] = useState<Record<string, string>>({});
  const [approvalFeedback, setApprovalFeedback] = useState<string | null>(null);

  // Tenant quotas state
  const [quotas, setQuotas] = useState<TenantQuotaPolicyDto[]>([]);
  const [tenantIdInput, setTenantIdInput] = useState('tenant-institutional-1');
  const [tierInput, setTierInput] = useState<QuotaTier>('ENTERPRISE');
  const [sustainedRateInput, setSustainedRateInput] = useState<number>(5000);
  const [burstCapacityInput, setBurstCapacityInput] = useState<number>(10000);
  const [descriptionInput, setDescriptionInput] = useState('Enterprise institutional SLA');
  const [quotaFeedback, setQuotaFeedback] = useState<string | null>(null);

  // Automated DLQ Replay Scheduler state
  const [schedulerStatus, setSchedulerStatus] = useState<ReplaySchedulerStatusDto | null>(null);
  const [pauseReasonInput, setPauseReasonInput] = useState('Manual operational maintenance window');
  const [lastCycleResult, setLastCycleResult] = useState<ReplayCycleResultDto | null>(null);

  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const loadGovernanceData = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [approvalsData, quotasData, schedulerData] = await Promise.all([
        fetchGovernanceApprovals(approvalStatusFilter || undefined),
        fetchTenantQuotas(),
        fetchReplaySchedulerStatus(),
      ]);
      setApprovals(approvalsData);
      setQuotas(quotasData);
      setSchedulerStatus(schedulerData);
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : 'Failed to load governance controls');
    } finally {
      setLoading(false);
    }
  }, [approvalStatusFilter]);

  useEffect(() => {
    loadGovernanceData();
  }, [loadGovernanceData, lastEventTimestamp]);

  const handleTierSelect = (tier: QuotaTier) => {
    setTierInput(tier);
    const preset = TIER_DEFAULTS[tier];
    setSustainedRateInput(preset.sustained);
    setBurstCapacityInput(preset.burst);
  };

  const handleUpsertQuota = async (e: React.FormEvent) => {
    e.preventDefault();
    setQuotaFeedback(null);
    setError(null);
    try {
      const saved = await upsertTenantQuota(tenantIdInput.trim(), {
        tier: tierInput,
        sustainedRate: sustainedRateInput,
        burstCapacity: burstCapacityInput,
        enabled: true,
        description: descriptionInput.trim() || undefined,
      });
      setQuotaFeedback(
        `Applied ${saved.tier} (${saved.sustainedRate} req/s, ${saved.burstCapacity} burst) to '${saved.tenantId}' live.`
      );
      await loadGovernanceData();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : 'Failed to update tenant quota');
    }
  };

  const handleApprove = async (approvalId: string) => {
    setApprovalFeedback(null);
    setError(null);
    try {
      const result = await approveGovernanceRequest(
        approvalId,
        decisionReason[approvalId] || 'Co-signed via Operator Console'
      );
      setApprovalFeedback(`Request ${approvalId.substring(0, 8)}... co-signed by ${result.approvedBy} (${result.status}).`);
      await loadGovernanceData();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : 'Approval action failed');
    }
  };

  const handleReject = async (approvalId: string) => {
    setApprovalFeedback(null);
    setError(null);
    try {
      const reason = decisionReason[approvalId]?.trim() || 'Rejected by independent administrator';
      const result = await rejectGovernanceRequest(approvalId, reason);
      setApprovalFeedback(`Request ${approvalId.substring(0, 8)}... marked ${result.status}.`);
      await loadGovernanceData();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : 'Rejection action failed');
    }
  };

  const handleTogglePause = async () => {
    setError(null);
    if (!schedulerStatus) return;
    try {
      const updated = schedulerStatus.paused
        ? await resumeReplayScheduler()
        : await pauseReplayScheduler(pauseReasonInput);
      setSchedulerStatus(updated);
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : 'Failed to toggle replay scheduler');
    }
  };

  const handleRunReplayCycleNow = async () => {
    setError(null);
    try {
      const res = await triggerReplayCycleNow();
      setLastCycleResult(res);
      await loadGovernanceData();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : 'Failed to execute replay cycle');
    }
  };

  return (
    <div className="space-y-6">
      {/* Header Banner */}
      <div className="flex flex-wrap items-center justify-between gap-4 bg-slate-900 border border-slate-800 rounded-xl p-4">
        <div className="flex items-center gap-3">
          <div className="p-2.5 rounded-xl bg-emerald-500/10 border border-emerald-500/30 text-emerald-400">
            <ShieldCheck className="w-5 h-5" />
          </div>
          <div>
            <h2 className="text-sm font-bold text-slate-100">
              Financial Governance, Tenant Quotas & Recovery Automation
            </h2>
            <p className="text-xs text-slate-400">
              Four-Eyes Dual-Control approvals, dynamic Redis token-bucket quotas, and automated backoff DLQ replay
            </p>
          </div>
        </div>

        <button
          onClick={loadGovernanceData}
          disabled={loading}
          className="flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-slate-800 hover:bg-slate-700 border border-slate-700 text-xs font-medium text-slate-200 transition-colors"
        >
          <RefreshCw className={`w-3.5 h-3.5 ${loading ? 'animate-spin' : ''}`} />
          Refresh State
        </button>
      </div>

      {error && (
        <div className="flex items-center gap-2 p-3 rounded-xl bg-rose-950/50 border border-rose-500/40 text-rose-300 text-xs">
          <AlertTriangle className="w-4 h-4 shrink-0" />
          <span>{error}</span>
        </div>
      )}

      {/* Panel 1: Automated Dead-Letter & Webhook Replay Scheduler */}
      <div className="bg-slate-900 border border-slate-800 rounded-xl p-5 space-y-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-2.5">
            <RotateCw className="w-4 h-4 text-sky-400" />
            <h3 className="text-sm font-bold text-slate-100">Automated DLQ & Webhook Replay Scheduler</h3>
            {schedulerStatus && (
              <span
                className={`text-[10px] font-bold px-2 py-0.5 rounded-full border ${
                  schedulerStatus.paused
                    ? 'bg-amber-500/15 text-amber-300 border-amber-500/40'
                    : schedulerStatus.enabled
                    ? 'bg-emerald-500/15 text-emerald-300 border-emerald-500/40'
                    : 'bg-slate-800 text-slate-400 border-slate-700'
                }`}
              >
                {schedulerStatus.paused ? 'PAUSED' : schedulerStatus.enabled ? 'ACTIVE' : 'DISABLED'}
              </span>
            )}
          </div>

          {isAdmin && schedulerStatus ? (
            <div className="flex flex-wrap items-center gap-2">
              {!schedulerStatus.paused && (
                <input
                  type="text"
                  value={pauseReasonInput}
                  onChange={(e) => setPauseReasonInput(e.target.value)}
                  placeholder="Pause reason..."
                  className="px-2.5 py-1 rounded-lg bg-slate-950 border border-slate-800 text-xs text-slate-200 w-56"
                />
              )}
              <button
                onClick={handleTogglePause}
                className={`flex items-center gap-1.5 px-3 py-1.5 rounded-lg text-xs font-semibold transition-colors ${
                  schedulerStatus.paused
                    ? 'bg-emerald-600 hover:bg-emerald-500 text-white'
                    : 'bg-amber-600/20 hover:bg-amber-600/30 border border-amber-500/40 text-amber-300'
                }`}
              >
                {schedulerStatus.paused ? (
                  <>
                    <Play className="w-3.5 h-3.5" />
                    Resume Scheduler
                  </>
                ) : (
                  <>
                    <Pause className="w-3.5 h-3.5" />
                    Pause Scheduler
                  </>
                )}
              </button>

              <button
                onClick={handleRunReplayCycleNow}
                className="flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-sky-600 hover:bg-sky-500 text-white text-xs font-semibold transition-colors"
              >
                <RotateCw className="w-3.5 h-3.5" />
                Run Cycle Now
              </button>
            </div>
          ) : (
            <span className="flex items-center gap-1 text-[11px] text-slate-500">
              <Lock className="w-3 h-3" />
              ROLE_ADMIN required to control scheduler
            </span>
          )}
        </div>

        {schedulerStatus && (
          <div className="grid grid-cols-2 md:grid-cols-5 gap-3">
            <div className="p-3 rounded-lg bg-slate-950 border border-slate-800">
              <div className="text-[10px] text-slate-500 uppercase">Leader Coordination</div>
              <div className="text-xs font-bold text-slate-200 mt-1">
                {schedulerStatus.isClusterLeader ? 'Cluster Leader' : 'Standby Node'}
              </div>
            </div>
            <div className="p-3 rounded-lg bg-slate-950 border border-slate-800">
              <div className="text-[10px] text-slate-500 uppercase">Eligible DLQ Outbox</div>
              <div className="text-sm font-mono font-bold text-amber-300 mt-1">
                {schedulerStatus.eligibleDeadLetterOutboxCount}
              </div>
            </div>
            <div className="p-3 rounded-lg bg-slate-950 border border-slate-800">
              <div className="text-[10px] text-slate-500 uppercase">Eligible Failed Webhooks</div>
              <div className="text-sm font-mono font-bold text-amber-300 mt-1">
                {schedulerStatus.eligibleFailedWebhookCount}
              </div>
            </div>
            <div className="p-3 rounded-lg bg-slate-950 border border-slate-800">
              <div className="text-[10px] text-slate-500 uppercase">Total Auto-Replayed</div>
              <div className="text-sm font-mono font-bold text-emerald-400 mt-1">
                {schedulerStatus.totalAutoReplayed}
              </div>
            </div>
            <div className="p-3 rounded-lg bg-slate-950 border border-slate-800">
              <div className="text-[10px] text-slate-500 uppercase">Backoff Policy</div>
              <div className="text-xs font-mono text-slate-300 mt-1">
                {schedulerStatus.baseBackoffMs}ms - {schedulerStatus.maxBackoffMs}ms ({schedulerStatus.maxAttempts}x)
              </div>
            </div>
          </div>
        )}

        {lastCycleResult && (
          <div className="p-2.5 rounded-lg bg-sky-950/30 border border-sky-500/30 text-xs text-sky-200 font-mono">
            Last Manual Cycle: outboxReplayed={lastCycleResult.outboxReplayed}, webhookReplayed={lastCycleResult.webhookReplayed}, exhausted={lastCycleResult.exhaustedCount}
            {lastCycleResult.deferredReason ? ` (Deferred: ${lastCycleResult.deferredReason})` : ''}
          </div>
        )}
      </div>

      {/* Panel 2: Four-Eyes Pending Approvals Queue */}
      <div className="bg-slate-900 border border-slate-800 rounded-xl p-5 space-y-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-2">
            <ShieldCheck className="w-4 h-4 text-amber-400" />
            <h3 className="text-sm font-bold text-slate-100">Four-Eyes Dual-Control Approvals</h3>
          </div>

          <div className="flex flex-wrap gap-1.5">
            {['PENDING_APPROVAL', 'EXECUTED', 'REJECTED', 'EXPIRED', ''].map((st) => (
              <button
                key={st || 'ALL'}
                onClick={() => setApprovalStatusFilter(st)}
                className={`px-2.5 py-1 rounded-lg text-[11px] font-semibold border transition-colors ${
                  approvalStatusFilter === st
                    ? 'bg-primary-500/20 border-primary-500 text-primary-300'
                    : 'bg-slate-950 border-slate-800 text-slate-400 hover:text-slate-200'
                }`}
              >
                {st || 'ALL'}
              </button>
            ))}
          </div>
        </div>

        {approvalFeedback && (
          <div className="p-2.5 rounded-lg bg-emerald-950/40 border border-emerald-500/40 text-emerald-300 text-xs">
            {approvalFeedback}
          </div>
        )}

        {approvals.length === 0 ? (
          <div className="p-6 text-center text-xs text-slate-500 border border-dashed border-slate-800 rounded-xl">
            No governance approval requests match filter "{approvalStatusFilter || 'ALL'}".
          </div>
        ) : (
          <div className="space-y-3">
            {approvals.map((item) => {
              const isSelfRequest =
                profile?.principalId?.toLowerCase() === item.requestedBy.toLowerCase();
              const isPending = item.status === 'PENDING_APPROVAL';

              return (
                <div
                  key={item.approvalId}
                  className="p-4 rounded-xl bg-slate-950 border border-slate-800 space-y-3"
                >
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <div className="flex items-center gap-2">
                      <span className="text-xs font-mono font-bold text-amber-300">
                        {item.actionType}
                      </span>
                      <span className="text-[11px] font-mono text-slate-400">
                        Target: {item.targetId}
                      </span>
                    </div>

                    <span
                      className={`text-[10px] font-bold px-2 py-0.5 rounded-full border ${
                        item.status === 'PENDING_APPROVAL'
                          ? 'bg-amber-500/20 text-amber-300 border-amber-500/40'
                          : item.status === 'EXECUTED'
                          ? 'bg-emerald-500/20 text-emerald-300 border-emerald-500/40'
                          : item.status === 'REJECTED' || item.status === 'FAILED'
                          ? 'bg-rose-500/20 text-rose-300 border-rose-500/40'
                          : 'bg-slate-800 text-slate-400 border-slate-700'
                      }`}
                    >
                      {item.status}
                    </span>
                  </div>

                  <div className="text-xs text-slate-300">
                    <span className="text-slate-500">Justification:</span> {item.justification}
                  </div>

                  <div className="flex flex-wrap items-center gap-4 text-[11px] text-slate-400 font-mono">
                    <span>Initiator: <strong className="text-slate-200">{item.requestedBy}</strong></span>
                    {item.approvedBy && (
                      <span>Co-Signer: <strong className="text-emerald-300">{item.approvedBy}</strong></span>
                    )}
                    <span className="flex items-center gap-1">
                      <Clock className="w-3 h-3" />
                      SLA Expiry: {new Date(item.expiresAt).toLocaleString()}
                    </span>
                  </div>

                  {isPending && (
                    <div className="flex flex-wrap items-center justify-between gap-2 pt-2 border-t border-slate-800/80">
                      <input
                        type="text"
                        value={decisionReason[item.approvalId] || ''}
                        onChange={(e) =>
                          setDecisionReason((prev) => ({
                            ...prev,
                            [item.approvalId]: e.target.value,
                          }))
                        }
                        placeholder="Decision note / compliance rationale..."
                        className="flex-1 min-w-[200px] px-2.5 py-1.5 rounded-lg bg-slate-900 border border-slate-800 text-xs text-slate-200"
                      />

                      {!isAdmin ? (
                        <span className="flex items-center gap-1 text-[11px] text-slate-500">
                          <Lock className="w-3 h-3" />
                          ROLE_ADMIN required
                        </span>
                      ) : isSelfRequest ? (
                        <span className="flex items-center gap-1.5 text-[11px] text-amber-400 bg-amber-500/10 border border-amber-500/30 px-2.5 py-1 rounded-lg">
                          <Lock className="w-3 h-3" />
                          Awaiting distinct second ROLE_ADMIN (self-approval blocked)
                        </span>
                      ) : (
                        <div className="flex items-center gap-2">
                          <button
                            onClick={() => handleApprove(item.approvalId)}
                            className="flex items-center gap-1 px-3 py-1.5 rounded-lg bg-emerald-600 hover:bg-emerald-500 text-white text-xs font-semibold transition-colors"
                          >
                            <CheckCircle2 className="w-3.5 h-3.5" />
                            Approve & Execute
                          </button>
                          <button
                            onClick={() => handleReject(item.approvalId)}
                            className="flex items-center gap-1 px-3 py-1.5 rounded-lg bg-rose-600/20 hover:bg-rose-600/30 border border-rose-500/40 text-rose-300 text-xs font-semibold transition-colors"
                          >
                            <XCircle className="w-3.5 h-3.5" />
                            Reject
                          </button>
                        </div>
                      )}
                    </div>
                  )}
                </div>
              );
            })}
          </div>
        )}
      </div>

      {/* Panel 3: Dynamic Multi-Tier Tenant Quotas */}
      <div className="bg-slate-900 border border-slate-800 rounded-xl p-5 space-y-4">
        <div className="flex items-center gap-2">
          <Gauge className="w-4 h-4 text-primary-400" />
          <h3 className="text-sm font-bold text-slate-100">Dynamic Multi-Tier Tenant Quotas</h3>
        </div>

        {quotaFeedback && (
          <div className="p-2.5 rounded-lg bg-emerald-950/40 border border-emerald-500/40 text-emerald-300 text-xs">
            {quotaFeedback}
          </div>
        )}

        {isAdmin && (
          <form onSubmit={handleUpsertQuota} className="grid grid-cols-1 md:grid-cols-6 gap-3 p-3.5 rounded-xl bg-slate-950 border border-slate-800">
            <div className="md:col-span-2">
              <label className="block text-[10px] text-slate-400 mb-1">Tenant ID</label>
              <input
                type="text"
                required
                value={tenantIdInput}
                onChange={(e) => setTenantIdInput(e.target.value)}
                className="w-full px-2.5 py-1.5 rounded-lg bg-slate-900 border border-slate-800 text-xs font-mono text-slate-100"
              />
            </div>
            <div>
              <label className="block text-[10px] text-slate-400 mb-1">Quota Tier</label>
              <select
                value={tierInput}
                onChange={(e) => handleTierSelect(e.target.value as QuotaTier)}
                className="w-full px-2.5 py-1.5 rounded-lg bg-slate-900 border border-slate-800 text-xs text-slate-100"
              >
                <option value="STANDARD">STANDARD</option>
                <option value="GROWTH">GROWTH</option>
                <option value="ENTERPRISE">ENTERPRISE</option>
                <option value="CUSTOM">CUSTOM</option>
              </select>
            </div>
            <div>
              <label className="block text-[10px] text-slate-400 mb-1">Sustained (req/s)</label>
              <input
                type="number"
                min={1}
                value={sustainedRateInput}
                onChange={(e) => setSustainedRateInput(Number(e.target.value))}
                className="w-full px-2.5 py-1.5 rounded-lg bg-slate-900 border border-slate-800 text-xs font-mono text-slate-100"
              />
            </div>
            <div>
              <label className="block text-[10px] text-slate-400 mb-1">Burst Capacity</label>
              <input
                type="number"
                min={1}
                value={burstCapacityInput}
                onChange={(e) => setBurstCapacityInput(Number(e.target.value))}
                className="w-full px-2.5 py-1.5 rounded-lg bg-slate-900 border border-slate-800 text-xs font-mono text-slate-100"
              />
            </div>
            <div className="flex items-end">
              <button
                type="submit"
                className="w-full flex items-center justify-center gap-1.5 px-3 py-1.5 rounded-lg bg-primary-600 hover:bg-primary-500 text-white text-xs font-semibold transition-colors"
              >
                <Plus className="w-3.5 h-3.5" />
                Apply Quota
              </button>
            </div>
            <div className="md:col-span-6">
              <input
                type="text"
                value={descriptionInput}
                onChange={(e) => setDescriptionInput(e.target.value)}
                placeholder="Optional SLA description..."
                className="w-full px-2.5 py-1.5 rounded-lg bg-slate-900 border border-slate-800 text-xs text-slate-300"
              />
            </div>
          </form>
        )}

        <div className="overflow-x-auto border border-slate-800 rounded-xl">
          <table className="w-full text-left text-xs">
            <thead className="bg-slate-950 text-slate-400 uppercase text-[10px]">
              <tr>
                <th className="px-3 py-2.5">Tenant ID</th>
                <th className="px-3 py-2.5">Tier</th>
                <th className="px-3 py-2.5">Sustained Rate</th>
                <th className="px-3 py-2.5">Burst Capacity</th>
                <th className="px-3 py-2.5">Updated By</th>
                <th className="px-3 py-2.5">Updated At</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-800/70">
              {quotas.length === 0 ? (
                <tr>
                  <td colSpan={6} className="px-3 py-4 text-center text-slate-500">
                    No custom tenant overrides persisted yet (all tenants use default STANDARD tier).
                  </td>
                </tr>
              ) : (
                quotas.map((q) => (
                  <tr key={q.tenantId} className="hover:bg-slate-800/30">
                    <td className="px-3 py-2.5 font-mono text-slate-200">{q.tenantId}</td>
                    <td className="px-3 py-2.5">
                      <span className="px-2 py-0.5 rounded-full text-[10px] font-bold bg-primary-500/15 text-primary-300 border border-primary-500/30">
                        {q.tier}
                      </span>
                    </td>
                    <td className="px-3 py-2.5 font-mono text-slate-300">{q.sustainedRate} req/s</td>
                    <td className="px-3 py-2.5 font-mono text-emerald-300">{q.burstCapacity}</td>
                    <td className="px-3 py-2.5 font-mono text-slate-400">{q.updatedBy || 'system'}</td>
                    <td className="px-3 py-2.5 text-slate-400">
                      {q.updatedAt ? new Date(q.updatedAt).toLocaleString() : '—'}
                    </td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>
      </div>
    </div>
  );
};
