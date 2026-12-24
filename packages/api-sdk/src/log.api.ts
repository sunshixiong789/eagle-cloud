import { httpClient, type SpringPage, type SpringPageQuery } from '@eagle/core';
import type { SystemSchemas } from './contract-types';

/** 派生自 OpenAPI 契约：com.eagle.system.log.interfaces.dto.response.LogResponse */
export type LogResponse = SystemSchemas['LogResponse'];

/** 派生自 OpenAPI 契约：com.eagle.system.log.interfaces.dto.response.LoginLogItemResponse */
export type LoginLogItemResponse = SystemSchemas['LoginLogItemResponse'];

/** 派生自 OpenAPI 契约：com.eagle.system.log.interfaces.dto.response.LoginLogStatsResponse */
export type LoginLogStatsResponse = Omit<SystemSchemas['LoginLogStatsResponse'], 'page'> & {
  page: SpringPage<LoginLogItemResponse>;
};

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
  queryLogs(query: LogQueryParams, signal?: AbortSignal): Promise<SpringPage<LogResponse>> {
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
      signal,
    });
  },

  /** GET /system/logs/{id} */
  getLogById(id: number, signal?: AbortSignal): Promise<LogResponse> {
    return httpClient.get<LogResponse>(`/system/logs/${id}`, { signal });
  },

  /** GET /system/monitor/login-logs */
  queryLoginLogs(query: LoginLogQueryParams, signal?: AbortSignal): Promise<LoginLogStatsResponse> {
    return httpClient.get<LoginLogStatsResponse>('/system/monitor/login-logs', {
      params: {
        page: query.page,
        size: query.size,
        sort: query.sort ?? 'createTime,desc',
        username: query.username || undefined,
        status: query.status || undefined,
        ip: query.ip || undefined,
      },
      signal,
    });
  },
};
