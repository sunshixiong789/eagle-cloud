package com.eagle.auth.contract;

import com.eagle.auth.core.infrastructure.event.integration.AccountDeletedIntegrationEvent;
import com.eagle.auth.core.infrastructure.event.integration.AccountPhoneChangedIntegrationEvent;
import com.eagle.auth.core.infrastructure.event.integration.AccountRegisteredIntegrationEvent;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

final class IntegrationEventContractSamples {

    static final ObjectMapper MAPPER = JsonMapper.builder().findAndAddModules().build();

    private IntegrationEventContractSamples() {
    }

    static Map<String, Object> events() {
        return Map.of(
                "AccountRegistered", new AccountRegisteredIntegrationEvent(
                        1001L, "alice", "13800001234", "Alice", "https://cdn/a.png", "alice@example.com", "样例姓名"),
                "AccountDeleted", new AccountDeletedIntegrationEvent(1001L),
                "AccountPhoneChanged", new AccountPhoneChangedIntegrationEvent(1001L, "13900005678"));
    }

    static String json(Object event) {
        ObjectNode node = MAPPER.valueToTree(event);
        // 固定运行时生成的字段值，同时保留字段是否存在这一契约。
        if (node.has("eventId")) {
            node.put("eventId", "00000000-0000-0000-0000-000000000000");
        }
        if (node.has("occurredOn")) {
            node.put("occurredOn", "2000-01-01T00:00:00");
        }
        return MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(node) + "\n";
    }

    public static void main(String[] args) throws IOException {
        Path directory = Files.createDirectories(Path.of(args[0]));
        for (var entry : events().entrySet()) {
            Files.writeString(directory.resolve(entry.getKey() + ".json"), json(entry.getValue()));
        }
    }
}
