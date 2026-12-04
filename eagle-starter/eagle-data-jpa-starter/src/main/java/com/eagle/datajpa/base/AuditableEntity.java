package com.eagle.datajpa.base;

import jakarta.persistence.Column;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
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
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.LocalDateTime;

/**
 * 轻量独立实体基类（JPA）。
 *
 * <p>提供 ID（IDENTITY 策略）、JPA 审计字段与 {@code @Version} 乐观锁，
 * <b>不</b>继承 {@code AbstractAggregateRoot} 领域事件容器，也<b>不</b>暴露 public setter。
 *
 * <p>适用于不需要领域事件与聚合根边界的独立表（如字典配置、角色、OAuth 客户端、文件元数据、死信记录、读位游标等）。
 * 若实体需要发布领域事件，请改用 {@link BaseAggregateRoot} 或 {@link AssignedIdAggregateRoot}。
 *
 * @author sunshixiong
 */
@MappedSuperclass
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@EntityListeners(AuditingEntityListener.class)
public abstract class AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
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
}
