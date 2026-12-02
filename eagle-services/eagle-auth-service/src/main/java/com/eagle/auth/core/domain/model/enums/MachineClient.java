package com.eagle.auth.core.domain.model.enums;

import lombok.Getter;
import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.Set;

@Getter
public enum MachineClient {

    AUTH_TO_SYSTEM("auth-to-system", "system", Set.of("authorization.read", "users.sync")),
    SYSTEM_TO_AUTH("system-to-auth", "auth",
            Set.of("accounts.read", "blacklist.read", "sessions.read", "sessions.revoke"));

    private final String clientId;
    private final String audience;
    private final Set<String> scopes;

    MachineClient(String clientId, String audience, Set<String> scopes) {
        this.clientId = clientId;
        this.audience = audience;
        this.scopes = scopes;
    }

    public static @Nullable MachineClient forClientId(String clientId) {
        for (MachineClient client : values()) {
            if (client.clientId.equals(clientId)) {
                return client;
            }
        }
        return null;
    }

    public static boolean containsReservedScope(Set<String> scopes) {
        for (MachineClient client : values()) {
            if (!Collections.disjoint(client.scopes, scopes)) {
                return true;
            }
        }
        return false;
    }
}
