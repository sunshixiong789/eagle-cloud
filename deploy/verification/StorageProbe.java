package com.eagle.system.file.infrastructure.storage;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** 使用实际客户端装配访问回环地址。仅供显式验收，不在默认单测中启动网络服务。 */
public final class StorageProbe {
    private static final CountDownLatch SLOW = new CountDownLatch(1);

    private static void respond(HttpExchange exchange) throws IOException {
        try (exchange) {
            String key = exchange.getRequestURI().getPath();
            boolean location = exchange.getRequestURI().getQuery() != null;
            if (key.endsWith("/slow") && !location) {
                SLOW.countDown();
                try {
                    Thread.sleep(15000);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            byte[] bytes = (location ? "<LocationConstraint>us-east-1</LocationConstraint>" : "ok")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", location ? "application/xml" : "text/plain");
            if (key.endsWith("/broken") && !location) {
                exchange.getResponseHeaders().add("Connection", "close");
                exchange.sendResponseHeaders(200, 65536);
                exchange.getResponseBody().write(new byte[32768]);
                exchange.getResponseBody().flush();
            } else {
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            server.setExecutor(workers);
            server.createContext("/", StorageProbe::respond);
            server.start();
            var settings = new ObjectStorageProperties();
            settings.getMinio().setEndpoint("http://127.0.0.1:" + server.getAddress().getPort());
            settings.getMinio().setAccessKey("fixture");
            settings.getMinio().setSecretKey(UUID.randomUUID().toString());
            var wiring = new FileStorageConfiguration();
            try (var client = wiring.minioClient(settings)) {
                var store = wiring.minioFileStorage(client);
                try (var warm = store.download("fixture", "blue/warm")) {
                    if (warm.readAllBytes().length != 2) {
                        throw new AssertionError("预热失败");
                    }
                }
                var slow = workers.submit(() -> {
                    long start = System.nanoTime();
                    try (var input = store.download("fixture", "red/slow")) {
                        throw new AssertionError("慢首包没有超时");
                    } catch (RuntimeException expected) {
                        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
                    }
                });
                if (!SLOW.await(3, TimeUnit.SECONDS)) {
                    throw new AssertionError("未触发慢首包");
                }
                long start = System.nanoTime();
                try (var other = store.download("fixture", "blue/ready")) {
                    if (other.readAllBytes().length != 2 || slow.isDone()) {
                        throw new AssertionError("其他租户被阻塞");
                    }
                }
                long otherMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
                long timeout = slow.get(12, TimeUnit.SECONDS);
                if (timeout < 4500 || timeout > 12000 || otherMs > 800) {
                    throw new AssertionError("首包超时或其他租户读取超预算 " + timeout + "/" + otherMs);
                }
                try (var broken = store.download("fixture", "red/broken")) {
                    if (broken.read() == -1) {
                        throw new AssertionError("未收到首段数据");
                    }
                    broken.readAllBytes();
                    throw new AssertionError("截断数据未拒绝");
                } catch (IOException expected) {
                    try (var recovered = store.download("fixture", "blue/recovered")) {
                        if (recovered.readAllBytes().length != 2) {
                            throw new AssertionError("中断后未恢复");
                        }
                    }
                }
                System.out.printf("slowMs=%d otherMs=%d truncated=rejected recovered=true%n", timeout, otherMs);
            } finally {
                server.stop(0);
                workers.shutdownNow();
            }
        }
    }
}
