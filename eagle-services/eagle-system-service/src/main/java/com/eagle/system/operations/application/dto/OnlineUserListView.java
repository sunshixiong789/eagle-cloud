package com.eagle.system.operations.application.dto;

import java.util.List;

/**
 * 在线用户列表读模型。
 */
public record OnlineUserListView(
        int totalCount,
        List<OnlineUserView> users
) {
}
