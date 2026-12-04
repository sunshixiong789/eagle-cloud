package com.eagle.http.client.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.client.RestClient;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * {@link EagleRestServiceClientFactory} 单元测试。
 *
 * @author eagle
 */
class EagleRestServiceClientFactoryTest {

    @Test
    @DisplayName("固定地址代理使用普通客户端、展开路径变量并读取响应")
    void shouldInvokeDeclarativeInterfaceWhenBaseUrlIsConfigured() {
        RestClient.Builder directBuilder = RestClient.builder();
        RestClient.Builder balancedBuilder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(directBuilder).build();
        MockRestServiceServer.bindTo(balancedBuilder).build();
        EagleRestServiceClientFactory factory = new EagleRestServiceClientFactory(directBuilder, balancedBuilder, null);
        server.expect(requestTo("http://inventory.example/api/items/42"))
                .andRespond(withSuccess("stock-available", MediaType.TEXT_PLAIN));

        InventoryClient client = factory.createClient(InventoryClient.class, "http://inventory.example");

        assertThat(client.getItem(42L)).isEqualTo("stock-available");
        server.verify();
    }

    @ParameterizedTest
    @CsvSource({
            "eagle-inventory-server, http://eagle-inventory-server",
            "http://eagle-inventory-server, http://eagle-inventory-server",
            "https://eagle-inventory-server, https://eagle-inventory-server"
    })
    @DisplayName("负载均衡代理为裸服务 ID 补充 HTTP 并保留显式协议")
    void shouldInvokeBalancedClientWhenServiceAddressIsConfigured(String serviceId, String expectedBaseUrl) {
        RestClient.Builder directBuilder = RestClient.builder();
        RestClient.Builder balancedBuilder = RestClient.builder();
        MockRestServiceServer.bindTo(directBuilder).build();
        MockRestServiceServer server = MockRestServiceServer.bindTo(balancedBuilder).build();
        EagleRestServiceClientFactory factory = new EagleRestServiceClientFactory(directBuilder, balancedBuilder, null);
        server.expect(requestTo(expectedBaseUrl + "/api/items/42"))
                .andRespond(withSuccess("stock-available", MediaType.TEXT_PLAIN));

        InventoryClient client = factory.createLoadBalancedClient(InventoryClient.class, serviceId);

        assertThat(client.getItem(42L)).isEqualTo("stock-available");
        server.verify();
    }

    @HttpExchange("/api/items")
    interface InventoryClient {

        @GetExchange("/{id}")
        String getItem(@PathVariable("id") Long id);
    }
}
