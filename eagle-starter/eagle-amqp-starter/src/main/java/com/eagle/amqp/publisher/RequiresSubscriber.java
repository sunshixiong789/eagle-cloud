package com.eagle.amqp.publisher;

/**
 * 标记至少需要一个匹配主消费者的集成事件。进程内分发无匹配时抛出发布异常，由 Outbox 重试。
 * RabbitMQ 模式沿用 mandatory 与发布确认。标记不改变事件的 JSON 字段。
 */
public interface RequiresSubscriber {
}
