package com.jinwoo.jobfit.domain.evaluation.client;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * OpenAI chat completions를 흉내 내는 로컬 스텁 서버. 실제 OpenAI를 호출하지 않고 응답 지연을 재현하기 위해 쓴다.
 * 포트 0(자동 할당)으로 띄우고, 테스트가 끝나면 반드시 {@link #close()}로 종료한다.
 */
public class OpenAiStubServer implements AutoCloseable {

    private final HttpServer server;
    private final ExecutorService executor;
    private final AtomicInteger requestCount = new AtomicInteger();

    private OpenAiStubServer(Duration responseDelay, String content) {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        executor = Executors.newCachedThreadPool();
        server.setExecutor(executor);
        server.createContext("/", exchange -> {
            requestCount.incrementAndGet();
            try {
                Thread.sleep(responseDelay.toMillis());
            } catch (InterruptedException e) {
                // close()가 지연 중인 핸들러를 끊은 경우. 응답 없이 종료한다.
                Thread.currentThread().interrupt();
                exchange.close();
                return;
            }
            byte[] body = chatCompletionBody(content).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
    }

    public static OpenAiStubServer respondingAfter(Duration responseDelay, String content) {
        return new OpenAiStubServer(responseDelay, content);
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions";
    }

    public int requestCount() {
        return requestCount.get();
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }

    private static String chatCompletionBody(String content) {
        String escaped = content.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
        return "{\"choices\":[{\"message\":{\"content\":\"" + escaped + "\"}}]}";
    }
}
