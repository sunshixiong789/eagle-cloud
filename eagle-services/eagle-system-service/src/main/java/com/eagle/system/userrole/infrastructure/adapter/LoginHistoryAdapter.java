package com.eagle.system.userrole.infrastructure.adapter;

import com.eagle.system.log.application.query.LogQueries;
import com.eagle.system.userrole.domain.port.LoginHistoryPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;

@Component
@RequiredArgsConstructor
class LoginHistoryAdapter implements LoginHistoryPort {

    private final LogQueries logQueries;

    @Override
    public Map<String, LocalDateTime> latestSuccessfulLogins(Set<String> usernames) {
        return logQueries.latestSuccessfulLogins(usernames);
    }
}
