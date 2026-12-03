package com.eagle.common.alert;

/**
 * Webhook 告警通知的载荷格式。
 *
 * @author eagle
 */
public enum WebhookFormat {

    /** 通用 JSON 载荷，包含完整结构化告警字段。 */
    GENERIC,

    /** 飞书自定义机器人文本消息格式。 */
    FEISHU,

    /** 钉钉自定义机器人文本消息格式。 */
    DINGTALK,

    /** 企业微信群机器人文本消息格式。 */
    WECOM,

    /** Slack Incoming Webhook 文本消息格式。 */
    SLACK
}
