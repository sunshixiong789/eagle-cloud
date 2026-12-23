import { httpClient, type SpringPage, type SpringPageQuery } from '@eagle/core';

/** 严格对齐 com.eagle.system.dictionary.interfaces.dto.response.DictItemResponse */
export interface DictItemResponse {
  id: number;
  dictId: number;
  itemValue: string;
  name: string;
  dictType: string;
  parentId: number;
  description: string | null;
  sortOrder: number | null;
  status: string;
  remarks: string | null;
  createTime: string;
  children: DictItemResponse[] | null;
}

/** 严格对齐 com.eagle.system.dictionary.interfaces.dto.response.DictResponse */
export interface DictResponse {
  id: number;
  dictType: string;
  dictName: string;
  description: string | null;
  systemFlag: boolean;
  status: string;
  remarks: string | null;
  createTime: string;
  items: DictItemResponse[] | null;
}

export const dictApi = {
  /** GET /system/dicts (Spring Data 0-based Pageable) */
  queryDicts(query: SpringPageQuery): Promise<SpringPage<DictResponse>> {
    return httpClient.get<SpringPage<DictResponse>>('/system/dicts', {
      params: {
        page: query.page,
        size: query.size,
        sort: query.sort,
      },
    });
  },

  /** GET /system/dicts/{dictId}/items */
  queryDictItems(dictId: number): Promise<DictItemResponse[]> {
    return httpClient.get<DictItemResponse[]>(`/system/dicts/${dictId}/items`);
  },
};
