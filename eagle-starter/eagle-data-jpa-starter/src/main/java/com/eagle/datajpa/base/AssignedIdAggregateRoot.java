package com.eagle.datajpa.base;

import jakarta.persistence.Column;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.annotation.CreatedBy;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedBy;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.domain.AbstractAggregateRoot;
import org.springframework.data.domain.Persistable;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.LocalDateTime;

/**
 * 预分配主键聚合根基类（JPA）。
 *
 * <p>由应用层在构造聚合前分配 ID（例如结合 {@code eagle-id-generator-starter} 生成 TSID / Snowflake），
 * 通过实现 {@link Persistable}（以 {@code version == null} 判定新建）避免 Spring Data JPA 在首次
 * {@code save()} 时多执行一次 {@code SELECT} 探测，从而使工厂方法创建实例时即可注册携带真实 {@code id} 的领域事件，
 * 彻底摆脱 {@code @PostPersist} + 瞬态字段的脆弱绕路。
 *
 * <p>注意：对外 JSON 序列化时，64 位分布式 ID 应使用 {@code ToStringSerializer} 或字符串形式返回，
 * 避免 JavaScript {@code Number.MAX_SAFE_INTEGER} 精度丢失。
 *
 * @param <T> 聚合根自身类型
 * @author sunshixiong
 */
@MappedSuperclass
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@EntityListeners(AuditingEntityListener.class)
public abstract class AssignedIdAggregateRoot<T extends AbstractAggregateRoot<T>>
        extends AbstractAggregateRoot<T> implements Persistable<Long> {

    @Id
    @Column(comment = "主键 ID")
    private Long id;

    @CreatedBy
    @Column(updatable = false, comment = "创建人 ID")
    private Long createBy;

    @LastModifiedBy
    @Column(comment = "更新人 ID")
    private Long updateBy;

    @CreatedDate
    @Column(nullable = false, updatable = false, comment = "创建时间")
    private LocalDateTime createTime;

    @LastModifiedDate
    @Column(comment = "更新时间")
    private LocalDateTime updateTime;

    @Version
    @Column(comment = "乐观锁版本号")
    private @Nullable Long version;

    /**
     * 使用预分配的主键 ID 构造新聚合根。
     *
     * @param id 预分配的主键 ID（必须为正数）
     */
    @SuppressWarnings("NullAway.Init") // 审计与版本字段由 JPA AuditingEntityListener / @Version 在持久化时填充
    protected AssignedIdAggregateRoot(Long id) {
        assignId(id);
    }

    /**
     * 分配唯一且不可变的主键 ID（仅允许在未赋值时调用一次）。
     *
     * @param id 预分配的主键 ID（必须为正数）
     */
    protected final void assignId(Long id) {
        if (id == null || id <= 0) {
            throw new IllegalArgumentException("主键 ID 必须为正数: " + id);
        }
        if (this.id != null) {
            throw new IllegalStateException("主键 ID 已分配，禁止覆盖: " + this.id);
        }
        this.id = id;
    }

    @Override
    public boolean isNew() {
        return version == null;
    }
}
