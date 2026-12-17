package com.eagle.smoke;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** 隔离网络内延迟返回的计数下游。 */
public final class LatencyBackend {

    private LatencyBackend() {}

    public static void main(String[] args) throws IOException {
        var counts = new ConcurrentHashMap<String, AtomicInteger>();
        var server = HttpServer.create(new InetSocketAddress(8080), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", exchange -> {
            try (exchange) {
                var path = exchange.getRequestURI().getPath();
                if (path.startsWith("/count/")) {
                    var count = counts.getOrDefault(path.substring(7), new AtomicInteger()).get();
                    byte[] bytes = Integer.toString(count).getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(200, bytes.length);
                    exchange.getResponseBody().write(bytes);
                    return;
                }
                if (path.startsWith("/delayed")) {
                    counts.computeIfAbsent(exchange.getRequestMethod(), key -> new AtomicInteger()).incrementAndGet();
                    try {
                        Thread.sleep(3500);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
                exchange.sendResponseHeaders(200, -1);
            }
        });
        server.start();
    }
}
