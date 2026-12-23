import { httpClient } from '@eagle/core';

/** 严格对齐 com.eagle.system.operations.interfaces.dto.response.DashboardStatsResponse */
export interface DashboardStatsResponse {
  userCount: number;
  userCountLast7Days: number;
  roleCount: number;
  roleEnabledCount: number;
  todayLoginCount: number;
  todayLoginVsYesterday: number;
  todayLogCount: number;
  todayExceptionCount: number;
  onlineUserCount: number;
}

export interface LoginTrendResponse {
  date: string;
  count: number;
}

export interface LogSummaryResponse {
  logType: string;
  count: number;
}

export const dashboardApi = {
  getStats(): Promise<DashboardStatsResponse> {
    return httpClient.get<DashboardStatsResponse>('/system/dashboard/stats');
  },

  getLoginTrend(days = 7): Promise<LoginTrendResponse[]> {
    return httpClient.get<LoginTrendResponse[]>('/system/dashboard/login-trend', {
      params: { days },
    });
  },

  getLogSummary(): Promise<LogSummaryResponse[]> {
    return httpClient.get<LogSummaryResponse[]>('/system/dashboard/log-summary');
  },
};
