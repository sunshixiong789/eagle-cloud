package com.eagle.redis.util;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.redisson.api.RBlockingQueue;
import org.redisson.api.RDelayedQueue;
import org.redisson.api.RedissonClient;

import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SuppressWarnings("deprecation")
@ExtendWith(MockitoExtension.class)
@DisplayName("Redisson 延迟任务")
class RedissonDelayedQueueUtilTest {

    private static final String QUEUE = "sample:delayed";
    private static final String TASK = "job-42";

    @Mock
    RedissonClient client;
    @Mock
    RBlockingQueue<String> blockingQueue;
    @Mock
    RDelayedQueue<String> delayedQueue;

    private RedissonDelayedQueueUtil queues;

    @BeforeEach
    void setUp() {
        when(client.<String>getBlockingQueue(QUEUE)).thenReturn(blockingQueue);
        queues = new RedissonDelayedQueueUtil(client);
    }

    @Test
    @DisplayName("投递延时任务后释放延迟队列句柄")
    void shouldReleaseQueueWhenOfferSucceeds() {
        when(client.getDelayedQueue(blockingQueue)).thenReturn(delayedQueue);

        queues.offer(QUEUE, TASK, 20, TimeUnit.SECONDS);

        var order = inOrder(delayedQueue);
        order.verify(delayedQueue).offer(TASK, 20, TimeUnit.SECONDS);
        order.verify(delayedQueue).destroy();
    }

    @Test
    @DisplayName("投递失败时释放延迟队列句柄并传播异常")
    void shouldReleaseQueueWhenOfferFails() {
        when(client.getDelayedQueue(blockingQueue)).thenReturn(delayedQueue);
        var failure = new IllegalStateException("offer failed");
        doThrow(failure).when(delayedQueue).offer(TASK, 20, TimeUnit.SECONDS);

        assertThatThrownBy(() -> queues.offer(QUEUE, TASK, 20, TimeUnit.SECONDS)).isSameAs(failure);

        verify(delayedQueue).destroy();
    }

    @Test
    @DisplayName("取消任务返回队列操作结果，并释放队列句柄")
    void shouldReturnRemovalResultWhenCancellingTask() {
        when(client.getDelayedQueue(blockingQueue)).thenReturn(delayedQueue);
        when(delayedQueue.remove(TASK)).thenReturn(true, false);

        assertThat(queues.cancel(QUEUE, TASK)).isTrue();
        assertThat(queues.cancel(QUEUE, TASK)).isFalse();

        var order = inOrder(delayedQueue);
        order.verify(delayedQueue).remove(TASK);
        order.verify(delayedQueue).destroy();
        order.verify(delayedQueue).remove(TASK);
        order.verify(delayedQueue).destroy();
    }

    @Test
    @DisplayName("取消失败时同样释放延迟队列句柄")
    void shouldReleaseQueueWhenCancellationFails() {
        when(client.getDelayedQueue(blockingQueue)).thenReturn(delayedQueue);
        var failure = new IllegalStateException("cancel failed");
        when(delayedQueue.remove(TASK)).thenThrow(failure);

        assertThatThrownBy(() -> queues.cancel(QUEUE, TASK)).isSameAs(failure);

        verify(delayedQueue).destroy();
    }

    @Test
    @DisplayName("读取到期任务，队列为空或等待超时时返回空值")
    void shouldReturnAvailableTaskWhenReadingAndNullWhenEmpty() throws InterruptedException {
        when(blockingQueue.take()).thenReturn(TASK);
        when(blockingQueue.poll()).thenReturn(TASK, null);
        when(blockingQueue.poll(10, TimeUnit.MILLISECONDS)).thenReturn(TASK, null);

        assertThat(queues.<String>take(QUEUE)).isEqualTo(TASK);
        assertThat(queues.<String>poll(QUEUE)).isEqualTo(TASK);
        assertThat(queues.<String>poll(QUEUE)).isNull();
        assertThat(queues.<String>poll(QUEUE, 10, TimeUnit.MILLISECONDS)).isEqualTo(TASK);
        assertThat(queues.<String>poll(QUEUE, 10, TimeUnit.MILLISECONDS)).isNull();
    }

    @Test
    @DisplayName("阻塞读取中断时返回空值，并保留线程中断标记")
    void shouldRestoreInterruptWhenTakeIsInterrupted() throws InterruptedException {
        when(blockingQueue.take()).thenThrow(new InterruptedException());

        try {
            assertThat(queues.<String>take(QUEUE)).isNull();
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    @DisplayName("限时读取中断时返回空值，并保留线程中断标记")
    void shouldRestoreInterruptWhenTimedPollIsInterrupted() throws InterruptedException {
        when(blockingQueue.poll(10, TimeUnit.MILLISECONDS)).thenThrow(new InterruptedException());

        try {
            assertThat(queues.<String>poll(QUEUE, 10, TimeUnit.MILLISECONDS)).isNull();
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }
}
