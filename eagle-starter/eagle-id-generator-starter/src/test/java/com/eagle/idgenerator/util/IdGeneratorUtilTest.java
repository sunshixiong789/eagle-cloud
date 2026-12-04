package com.eagle.idgenerator.util;

import com.eagle.idgenerator.generator.IdGenerator;
import com.eagle.idgenerator.generator.NanoIdGenerator;
import com.eagle.idgenerator.generator.TsidIdGenerator;
import com.eagle.idgenerator.generator.UuidIdGenerator;
import com.github.f4b6a3.tsid.Tsid;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.Isolated;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@Isolated("静态生成器实例由整个 JVM 共享")
@ExtendWith(MockitoExtension.class)
@DisplayName("静态 ID 生成工具")
class IdGeneratorUtilTest {

    private static final List<String> INSTANCE_FIELDS = List.of(
            "defaultInstance", "uuidInstance", "tsidInstance", "nanoIdInstance");

    @Mock
    private IdGenerator defaultGenerator;
    @Mock
    private UuidIdGenerator uuidGenerator;
    @Mock
    private TsidIdGenerator tsidGenerator;
    @Mock
    private NanoIdGenerator nanoIdGenerator;

    private final Map<String, Object> previousInstances = new HashMap<>();
    private IdGeneratorUtil util;

    @BeforeEach
    void setUp() {
        for (String field : INSTANCE_FIELDS) {
            previousInstances.put(field, ReflectionTestUtils.getField(IdGeneratorUtil.class, field));
            ReflectionTestUtils.setField(IdGeneratorUtil.class, field, null);
        }
        util = new IdGeneratorUtil(defaultGenerator, uuidGenerator, tsidGenerator, nanoIdGenerator);
    }

    @AfterEach
    void restoreStaticInstances() {
        previousInstances.forEach((field, value) -> ReflectionTestUtils.setField(IdGeneratorUtil.class, field, value));
    }

    @Test
    @DisplayName("Spring 初始化回调执行前调用静态入口会明确失败")
    void shouldRejectDefaultIdWhenSpringInitializationHasNotRun() {
        assertThatThrownBy(IdGeneratorUtil::nextId)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Spring context");
    }

    @Test
    @DisplayName("Spring 初始化后数字与字符串入口委托给同一默认生成器")
    void shouldUseConfiguredDefaultGeneratorWhenSpringInitializesUtility() {
        util.afterPropertiesSet();
        when(defaultGenerator.nextId()).thenReturn(42L);
        when(defaultGenerator.nextIdStr()).thenReturn("id-string");

        assertThat(IdGeneratorUtil.nextId()).isEqualTo(42L);
        assertThat(IdGeneratorUtil.nextIdStr()).isEqualTo("id-string");
    }

    @Test
    @DisplayName("UUID 字符串与对象入口分别委托给 UUID 生成器")
    void shouldUseUuidGeneratorWhenUuidRepresentationsAreRequested() {
        util.afterPropertiesSet();
        UUID uuid = UUID.fromString("018f3a1b-2c9d-7e4f-8a3d-60f14e30bf2e");
        String compactUuid = "018f3a1b2c9d7e4f8a3d60f14e30bf2e";
        when(uuidGenerator.nextIdStr()).thenReturn(compactUuid);
        when(uuidGenerator.nextUuid()).thenReturn(uuid);

        assertThat(IdGeneratorUtil.uuid()).isEqualTo(compactUuid);
        assertThat(IdGeneratorUtil.uuidV7()).isSameAs(uuid);
    }

    @Test
    @DisplayName("TSID 的数字、字符串和对象入口分别委托给 TSID 生成器")
    void shouldUseTsidGeneratorWhenTsidRepresentationsAreRequested() {
        util.afterPropertiesSet();
        Tsid tsid = Tsid.from(83L);
        when(tsidGenerator.nextId()).thenReturn(tsid.toLong());
        when(tsidGenerator.nextIdStr()).thenReturn(tsid.toString());
        when(tsidGenerator.nextTsid()).thenReturn(tsid);

        assertThat(IdGeneratorUtil.tsidLong()).isEqualTo(83L);
        assertThat(IdGeneratorUtil.tsidStr()).isEqualTo(tsid.toString());
        assertThat(IdGeneratorUtil.tsid()).isSameAs(tsid);
    }

    @Test
    @DisplayName("NanoId 默认长度入口与自定义长度入口委托各自重载")
    void shouldForwardRequestedSizeWhenNanoIdIsRequested() {
        util.afterPropertiesSet();
        when(nanoIdGenerator.nextId()).thenReturn("default-nano-id");
        when(nanoIdGenerator.nextId(6)).thenReturn("xyz123");

        assertThat(IdGeneratorUtil.nanoId()).isEqualTo("default-nano-id");
        assertThat(IdGeneratorUtil.nanoId(6)).isEqualTo("xyz123");
    }
}
