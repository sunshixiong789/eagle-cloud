package com.eagle.idgenerator.generator;

import com.eagle.idgenerator.properties.IdGeneratorProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link SnowflakeIdGenerator} 单元测试。
 */
@DisplayName("SnowflakeIdGenerator")
class SnowflakeIdGeneratorTest {

    private static final int SINGLE_THREAD_COUNT = 1000;
    private static final int THREAD_COUNT = 10;
    private static final int IDS_PER_THREAD = 100;

    private SnowflakeIdGenerator generator;

    @BeforeEach
    void setUp() {
        IdGeneratorProperties props = new IdGeneratorProperties();
        props.setWorkerId(1);
        props.setDatacenterId(1);
        generator = new SnowflakeIdGenerator(props);
    }

    @Nested
    @DisplayName("nextId")
    class NextId {

        @Test
        @DisplayName("应生成唯一 ID")
        void shouldGenerateUniqueIds() {
            Set<Long> ids = new HashSet<>();
            for (int i = 0; i < SINGLE_THREAD_COUNT; i++) {
                ids.add(generator.nextId());
            }
            assertEquals(SINGLE_THREAD_COUNT, ids.size(),
                    "All " + SINGLE_THREAD_COUNT + " sequentially generated IDs must be unique");
        }

        @Test
        @DisplayName("并发调用时应生成唯一 ID")
        void shouldGenerateConcurrentlyUniqueIds() throws InterruptedException {
            int totalIds = THREAD_COUNT * IDS_PER_THREAD;
            CopyOnWriteArrayList<Long> ids = new CopyOnWriteArrayList<>();
            CountDownLatch startLatch = new CountDownLatch(1);
            CountDownLatch doneLatch = new CountDownLatch(THREAD_COUNT);
            ExecutorService executor = Executors.newFixedThreadPool(THREAD_COUNT);

            for (int t = 0; t < THREAD_COUNT; t++) {
                executor.submit(() -> {
                    try {
                        startLatch.await();
                        for (int i = 0; i < IDS_PER_THREAD; i++) {
                            ids.add(generator.nextId());
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        doneLatch.countDown();
                    }
                });
            }

            startLatch.countDown();
            doneLatch.await();
            executor.shutdown();

            Set<Long> uniqueIds = new HashSet<>(ids);
            assertEquals(totalIds, uniqueIds.size(),
                    "All " + totalIds + " concurrently generated IDs must be unique");
        }

        @Test
        @DisplayName("应生成正数 ID")
        void shouldGeneratePositiveIds() {
            long id = generator.nextId();
            assertTrue(id > 0, "Generated ID must be positive");
        }

        @Test
        @DisplayName("应返回数字字符串")
        void shouldReturnNumericString() {
            String idStr = generator.nextIdStr();
            assertTrue(idStr.matches("\\d+"), "Snowflake string id must be numeric: " + idStr);
        }

        @Test
        @DisplayName("时钟回拨超出容忍范围时拒绝发号，恢复后其他线程可继续发号")
        void shouldReleaseLockWhenClockMovesBackwardsBeyondTolerance() throws Exception {
            // 预置上次发号时间来模拟回拨，无需更改系统时钟。
            ReflectionTestUtils.setField(generator, "lastTimestamp",
                    System.currentTimeMillis() + Duration.ofHours(1).toMillis());

            assertThatThrownBy(generator::nextId)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Clock moved backwards");

            ReflectionTestUtils.setField(generator, "lastTimestamp", -1L);
            var next = new FutureTask<>(generator::nextId);
            Thread.startVirtualThread(next);
            assertThat(next.get(5, TimeUnit.SECONDS)).isPositive();
        }
    }

    @Nested
    @DisplayName("constructor")
    class Constructor {

        @ParameterizedTest
        @ValueSource(longs = {-1L, 32L})
        @DisplayName("机器编号低于下界或高于上界时拒绝配置")
        void shouldThrowWhenWorkerIdOutOfRange(long workerId) {
            IdGeneratorProperties props = new IdGeneratorProperties();
            props.setWorkerId(workerId);
            props.setDatacenterId(1);

            assertThatThrownBy(() -> new SnowflakeIdGenerator(props))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("workerId");
        }

        @ParameterizedTest
        @ValueSource(longs = {-1L, 32L})
        @DisplayName("数据中心编号低于下界或高于上界时拒绝配置")
        void shouldThrowWhenDatacenterIdOutOfRange(long datacenterId) {
            IdGeneratorProperties props = new IdGeneratorProperties();
            props.setWorkerId(1);
            props.setDatacenterId(datacenterId);

            assertThatThrownBy(() -> new SnowflakeIdGenerator(props))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("datacenterId");
        }

        @ParameterizedTest
        @CsvSource({"0,31", "31,0", "17,3"})
        @DisplayName("合法机器编号和数据中心编号分别编码到对应位")
        void shouldEncodeNodeFieldsWhenNodeIdsAreSupported(long workerId, long datacenterId) {
            IdGeneratorProperties props = new IdGeneratorProperties();
            props.setWorkerId(workerId);
            props.setDatacenterId(datacenterId);

            long id = new SnowflakeIdGenerator(props).nextId();

            assertThat((id >>> 12) & 0x1fL).isEqualTo(workerId);
            assertThat((id >>> 17) & 0x1fL).isEqualTo(datacenterId);
            assertThat(id & 0xfffL).isZero();
        }
    }
}
