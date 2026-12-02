/** 实时连接、聊天入口和跨实例消息投递。 */
@ApplicationModule(displayName = "实时推送模块", allowedDependencies = "message::realtime-push")
@NullMarked
package com.eagle.system.realtime;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
