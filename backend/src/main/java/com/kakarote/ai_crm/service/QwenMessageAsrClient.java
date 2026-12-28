package com.kakarote.ai_crm.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kakarote.ai_crm.common.exception.BusinessException;
import com.kakarote.ai_crm.common.result.SystemCodeEnum;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

@Component
public class QwenMessageAsrClient {
    private final HttpClient httpClient;
    private final ObjectMapper json = new ObjectMapper();

    public QwenMessageAsrClient() {
        this(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build());
    }

    QwenMessageAsrClient(HttpClient httpClient) {
        this.httpClient = httpClient;
    }

    public String transcribe(URI endpoint, String apiKey, String model, byte[] pcm, Duration timeout) {
        String taskId = UUID.randomUUID().toString().replace("-", "");
        RecognitionListener listener = new RecognitionListener(taskId);
        WebSocket socket = null;
        CompletableFuture<WebSocket> connection = null;
        long deadline = System.nanoTime() + timeout.toNanos();
        try {
            connection = httpClient.newWebSocketBuilder()
                    .connectTimeout(Duration.ofSeconds(10))
                    .header("Authorization", "Bearer " + apiKey)
                    .buildAsync(endpoint, listener);
            socket = await(connection, deadline);
            await(socket.sendText(json.writeValueAsString(Map.of(
                    "header", Map.of("action", "run-task", "task_id", taskId, "streaming", "duplex"),
                    "payload", Map.of("task_group", "audio", "task", "asr", "function", "recognition",
                            "model", model, "input", Map.of(),
                            "parameters", Map.of("format", "pcm", "sample_rate", 16000,
                                    "intermediate_result_enabled", false)))), true), deadline);
            await(listener.started, deadline);
            for (int offset = 0; offset < pcm.length; offset += 3200) {
                if (listener.finished.isCompletedExceptionally()) await(listener.finished, deadline);
                await(socket.sendBinary(ByteBuffer.wrap(pcm, offset, Math.min(3200, pcm.length - offset)), true), deadline);
            }
            await(socket.sendText(json.writeValueAsString(Map.of(
                    "header", Map.of("action", "finish-task", "task_id", taskId, "streaming", "duplex"),
                    "payload", Map.of("input", Map.of()))), true), deadline);
            String result = await(listener.finished, deadline).trim();
            if (result.isEmpty()) throw failure("未识别到有效语音内容，请重试");
            return result;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw failure("语音识别已中断，请重试");
        } catch (BusinessException e) {
            throw e;
        } catch (ExecutionException e) {
            if (e.getCause() instanceof BusinessException business) throw business;
            throw failure("语音识别服务连接失败，请检查 API Key、服务地址及模型权限");
        } catch (java.util.concurrent.TimeoutException e) {
            throw failure("语音识别超时，请稍后重试");
        } catch (Exception e) {
            throw failure("语音识别失败，请稍后重试");
        } finally {
            if (socket != null) socket.abort();
            else if (connection != null) {
                connection.thenAccept(WebSocket::abort);
                connection.cancel(true);
            }
        }
    }

    private static <T> T await(CompletableFuture<T> future, long deadline) throws Exception {
        return future.get(Math.max(1, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
    }

    static BusinessException failure(String message) {
        return new BusinessException(SystemCodeEnum.SYSTEM_NO_VALID, message);
    }

    final class RecognitionListener implements WebSocket.Listener {
        final CompletableFuture<Void> started = new CompletableFuture<>();
        final CompletableFuture<String> finished = new CompletableFuture<>();
        private final String taskId;
        private final StringBuilder text = new StringBuilder();
        private final Map<Long, String> sentences = new TreeMap<>();

        RecognitionListener(String taskId) { this.taskId = taskId; }

        @Override public void onOpen(WebSocket socket) { socket.request(1); }

        @Override
        public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
            text.append(data);
            if (last) {
                try {
                    JsonNode event = json.readTree(text.toString());
                    text.setLength(0);
                    if (taskId.equals(event.path("header").path("task_id").asText())) {
                        switch (event.path("header").path("event").asText()) {
                            case "task-started" -> started.complete(null);
                            case "result-generated" -> {
                                JsonNode sentence = event.path("payload").path("output").path("sentence");
                                if (!sentence.path("heartbeat").asBoolean() && sentence.path("sentence_end").asBoolean()) {
                                    long id = sentence.has("sentence_id") ? sentence.path("sentence_id").asLong()
                                            : sentence.path("begin_time").asLong();
                                    sentences.put(id, sentence.path("text").asText(""));
                                }
                            }
                            case "task-finished" -> finished.complete(String.join("", sentences.values()));
                            case "task-failed" -> fail(failure("语音识别失败，请检查音频格式及模型调用权限"));
                            default -> { }
                        }
                    }
                } catch (Exception e) {
                    fail(failure("语音识别服务返回了无效结果"));
                }
            }
            socket.request(1);
            return CompletableFuture.completedFuture(null);
        }

        @Override public void onError(WebSocket socket, Throwable error) {
            fail(failure("语音识别连接异常，请稍后重试"));
        }

        @Override public CompletionStage<?> onClose(WebSocket socket, int statusCode, String reason) {
            if (!finished.isDone()) fail(failure("语音识别连接提前关闭，请重试"));
            return CompletableFuture.completedFuture(null);
        }

        private void fail(Throwable error) {
            started.completeExceptionally(error);
            finished.completeExceptionally(error);
        }
    }
}
