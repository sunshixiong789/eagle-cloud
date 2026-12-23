package com.eagle.monolith.config;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.mock.env.MockEnvironment;

import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DeploymentContractVerifierTest {
    private final Map<String, Object> declared = new HashMap<>();
    private final MockEnvironment environment = new MockEnvironment() {
        @Override
        public Map<String, Object> getSystemEnvironment() {
            return declared;
        }
    };
    private final HikariDataSource pool = mock(HikariDataSource.class);

    private void check(DeploymentContract contract) throws SQLException {
        declared.putIfAbsent("EAGLE_DEPLOYMENT_SPEC", contract.spec());
        declared.putIfAbsent("EAGLE_DEPLOYMENT_REPLICAS", Integer.toString(contract.replicas()));
        declared.putIfAbsent("EAGLE_DEPLOYMENT_POOL", Integer.toString(contract.pool()));
        declared.putIfAbsent("EAGLE_DEPLOYMENT_ALLOCATED", Integer.toString(contract.allocated()));
        declared.putIfAbsent("EAGLE_DEPLOYMENT_SURGE", Integer.toString(contract.surge()));
        environment.setActiveProfiles("prod");
        when(pool.unwrap(HikariDataSource.class)).thenReturn(pool);
        when(pool.getMaximumPoolSize()).thenReturn(20);
        new DeploymentContractVerifier(contract, environment, pool).run(new DefaultApplicationArguments());
    }

    @Test
    @DisplayName("单机拒绝临时路径、多个副本和滚动并存")
    void shouldRejectDriftWhenUsingLocalVolume() {
        var lite = new DeploymentContract("lite", 1, 20, 20, 0);
        environment.setProperty("eagle.storage.type", "local");
        environment.setProperty("eagle.storage.local.base-path", "./data/eagle/storage");
        assertThatThrownBy(() -> check(lite)).isInstanceOf(IllegalStateException.class);
        environment.setProperty("eagle.storage.local.base-path", "/data/eagle/storage");
        assertThatCode(() -> check(lite)).doesNotThrowAnyException();
        assertThatThrownBy(() -> check(new DeploymentContract("lite", 2, 20, 40, 0)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> check(new DeploymentContract("lite", 1, 20, 40, 1)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("共享存储要求有效上限、实际连接池和滚动预算一致")
    void shouldCheckEffectivePoolAndStorageWhenClustered() {
        var ha = new DeploymentContract("ha", 3, 20, 80, 1);
        environment.setProperty("eagle.storage.type", "local");
        assertThatThrownBy(() -> check(ha)).isInstanceOf(IllegalStateException.class);
        environment.setProperty("eagle.storage.type", "minio");
        environment.setProperty("eagle.storage.minio.endpoint", "http://store");
        environment.setProperty("eagle.file.bucket", "shared");
        declared.put("EAGLE_STORAGE_MINIO_ENDPOINT", "http://store");
        declared.put("EAGLE_FILE_BUCKET", "shared");
        assertThatCode(() -> check(ha)).doesNotThrowAnyException();
        assertThatThrownBy(() -> check(new DeploymentContract("ha", 2, 20, 80, 1)))
                .hasMessageContaining("容器声明");
        environment.setProperty("eagle.file.bucket", "other");
        assertThatThrownBy(() -> check(ha)).hasMessageContaining("实际共享存储");
        assertThatThrownBy(() -> check(new DeploymentContract("ha", 3, 20, 79, 1)))
                .hasMessageContaining("预算");
        assertThatThrownBy(() -> check(new DeploymentContract("ha", 3, 10, 40, 1)))
                .hasMessageContaining("连接池");
        assertThatThrownBy(() -> check(new DeploymentContract("ha", 1, 20, 20, 0)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("生产环境缺失签收声明或混用 dev/local 配置时必须拒绝启动")
    void shouldRejectProdWithoutSpecOrWithDevProfile() {
        environment.setActiveProfiles("prod");
        assertThatThrownBy(() -> new DeploymentContractVerifier(
                new DeploymentContract(null, 1, 20, 20, 0), environment, pool)
                .run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class);

        environment.setActiveProfiles("prod", "dev");
        var lite = new DeploymentContract("lite", 1, 20, 20, 0);
        declared.put("EAGLE_DEPLOYMENT_SPEC", "lite");
        assertThatThrownBy(() -> new DeploymentContractVerifier(lite, environment, pool)
                .run(new DefaultApplicationArguments()))
                .hasMessageContaining("禁止同时激活开发或本地配置");

        environment.setActiveProfiles("dev");
        declared.clear();
        assertThatCode(() -> new DeploymentContractVerifier(
                new DeploymentContract(null, 1, 20, 20, 0), environment, pool)
                .run(new DefaultApplicationArguments()))
                .doesNotThrowAnyException();
    }
}
