package com.eagle.auth.core.infrastructure.event.integration;

import com.eagle.amqp.publisher.RequiresSubscriber;
import com.eagle.common.event.BaseEvent;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/**
 * 账号注册集成事件（跨服务）。
 *
 * <p>tag {@code account.registered}，带姓名的消息只走 {@code eagle_system_profiles}，其余沿用 {@code eagle_auth_events}。
 *
 * <p><strong>版本契约</strong>:消费方按 {@link #eventVersion} 区分协议版本。
 * 字段加减(向后兼容)<em>不</em>升版本——消费方 JSON 反序列化天然容忍未知/缺失字段;
 * 仅当字段类型变更、字段语义变更或字段重命名等不兼容修改时,才需升 {@code eventVersion}
 * 并在过渡期双发新旧版本(参见 rules/29-event-driven.md)。
 *
 * @author sunshixiong
 */
@Getter
public class AccountRegisteredIntegrationEvent extends BaseEvent implements RequiresSubscriber {

    /** 事件协议版本,破坏性变更时升此值。 */
    public static final String EVENT_VERSION = "1.0";

    private final String eventVersion;
    private final Long accountId;
    private final String username;
    private final @Nullable String phone;
    private final @Nullable String nickname;
    private final @Nullable String avatar;
    private final @Nullable String email;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private final @Nullable String name;

    public AccountRegisteredIntegrationEvent(Long accountId, String username, @Nullable String phone,
                                             @Nullable String nickname, @Nullable String avatar,
                                             @Nullable String email) {
        this(accountId, username, phone, nickname, avatar, email, null);
    }

    public AccountRegisteredIntegrationEvent(Long accountId, String username, @Nullable String phone,
                                             @Nullable String nickname, @Nullable String avatar,
                                             @Nullable String email, @Nullable String name) {
        this.name = name;
        this.eventVersion = EVENT_VERSION;
        this.accountId = accountId;
        this.username = username;
        this.phone = phone;
        this.nickname = nickname;
        this.avatar = avatar;
        this.email = email;
    }
}
