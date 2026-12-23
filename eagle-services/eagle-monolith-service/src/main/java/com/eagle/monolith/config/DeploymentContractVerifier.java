package com.eagle.monolith.config;

import com.zaxxer.hikari.HikariDataSource;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;

import javax.sql.DataSource;
import java.sql.SQLException;

/** 在就绪前检查运行时生效的存储和连接池，避免配置覆盖导致签收值失效。 */
@Component
@RequiredArgsConstructor
class DeploymentContractVerifier implements ApplicationRunner {

    private final DeploymentContract contract;
    private final ConfigurableEnvironment environment;
    private final DataSource dataSource;

    @Override
    public void run(ApplicationArguments args) throws SQLException {
        var declared = environment.getSystemEnvironment();
        boolean prod = environment.acceptsProfiles(Profiles.of("prod"));
        // 非生产环境仅在显式提供部署签收声明时校验；生产环境必须具备完整签收声明且禁止混用开发/本地配置。
        if (!prod && contract.spec() == null && !declared.containsKey("EAGLE_DEPLOYMENT_SPEC")) {
            return;
        }
        Assert.state(prod, "已签收单体必须使用生产配置");
        Assert.state(!environment.acceptsProfiles(Profiles.of("dev", "local")),
                "生产单体禁止同时激活开发或本地配置");
        Assert.state(contract.spec() != null, "生产单体缺少部署签收声明");
        Assert.state(contract.pool() > 0 && contract.surge() >= 0
                && ((long) contract.replicas() + contract.surge()) * contract.pool() <= contract.allocated(),
                "单体连接预算不足");
        Assert.state(dataSource.unwrap(HikariDataSource.class).getMaximumPoolSize() == contract.pool(),
                "连接池与签收值不一致");
        // 用容器声明对照 Spring 最终绑定值，避免启动参数或外部配置重写已签收的上限。
        Assert.state(contract.spec() != null && contract.spec().equals(declared.get("EAGLE_DEPLOYMENT_SPEC"))
                && Integer.toString(contract.replicas()).equals(declared.get("EAGLE_DEPLOYMENT_REPLICAS"))
                && Integer.toString(contract.pool()).equals(declared.get("EAGLE_DEPLOYMENT_POOL"))
                && Integer.toString(contract.allocated()).equals(declared.get("EAGLE_DEPLOYMENT_ALLOCATED"))
                && Integer.toString(contract.surge()).equals(declared.get("EAGLE_DEPLOYMENT_SURGE")),
                "实际单体规格与容器声明不一致");
        String type = environment.getRequiredProperty("eagle.storage.type");
        if ("lite".equals(contract.spec())) {
            Assert.state(contract.replicas() == 1 && contract.surge() == 0 && "local".equals(type)
                    && "/data/eagle/storage".equals(environment.getProperty("eagle.storage.local.base-path")),
                    "Lite 要求单副本及约定持久卷路径");
        } else {
            Assert.state("ha".equals(contract.spec()) && contract.replicas() >= 2 && "minio".equals(type),
                    "高可用单体要求多副本及共享存储");
            String endpoint = environment.getRequiredProperty("eagle.storage.minio.endpoint");
            String bucket = environment.getRequiredProperty("eagle.file.bucket");
            Assert.state(!endpoint.isBlank() && endpoint.equals(declared.get("EAGLE_STORAGE_MINIO_ENDPOINT"))
                    && !bucket.isBlank() && bucket.equals(declared.get("EAGLE_FILE_BUCKET")),
                    "实际共享存储与容器声明不一致");
        }
    }
}
