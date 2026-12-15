package com.eagle.smoke;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicReference;

/** 仅在隔离的冒烟测试网络中回收最近一条短信，读取后立即清空。 */
public final class SmsWebhook {

    private SmsWebhook() {
    }

    public static void main(String[] args) throws IOException {
        var last = new AtomicReference<>(new byte[0]);
        var server = HttpServer.create(new InetSocketAddress(8080), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                if ("POST".equals(exchange.getRequestMethod())) {
                    last.set(exchange.getRequestBody().readAllBytes());
                    exchange.sendResponseHeaders(204, -1);
                } else {
                    byte[] body = last.getAndSet(new byte[0]);
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                }
            }
        });
        server.start();
    }
}
