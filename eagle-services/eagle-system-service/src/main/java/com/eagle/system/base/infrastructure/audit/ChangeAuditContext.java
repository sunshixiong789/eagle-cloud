package com.eagle.system.base.infrastructure.audit;

import com.eagle.common.dto.ErrorResult;
import com.eagle.resource.server.util.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.ConfigurableTransactionManager;
import org.springframework.transaction.TransactionExecution;
import org.springframework.transaction.TransactionExecutionListener;

import java.util.List;

/** 只把已认证身份与请求标识绑定到当前数据库事务，提交或回滚后由 PostgreSQL 自动清除。 */
@Component
@RequiredArgsConstructor
class ChangeAuditContext implements SmartInitializingSingleton, TransactionExecutionListener {

    private final List<ConfigurableTransactionManager> managers;
    private final JdbcTemplate jdbc;

    @Override
    public void afterSingletonsInstantiated() {
        managers.forEach(manager -> manager.addListener(this));
    }

    @Override
    public void afterBegin(TransactionExecution transaction, @Nullable Throwable failure) {
        if (failure != null || transaction.isReadOnly() || !transaction.isNewTransaction()) {
            return;
        }
        Long actor = SecurityUtils.getCurrentUserId();
        String request = MDC.get(ErrorResult.MDC_REQUEST_ID);
        if (actor == null && request == null) {
            return;
        }
        jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Void>) connection -> {
            if ("PostgreSQL".equals(connection.getMetaData().getDatabaseProductName())) {
                try (var stmt = connection.prepareStatement(
                        "SELECT set_config('eagle.actor', ?, true), set_config('eagle.request', ?, true)")) {
                    stmt.setString(1, actor == null ? "" : actor.toString());
                    stmt.setString(2, request == null ? "" : request);
                    stmt.execute();
                }
            }
            return null;
        });
    }
}
