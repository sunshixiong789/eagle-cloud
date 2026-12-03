package com.eagle.gateway;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class EagleGatewayApplicationTests {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final HttpClient HTTP_CLIENT = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    private URI url(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    @Test
    @DisplayName("上下文加载后健康检查、内部路径拦截、CORS 预检、安全头与熔断降级端到端生效")
    void verifiesGatewayServletChainAndRoutes() throws IOException, InterruptedException {
        HttpResponse<String> health = HTTP_CLIENT.send(
                HttpRequest.newBuilder(url("/actuator/health")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(health.statusCode()).isEqualTo(200);
        assertThat(health.headers().allValues("X-Request-Id")).hasSize(1);
        assertThat(health.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
        assertThat(health.headers().firstValue("X-Frame-Options")).contains("SAMEORIGIN");

        HttpResponse<String> blockedInternal = HTTP_CLIENT.send(
                HttpRequest.newBuilder(url("/auth/internal/ping")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(blockedInternal.statusCode()).isEqualTo(403);
        JsonNode internalJson = OBJECT_MAPPER.readTree(blockedInternal.body());
        assertThat(internalJson.path("status").asInt()).isEqualTo(403);
        assertThat(internalJson.path("path").asString()).isEqualTo("/auth/internal/ping");

        HttpResponse<String> blockedActuator = HTTP_CLIENT.send(
                HttpRequest.newBuilder(url("/system/actuator/prometheus")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(blockedActuator.statusCode()).isEqualTo(403);

        HttpResponse<String> preflight = HTTP_CLIENT.send(
                HttpRequest.newBuilder(url("/system/users"))
                        .header("Origin", "https://frontend.example.com")
                        .header("Access-Control-Request-Method", "GET")
                        .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(preflight.statusCode()).isEqualTo(200);
        assertThat(preflight.headers().firstValue("Access-Control-Allow-Origin"))
                .contains("https://frontend.example.com");

        HttpResponse<String> fallback = HTTP_CLIENT.send(
                HttpRequest.newBuilder(url("/fallback/system")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(fallback.statusCode()).isEqualTo(502);
        JsonNode fallbackJson = OBJECT_MAPPER.readTree(fallback.body());
        assertThat(fallbackJson.path("status").asInt()).isEqualTo(502);

        HttpResponse<String> noInstance = HTTP_CLIENT.send(
                HttpRequest.newBuilder(url("/system/users")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(noInstance.statusCode()).isEqualTo(503);
        JsonNode noInstanceJson = OBJECT_MAPPER.readTree(noInstance.body());
        assertThat(noInstanceJson.path("status").asInt()).isEqualTo(503);
        assertThat(noInstanceJson.path("path").asString()).isEqualTo("/system/users");
    }
}
