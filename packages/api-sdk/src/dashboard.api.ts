import { systemContractClient } from './contract-client';
import type { SystemSchemas } from './contract-types';

/** 派生自 OpenAPI 契约：com.eagle.system.operations.interfaces.dto.response.DashboardStatsResponse */
export type DashboardStatsResponse = SystemSchemas['DashboardStatsResponse'];

/** 派生自 OpenAPI 契约：com.eagle.system.operations.interfaces.dto.response.LoginTrendResponse */
export type LoginTrendResponse = SystemSchemas['LoginTrendResponse'];

/** 派生自 OpenAPI 契约：com.eagle.system.operations.interfaces.dto.response.LogSummaryResponse */
export type LogSummaryResponse = SystemSchemas['LogSummaryResponse'];

export const dashboardApi = {
  getStats(signal?: AbortSignal): Promise<DashboardStatsResponse> {
    return systemContractClient.get('/dashboard/stats', { signal });
  },

  getLoginTrend(days = 7, signal?: AbortSignal): Promise<LoginTrendResponse[]> {
    return systemContractClient.get('/dashboard/login-trend', {
      query: { days },
      signal,
    });
  },

  getLogSummary(signal?: AbortSignal): Promise<LogSummaryResponse[]> {
    return systemContractClient.get('/dashboard/log-summary', { signal });
  },
};
