package com.eagle.system.operations.interfaces.dto.response;

import com.eagle.system.operations.application.dto.OnlineUserListView;

import java.util.List;

/**
 * 在线用户列表响应
 *
 * @param totalCount 在线用户总数
 * @param users      在线用户列表
 */
public record OnlineUserListResponse(
        int totalCount,
        List<OnlineUserResponse> users
) {
    /** 从应用层在线用户列表视图构造响应。 */
    public static OnlineUserListResponse of(OnlineUserListView view) {
        return new OnlineUserListResponse(
                view.totalCount(),
                view.users().stream().map(OnlineUserResponse::of).toList()
        );
    }
}
