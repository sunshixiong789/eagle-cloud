/** 系统公共基础设施与聊天入口，承载服务安全配置、共享 Auth 客户端及死信持久化。 */
@ApplicationModule(displayName = "系统基础模块",
        allowedDependencies = {"userrole::port", "log::dead-letter", "operations::port"})
@NullMarked
package com.eagle.system.base;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
