import { httpClient, type SpringPage, type SpringPageQuery } from '@eagle/core';
import type { SystemSchemas } from './contract-types';

/** 派生自 OpenAPI 契约：com.eagle.system.dictionary.interfaces.dto.response.DictItemResponse */
export type DictItemResponse = SystemSchemas['DictItemResponse'];

/** 派生自 OpenAPI 契约：com.eagle.system.dictionary.interfaces.dto.response.DictResponse */
export type DictResponse = SystemSchemas['DictResponse'];

export const dictApi = {
  /** GET /system/dicts (Spring Data 0-based Pageable) */
  queryDicts(query: SpringPageQuery, signal?: AbortSignal): Promise<SpringPage<DictResponse>> {
    return httpClient.get<SpringPage<DictResponse>>('/system/dicts', {
      params: {
        page: query.page,
        size: query.size,
        sort: query.sort,
      },
      signal,
    });
  },

  /** GET /system/dicts/{dictId}/items */
  queryDictItems(dictId: number, signal?: AbortSignal): Promise<DictItemResponse[]> {
    return httpClient.get<DictItemResponse[]>(`/system/dicts/${dictId}/items`, { signal });
  },
};
