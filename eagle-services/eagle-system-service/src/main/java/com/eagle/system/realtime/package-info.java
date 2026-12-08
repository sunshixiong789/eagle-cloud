/** 实时连接、聊天入口和跨实例消息投递。 */
@ApplicationModule(displayName = "实时推送模块",
        allowedDependencies = {"message::event", "message::announcement-event"})
package com.eagle.system.realtime;

import org.springframework.modulith.ApplicationModule;
