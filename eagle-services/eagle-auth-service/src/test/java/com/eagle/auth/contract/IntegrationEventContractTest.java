package com.eagle.auth.contract;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.util.stream.Stream;

import static com.eagle.auth.contract.IntegrationEventContractSamples.MAPPER;
import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("集成事件契约（生产方）")
class IntegrationEventContractTest {

    static Stream<Arguments> events() {
        return IntegrationEventContractSamples.events().entrySet().stream()
                .map(entry -> Arguments.of(entry.getKey(), entry.getValue()));
    }

    @ParameterizedTest(name = "{0} 与已提交的契约一致")
    @MethodSource("events")
    void shouldMatchCommittedContract(String name, Object event) throws IOException {
        try (var sample = getClass().getResourceAsStream("/event-contracts/" + name + ".json")) {
            assertThat(sample).as("已提交的 %s 契约样例", name).isNotNull();
            var actual = MAPPER.readTree(IntegrationEventContractSamples.json(event));
            assertThat(actual.has("eventVersion")).as("事件版本字段").isTrue();
            assertThat(actual).as("%s 的序列化结果", name).isEqualTo(MAPPER.readTree(sample));
        }
    }
}
