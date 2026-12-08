package com.eagle.system.operations.domain.port;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * 服务注册发现与 Actuator 健康/指标探测端口（Driven Port）。
 *
 * <p>封装对 Consul 注册中心与各服务 Actuator 端点的探测细节，使运维应用层保持基础设施无关。</p>
 */
public interface ServiceDiscoveryProbePort {

    /**
     * 已注册服务实例快照。
     *
     * @param instanceId 实例 ID
     * @param host       主机地址
     * @param port       端口
     * @param metadata   实例元数据
     */
    record ServiceInstanceSnapshot(
            @Nullable String instanceId,
            String host,
            int port,
            Map<String, String> metadata
    ) {
    }

    /**
     * 单个服务聚合运行状态快照。
     *
     * @param serviceId    服务 ID
     * @param displayName  展示名称
     * @param status       注册状态（UP / DOWN）
     * @param healthStatus Actuator /health 状态（探测失败时为 {@code null}）
     * @param healthyCount 当前实例数量
     * @param instances    实例列表
     * @param cpuUsage     CPU 使用率（0.0 ~ 1.0，探测失败时为 {@code null}）
     * @param memUsed      JVM 已用内存字节数（探测失败时为 {@code null}）
     * @param memMax       JVM 最大内存字节数（探测失败时为 {@code null}）
     */
    record ServiceStatusSnapshot(
            String serviceId,
            String displayName,
            String status,
            @Nullable String healthStatus,
            int healthyCount,
            List<ServiceInstanceSnapshot> instances,
            @Nullable Double cpuUsage,
            @Nullable Long memUsed,
            @Nullable Long memMax
    ) {
    }

    /**
     * 列出当前注册中心所有服务并并行探测其健康状态与关键指标。
     *
     * @return 服务状态快照列表
     */
    List<ServiceStatusSnapshot> listServices();
}
