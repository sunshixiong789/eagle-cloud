package com.eagle.gateway.controller;

import com.eagle.gateway.config.GatewayOpenApiConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@DisplayName("OpenApiProxyController")
class OpenApiProxyControllerTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName("未匹配到 alias 实例时返回 404")
    void shouldReturn404WhenAliasNotFound() {
        DiscoveryClient discoveryClient = mock(DiscoveryClient.class);
        when(discoveryClient.getServices()).thenReturn(List.of("system"));
        when(discoveryClient.getInstances("system")).thenReturn(List.of());

        OpenApiProxyController controller = new OpenApiProxyController(
                discoveryClient, RestClient.builder(), objectMapper);

        ResponseEntity<byte[]> response = controller.proxyApiDocs(
                "system", new MockHttpServletRequest("GET", "/v3/api-docs/system"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    @DisplayName("匹配实例时代理拉取文档并将 servers[0].url 改写为网关外部地址 + alias")
    void shouldProxyAndRewriteServers() {
        DiscoveryClient discoveryClient = mock(DiscoveryClient.class);
        ServiceInstance instance = new DefaultServiceInstance(
                "system-1", "system", "172.18.0.5", 8082, false,
                Map.of(GatewayOpenApiConfig.METADATA_KEY, "system"));
        when(discoveryClient.getServices()).thenReturn(List.of("system"));
        when(discoveryClient.getInstances("system")).thenReturn(List.of(instance));

        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://172.18.0.5:8082/v3/api-docs"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(
                        "{\"openapi\":\"3.0.1\",\"servers\":[{\"url\":\"http://172.18.0.5:8082\"}]}",
                        MediaType.APPLICATION_JSON));

        OpenApiProxyController controller = new OpenApiProxyController(discoveryClient, builder, objectMapper);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v3/api-docs/system");
        request.addHeader("X-Forwarded-Proto", "https");
        request.addHeader("X-Forwarded-Host", "api.eagle.com");

        ResponseEntity<byte[]> response = controller.proxyApiDocs("system", request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        JsonNode json = objectMapper.readTree(new String(response.getBody(), StandardCharsets.UTF_8));
        assertThat(json.path("servers").get(0).path("url").asString()).isEqualTo("https://api.eagle.com/system");
        server.verify();
    }
}
