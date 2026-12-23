import { httpClient, type SpringPage, type SpringPageQuery } from '@eagle/core';

/** 严格对齐 com.eagle.system.log.interfaces.dto.response.LogResponse */
export interface LogResponse {
  id: number;
  logType: 'OPERATION' | 'LOGIN' | 'AUDIT' | 'EXCEPTION' | string;
  title: string;
  userId: number | null;
  username: string | null;
  remoteAddr: string | null;
  userAgent: string | null;
  requestUri: string | null;
  method: string | null;
  params: string | null;
  result: string | null;
  time: number | null;
  exception: string | null;
  serviceId: string | null;
  status: 'SUCCESS' | 'FAILURE' | string;
  createTime: string;
}

/** 严格对齐 com.eagle.system.log.interfaces.dto.response.LoginLogItemResponse */
export interface LoginLogItemResponse {
  id: number;
  userId: number | null;
  username: string | null;
  ip: string | null;
  browser: string;
  os: string;
  status: 'SUCCESS' | 'FAIL' | string;
  loginTime: string | null;
  failReason: string | null;
}

/** 严格对齐 com.eagle.system.log.interfaces.dto.response.LoginLogStatsResponse */
export interface LoginLogStatsResponse {
  todayTotal: number;
  todayFail: number;
  todayUniqueUsers: number;
  page: SpringPage<LoginLogItemResponse>;
}

export interface LogQueryParams extends SpringPageQuery {
  logType?: string;
  status?: string;
  username?: string;
  requestUri?: string;
}

export interface LoginLogQueryParams extends SpringPageQuery {
  username?: string;
  status?: string;
  ip?: string;
}

export const logApi = {
  /** GET /system/logs/query */
  queryLogs(query: LogQueryParams): Promise<SpringPage<LogResponse>> {
    return httpClient.get<SpringPage<LogResponse>>('/system/logs/query', {
      params: {
        page: query.page,
        size: query.size,
        sort: query.sort ?? 'createTime,desc',
        logType: query.logType || undefined,
        status: query.status || undefined,
        username: query.username || undefined,
        requestUri: query.requestUri || undefined,
      },
    });
  },

  /** GET /system/logs/{id} */
  getLogById(id: number): Promise<LogResponse> {
    return httpClient.get<LogResponse>(`/system/logs/${id}`);
  },

  /** GET /system/monitor/login-logs */
  queryLoginLogs(query: LoginLogQueryParams): Promise<LoginLogStatsResponse> {
    return httpClient.get<LoginLogStatsResponse>('/system/monitor/login-logs', {
      params: {
        page: query.page,
        size: query.size,
        sort: query.sort ?? 'createTime,desc',
        username: query.username || undefined,
        status: query.status || undefined,
        ip: query.ip || undefined,
      },
    });
  },
};
