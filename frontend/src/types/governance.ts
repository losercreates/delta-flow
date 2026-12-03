export type QuotaTier = 'STANDARD' | 'GROWTH' | 'ENTERPRISE' | 'CUSTOM';

export type GovernanceActionType =
  | 'SAGA_FORCE_COMPENSATE'
  | 'SAGA_FORCE_RETRY'
  | 'RETENTION_PURGE'
  | 'TENANT_QUOTA_OVERRIDE';

export type ApprovalStatus =
  | 'PENDING_APPROVAL'
  | 'APPROVED'
  | 'EXECUTED'
  | 'REJECTED'
  | 'EXPIRED'
  | 'FAILED';

export interface TenantQuotaPolicyDto {
  tenantId: string;
  tier: QuotaTier | string;
  sustainedRate: number;
  burstCapacity: number;
  enabled: boolean;
  persisted: boolean;
  description: string | null;
  updatedBy: string | null;
  updatedAt: string | null;
}

export interface UpdateTenantQuotaRequest {
  tier: QuotaTier;
  sustainedRate?: number | null;
  burstCapacity?: number | null;
  enabled?: boolean;
  description?: string;
}

export interface GovernanceApprovalDto {
  approvalId: string;
  actionType: GovernanceActionType | string;
  targetId: string;
  payloadJson: string;
  justification: string;
  requestedBy: string;
  approvedBy: string | null;
  status: ApprovalStatus | string;
  decisionReason: string | null;
  resultSummary: string | null;
  createdAt: string;
  expiresAt: string;
  decidedAt: string | null;
}

export interface PendingApprovalSubmissionDto {
  pendingApproval: true;
  approvalId: string;
  actionType: GovernanceActionType | string;
  targetId: string;
  status: ApprovalStatus | string;
  requestedBy: string;
  expiresAt: string;
  message: string;
}

export interface ReplaySchedulerStatusDto {
  schedulerId: string;
  enabled: boolean;
  paused: boolean;
  isClusterLeader: boolean;
  pausedBy: string | null;
  pauseReason: string | null;
  pausedAt: string | null;
  maxAttempts: number;
  baseBackoffMs: number;
  maxBackoffMs: number;
  eligibleDeadLetterOutboxCount: number;
  eligibleFailedWebhookCount: number;
  totalAutoReplayed: number;
  totalExhausted: number;
  lastRunAt: string | null;
}

export interface ReplayCycleResultDto {
  outboxReplayed: number;
  webhookReplayed: number;
  exhaustedCount: number;
  deferredReason: string | null;
  executedAt: string;
}

export function isPendingApprovalSubmission(
  value: unknown
): value is PendingApprovalSubmissionDto {
  return (
    typeof value === 'object' &&
    value !== null &&
    'pendingApproval' in value &&
    (value as PendingApprovalSubmissionDto).pendingApproval === true
  );
}
