package com.eagle.system.userrole.infrastructure.persistence;

import com.eagle.system.userrole.domain.port.AccountLifecyclePort;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class JdbcAccountLifecycleAdapter implements AccountLifecyclePort {

    private final JdbcClient jdbc;

    @Override
    public boolean lockAndCheckDeleted(long accountId) {
        jdbc.sql("""
                INSERT INTO sys_account_lifecycle (account_id, deleted) VALUES (:accountId, false)
                ON CONFLICT (account_id) DO NOTHING
                """).param("accountId", accountId).update();
        return jdbc.sql("""
                SELECT deleted FROM sys_account_lifecycle WHERE account_id = :accountId FOR UPDATE
                """).param("accountId", accountId).query(Boolean.class).single();
    }

    @Override
    public void lockAndMarkDeleted(long accountId) {
        jdbc.sql("""
                INSERT INTO sys_account_lifecycle (account_id, deleted) VALUES (:accountId, true)
                ON CONFLICT (account_id) DO UPDATE SET deleted = true
                """).param("accountId", accountId).update();
    }
}
