package com.eagle.auth.core.infrastructure.adapter;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcOperations;

/** 绑定到删除授权的本地事务，不从浏览器头部读取操作者。 */
public final class RevocationAudit {
    private RevocationAudit() {}

    public static void bind(JdbcOperations jdbc, String action, @Nullable Object actor, @Nullable String request) {
        jdbc.execute((ConnectionCallback<Boolean>) connection -> {
            if ("PostgreSQL".equals(connection.getMetaData().getDatabaseProductName())) {
                if (connection.getAutoCommit()) {
                    throw new IllegalStateException("撤销审计必须与授权删除同事务");
                }
                try (var stmt = connection.prepareStatement("""
                        SELECT set_config('eagle.actor', ?, true), set_config('eagle.request', ?, true),
                               set_config('eagle.revocation', ?, true)
                        """)) {
                    stmt.setString(1, actor == null ? "" : actor.toString());
                    stmt.setString(2, request == null ? "" : request);
                    stmt.setString(3, action);
                    stmt.execute();
                }
            }
            return true;
        });
    }
}
