package com.eagle.system.userrole.infrastructure.remote;

import java.util.Set;

/**
 * auth-service 内部批量账号查询请求载体。
 *
 * @param accountIds 待查询的账号 ID 集合
 */
public record AccountBatchRequest(Set<Long> accountIds) {
}
