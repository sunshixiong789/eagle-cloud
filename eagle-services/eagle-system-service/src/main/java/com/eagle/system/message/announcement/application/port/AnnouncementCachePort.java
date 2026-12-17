package com.eagle.system.message.announcement.application.port;

import com.eagle.system.message.announcement.application.dto.AnnouncementSnapshot;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 公告缓存端口。
 *
 * <p>隔离应用服务对底层 Redis 缓存实现（{@code AnnouncementCache}）的直接依赖，
 * 提供有效公告列表读取、主动失效与用户已读游标读写能力。
 *
 * @author sunshixiong
 */
public interface AnnouncementCachePort {

    /**
     * 读取当前所有有效公告快照列表。
     *
     * @param asOf 本次请求的可见性判定时刻，数据库回源使用同一时刻
     * @return 候选快照，命中缓存后调用方仍须校验发布时间和到期时间
     */
    List<AnnouncementSnapshot> loadActive(LocalDateTime asOf);

    /**
     * 主动失效有效公告列表缓存，在公告发布或撤回后触发下次读取重建。
     */
    void invalidateActiveCache();

    /**
     * 读取指定用户的公告已读游标时间。
     *
     * @param userId 用户 ID
     * @return 游标时间；未命中或无游标时返回 {@code null}
     */
    @Nullable
    LocalDateTime getCursor(Long userId);

    /**
     * 写入或刷新指定用户的公告已读游标时间。
     *
     * @param userId 用户 ID
     * @param time   最新已读游标时间
     */
    void setCursor(Long userId, LocalDateTime time);
}
