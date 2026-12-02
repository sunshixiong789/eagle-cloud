package com.eagle.system;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModule;
import org.springframework.modulith.core.ApplicationModules;
import org.springframework.modulith.docs.Documenter;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Spring Modulith 模块边界验证测试(eagle-system-service 拆出 auth 后的拓扑)。
 * <p>
 * 当前模块划分(以各 package-info.java 的 @ApplicationModule 声明为准):
 * <pre>
 *   com.eagle.system.base    — 共享基础设施与聊天入口
 *   com.eagle.system.userrole — 用户资料、角色分配和授权查询
 *   com.eagle.system.operations — 看板、服务状态与在线用户管理
 *   com.eagle.system.log     — 系统日志、登录日志和操作审计记录
 *   com.eagle.system.dictionary — 字典与字典项管理,allowedDependencies = {}
 *   com.eagle.system.file    — 文件管理,未声明 allowedDependencies
 *   com.eagle.system.message — 站内消息中心,allowedDependencies = {} (完全隔离)
 * </pre>
 * <p>
 * auth 已拆分为独立的 eagle-auth-service,System 通过:
 * <ul>
 *   <li>RestClient 同步调用 auth-service 的 /internal/** 端点(在线用户、黑名单)</li>
 *   <li>RocketMQ topic {@code eagle_auth_events} 异步消费集成事件(注册、删除)</li>
 * </ul>
 * 实现解耦,system-service 内部不再有 auth 包。
 *
 * <p><strong>运行</strong>
 * <pre>gradle test --tests "com.eagle.system.ModulithArchitectureTest"</pre>
 */
@DisplayName("Spring Modulith 模块边界验证")
class ModulithArchitectureTest {

    private static final ApplicationModules MODULES =
            ApplicationModules.of(EagleSystemApplication.class);

    /** 断言模块的(直接或传递)依赖中不包含目标模块。 */
    private static void assertModuleNotDependsOn(ApplicationModule module, String forbiddenModule) {
        boolean depends = module.getAllDependencies(MODULES).containsModuleNamed(forbiddenModule);
        if (depends) {
            fail(module.getIdentifier() + " 不应依赖 " + forbiddenModule + " 模块;"
                    + "请检查 import 语句和 package-info.java 的 allowedDependencies");
        }
    }

    @Test
    @DisplayName("verify() 验证所有模块依赖合法、无循环依赖、无非法跨模块访问")
    void verifiesModularStructure() {
        MODULES.verify();
    }

    @Test
    @DisplayName("生成模块依赖图文档(PlantUML)")
    void writeDocumentationSnippets() {
        new Documenter(MODULES)
                .writeModulesAsPlantUml()
                .writeIndividualModulesAsPlantUml();
    }

    @Nested
    @DisplayName("base 模块边界")
    class BaseBoundary {

        @Test
        @DisplayName("message 模块应存在")
        void shouldExist() {
            MODULES.getModuleByName("base")
                    .orElseThrow(() -> new AssertionError("base 模块未找到"));
        }

        @Test
        @DisplayName("base 不应反向依赖 config")
        void shouldNotDependOnConfig() {
            ApplicationModule base = MODULES.getModuleByName("base")
                    .orElseThrow(() -> new AssertionError("base 模块未找到"));
            assertModuleNotDependsOn(base, "config");
        }
    }

    @Nested
    @DisplayName("message 模块边界(站内消息中心,平台级横切)")
    class MessageBoundary {

        @Test
        @DisplayName("message 模块应存在")
        void shouldExist() {
            MODULES.getModuleByName("message")
                    .orElseThrow(() -> new AssertionError("message 模块未找到"));
        }

        @Test
        @DisplayName("message 不依赖 base / config / file / realtime")
        void shouldBeFullyIsolated() {
            ApplicationModule message = MODULES.getModuleByName("message")
                    .orElseThrow(() -> new AssertionError("message 模块未找到"));
            assertModuleNotDependsOn(message, "base");
            assertModuleNotDependsOn(message, "config");
            assertModuleNotDependsOn(message, "file");
            assertModuleNotDependsOn(message, "realtime");
        }
    }

    @Nested
    @DisplayName("跨模块依赖契约")
    class CrossModuleContract {

        @Test
        @DisplayName("modules 集合应包含系统模块和 realtime，且不再包含 auth")
        void shouldContainExpectedModules() {
            List<String> moduleNames = MODULES.stream()
                    .map(module -> module.getIdentifier().toString())
                    .toList();
            assertTrue(moduleNames.contains("operations"), "实际模块: " + moduleNames);
            assertTrue(moduleNames.contains("userrole"), "实际模块: " + moduleNames);
            assertTrue(moduleNames.contains("base"), "实际模块: " + moduleNames);
            assertTrue(moduleNames.contains("dictionary"), "实际模块: " + moduleNames);
            assertTrue(moduleNames.contains("realtime"), "实际模块: " + moduleNames);
            assertTrue(moduleNames.contains("log"), "实际模块: " + moduleNames);
            assertTrue(moduleNames.contains("file"), "实际模块: " + moduleNames);
            assertTrue(moduleNames.contains("message"), "实际模块: " + moduleNames);
            assertTrue(!moduleNames.contains("auth"),
                    "auth 应已拆分到 eagle-auth-service,system-service 不应再包含 auth 模块;实际模块: " + moduleNames);
        }
    }
}
