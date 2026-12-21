package com.eagle.smoke;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;

/** 一次性网络内的独立 Auth 入口。先探测再选路，发往认证服务的业务请求不重试。 */
public final class DrillAuthEntry {
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();

    private DrillAuthEntry() {}

    public static void main(String[] args) throws IOException {
        var server = HttpServer.create(new InetSocketAddress(9090), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", DrillAuthEntry::serve);
        server.start();
        System.out.println("internal entry ready");
    }

    private static boolean ready(String node) throws InterruptedException {
        var uri = URI.create("http://" + node + ":19090/actuator/health/readiness");
        try {
            return HTTP.send(HttpRequest.newBuilder(uri).timeout(Duration.ofMillis(900)).build(),
                    HttpResponse.BodyHandlers.discarding()).statusCode() == 200;
        } catch (IOException unavailable) {
            return false;
        }
    }

    private static void serve(HttpExchange exchange) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            if (!(("GET".equals(method) && "/oauth2/jwks".equals(path))
                    || ("POST".equals(method) && "/oauth2/token".equals(path)))) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            for (String node : List.of("auth", "auth-b")) {
                if (!ready(node)) {
                    continue;
                }
                var request = HttpRequest.newBuilder(URI.create("http://" + node + ":9090" + path))
                        .timeout(Duration.ofSeconds(5));
                for (String header : List.of("Authorization", "Content-Type", "Accept")) {
                    String value = exchange.getRequestHeaders().getFirst(header);
                    if (value != null) {
                        request.header(header, value);
                    }
                }
                if ("POST".equals(method)) {
                    request.POST(HttpRequest.BodyPublishers.ofByteArray(exchange.getRequestBody().readAllBytes()));
                }
                var response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
                exchange.getResponseHeaders().set("Content-Type",
                        response.headers().firstValue("Content-Type").orElse("application/json"));
                exchange.sendResponseHeaders(response.statusCode(), response.body().length);
                exchange.getResponseBody().write(response.body());
                System.out.printf("served %s %s %d%n", node, method, response.statusCode());
                return;
            }
            exchange.sendResponseHeaders(503, -1);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IOException("演练入口中断", ex);
        }
    }
}
