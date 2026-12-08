package com.eagle.amqp.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("AMQP Topic 路由键匹配")
class AmqpTopicMatcherTest {

    @ParameterizedTest
    @CsvSource({
            "#, account.registered, true",
            "#, '', true",
            "account.registered, account.registered, true",
            "account.registered, account.deleted, false",
            "account.*, account.registered, true",
            "account.*, account.registered.extra, false",
            "account.*, account, false",
            "account.#, account, true",
            "account.#, account.registered, true",
            "account.#, account.registered.v2, true",
            "*.registered, account.registered, true",
            "*.registered, user.account.registered, false",
            "#.registered, user.account.registered, true",
            "#.registered, registered, true",
            "auth.#.login, auth.login, true",
            "auth.#.login, auth.sms.login, true",
            "auth.#.login, auth.sms.failed, false",
            "'', '', true",
            "'', a, false"
    })
    @DisplayName("按 AMQP Topic 语义精确匹配字面量、单段通配 * 与多段通配 #")
    void shouldMatchAccordingToAmqpTopicRules(String pattern, String routingKey, boolean expected) {
        assertThat(AmqpTopicMatcher.matches(pattern, routingKey)).isEqualTo(expected);
    }
}
