import {
  GovernanceApprovalDto,
  ReplayCycleResultDto,
  ReplaySchedulerStatusDto,
  TenantQuotaPolicyDto,
  UpdateTenantQuotaRequest,
} from '../types/governance';
import { getAuthHeaders } from './authApi';

const BASE_URL = '/api/v1/governance';

async function parseError(response: Response, fallback: string): Promise<string> {
  let msg = `${fallback}: ${response.status} ${response.statusText}`;
  try {
    const body = await response.json();
    if (body?.message) {
      msg = body.message;
    }
  } catch {
    // ignore parse failures
  }
  return msg;
}

export async function fetchTenantQuotas(): Promise<TenantQuotaPolicyDto[]> {
  const response = await fetch(`${BASE_URL}/quotas`, {
    headers: { ...getAuthHeaders() },
  });
  if (!response.ok) {
    throw new Error(await parseError(response, 'Failed to load tenant quotas'));
  }
  return response.json();
}

export async function fetchEffectiveTenantQuota(tenantId: string): Promise<TenantQuotaPolicyDto> {
  const response = await fetch(`${BASE_URL}/quotas/${encodeURIComponent(tenantId)}`, {
    headers: { ...getAuthHeaders() },
  });
  if (!response.ok) {
    throw new Error(await parseError(response, 'Failed to fetch tenant quota'));
  }
  return response.json();
}

export async function upsertTenantQuota(
  tenantId: string,
  request: UpdateTenantQuotaRequest
): Promise<TenantQuotaPolicyDto> {
  const response = await fetch(`${BASE_URL}/quotas/${encodeURIComponent(tenantId)}`, {
    method: 'PUT',
    headers: {
      'Content-Type': 'application/json',
      ...getAuthHeaders(),
    },
    body: JSON.stringify(request),
  });
  if (!response.ok) {
    throw new Error(await parseError(response, 'Failed to update tenant quota'));
  }
  return response.json();
}

export async function fetchGovernanceApprovals(status?: string): Promise<GovernanceApprovalDto[]> {
  const query = status ? `?status=${encodeURIComponent(status)}` : '';
  const response = await fetch(`${BASE_URL}/approvals${query}`, {
    headers: { ...getAuthHeaders() },
  });
  if (!response.ok) {
    throw new Error(await parseError(response, 'Failed to fetch Four-Eyes approvals'));
  }
  return response.json();
}

export async function approveGovernanceRequest(
  approvalId: string,
  reason?: string
): Promise<GovernanceApprovalDto> {
  const response = await fetch(`${BASE_URL}/approvals/${approvalId}/approve`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      ...getAuthHeaders(),
    },
    body: JSON.stringify({ reason: reason || 'Approved via Operator Console' }),
  });
  if (!response.ok) {
    throw new Error(await parseError(response, 'Failed to approve request'));
  }
  return response.json();
}

export async function rejectGovernanceRequest(
  approvalId: string,
  reason: string
): Promise<GovernanceApprovalDto> {
  const response = await fetch(`${BASE_URL}/approvals/${approvalId}/reject`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      ...getAuthHeaders(),
    },
    body: JSON.stringify({ reason }),
  });
  if (!response.ok) {
    throw new Error(await parseError(response, 'Failed to reject request'));
  }
  return response.json();
}

export async function fetchReplaySchedulerStatus(): Promise<ReplaySchedulerStatusDto> {
  const response = await fetch(`${BASE_URL}/dlq-scheduler/status`, {
    headers: { ...getAuthHeaders() },
  });
  if (!response.ok) {
    throw new Error(await parseError(response, 'Failed to load DLQ scheduler status'));
  }
  return response.json();
}

export async function pauseReplayScheduler(reason: string): Promise<ReplaySchedulerStatusDto> {
  const response = await fetch(`${BASE_URL}/dlq-scheduler/pause`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      ...getAuthHeaders(),
    },
    body: JSON.stringify({ reason }),
  });
  if (!response.ok) {
    throw new Error(await parseError(response, 'Failed to pause DLQ scheduler'));
  }
  return response.json();
}

export async function resumeReplayScheduler(): Promise<ReplaySchedulerStatusDto> {
  const response = await fetch(`${BASE_URL}/dlq-scheduler/resume`, {
    method: 'POST',
    headers: { ...getAuthHeaders() },
  });
  if (!response.ok) {
    throw new Error(await parseError(response, 'Failed to resume DLQ scheduler'));
  }
  return response.json();
}

export async function triggerReplayCycleNow(): Promise<ReplayCycleResultDto> {
  const response = await fetch(`${BASE_URL}/dlq-scheduler/run-now`, {
    method: 'POST',
    headers: { ...getAuthHeaders() },
  });
  if (!response.ok) {
    throw new Error(await parseError(response, 'Failed to trigger replay cycle'));
  }
  return response.json();
}
