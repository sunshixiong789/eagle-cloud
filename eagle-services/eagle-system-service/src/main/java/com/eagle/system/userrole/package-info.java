/** 用户资料、角色与分配规则，以及按账号查询授权信息。 */
@ApplicationModule(displayName = "用户与角色模块", allowedDependencies = {"log::query", "operations::port"})
@NullMarked
package com.eagle.system.userrole;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
