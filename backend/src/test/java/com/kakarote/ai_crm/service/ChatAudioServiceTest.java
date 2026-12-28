package com.kakarote.ai_crm.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kakarote.ai_crm.ai.AiMode;
import com.kakarote.ai_crm.ai.DynamicChatClientProvider;
import com.kakarote.ai_crm.common.exception.BusinessException;
import com.kakarote.ai_crm.common.tenant.TenantContextHolder;
import com.kakarote.ai_crm.entity.PO.SystemConfig;
import com.kakarote.ai_crm.mapper.SystemConfigMapper;
import io.netty.handler.codec.http.websocketx.BinaryWebSocketFrame;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketFrame;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Flux;
import reactor.netty.http.server.HttpServer;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ChatAudioServiceTest {
    private final ObjectMapper json = new ObjectMapper();
    private final DynamicChatClientProvider chatClientProvider = mock(DynamicChatClientProvider.class);
    private static final String MODEL = "qwen-audio-3.1-asr-flash-message";

    private MockMultipartFile wav(int rate) {
        byte[] samples = new byte[6400];
        var data = ByteBuffer.allocate(44 + samples.length).order(ByteOrder.LITTLE_ENDIAN);
        data.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + samples.length);
        data.put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16).putShort((short) 1).putShort((short) 1);
        data.putInt(rate).putInt(rate * 2).putShort((short) 2).putShort((short) 16);
        data.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(samples.length).put(samples);
        return new MockMultipartFile("file", "voice.wav", "audio/wav", data.array());
    }

    private TextWebSocketFrame event(String task, String name, Object payload) {
        try {
            return new TextWebSocketFrame(json.writeValueAsString(Map.of(
                    "header", Map.of("task_id", task, "event", name), "payload", payload)));
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    private TextWebSocketFrame sentence(String task, int id, String text, boolean end, boolean heartbeat) {
        return event(task, "result-generated", Map.of("output", Map.of("sentence", Map.of(
                "sentence_id", id, "text", text, "sentence_end", end, "heartbeat", heartbeat))));
    }

    @Test void sendsServerKeyAndPcmAfterTaskStartedThenCollectsOnlyFinalSentences() {
        var bytes = new AtomicInteger();
        var task = new AtomicReference<String>();
        var authentication = new AtomicReference<String>();
        var server = HttpServer.create().host("127.0.0.1").port(0).route(routes ->
                routes.ws("/api-ws/v1/inference", (input, output) -> {
                    authentication.set(input.headers().get("Authorization"));
                    return output.sendObject(input.receiveFrames().concatMap(frame -> {
                        if (frame instanceof BinaryWebSocketFrame binary) {
                            assertThat(task.get()).isNotBlank();
                            bytes.addAndGet(binary.content().readableBytes());
                            return Flux.<WebSocketFrame>empty();
                        }
                        if (!(frame instanceof TextWebSocketFrame text)) return Flux.<WebSocketFrame>empty();
                        try {
                            var request = json.readTree(text.text());
                            if ("run-task".equals(request.path("header").path("action").asText())) {
                                task.set(request.path("header").path("task_id").asText());
                                assertThat(request.path("payload").path("model").asText()).isEqualTo(MODEL);
                                assertThat(request.path("payload").path("parameters").path("sample_rate").asInt()).isEqualTo(16000);
                                assertThat(request.path("payload").path("parameters").path("format").asText()).isEqualTo("pcm");
                                return Flux.just(event(task.get(), "task-started", Map.of()),
                                        sentence(task.get(), 1, "不保留中间文本", false, false));
                            }
                            assertThat(bytes.get()).isEqualTo(6400);
                            return Flux.just(sentence(task.get(), 2, "世界。", true, false),
                                    sentence(task.get(), 1, "你好，", true, false),
                                    sentence(task.get(), 1, "你好，", true, false),
                                    sentence(task.get(), 0, "心跳", true, true),
                                    event(task.get(), "task-finished", Map.of()));
                        } catch (Exception e) { return Flux.<WebSocketFrame>error(e); }
                    })).then();
                })).bindNow();
        try {
            var service = new ChatAudioService(new QwenMessageAsrClient(), chatClientProvider, "test-server-key",
                    "http://127.0.0.1:" + server.port() + "/api/v1", MODEL, "", 5);
            assertThat(service.transcribe(wav(16000))).isEqualTo("你好，世界。");
            assertThat(authentication.get()).isEqualTo("Bearer test-server-key");
            assertThat(json.writeValueAsString(service.capabilities())).doesNotContain("test-server-key");
        } catch (Exception e) { throw new AssertionError(e); }
        finally { server.disposeNow(); }
    }

    @Test void rejectsWrongSampleRateAndMissingCredentialsBeforeCallingProvider() {
        var client = mock(QwenMessageAsrClient.class);
        var service = new ChatAudioService(client, chatClientProvider, "key", "https://cn-beijing.maas.qianwenaiapi.com/api/v1", MODEL, "", 5);
        assertThatThrownBy(() -> service.transcribe(wav(48000))).isInstanceOf(BusinessException.class).hasMessageContaining("16kHz");
        var unconfigured = new ChatAudioService(client, chatClientProvider, "", "https://example.test", MODEL, "", 5);
        assertThat(unconfigured.capabilities().enabled()).isFalse();
        assertThatThrownBy(() -> unconfigured.transcribe(wav(16000))).hasMessageContaining("API Key");
        verifyNoInteractions(client);
        assertThat(ChatAudioService.resolveEndpoint("https://cn-beijing.maas.qianwenaiapi.com/api/v1", "").toString())
                .isEqualTo("wss://cn-beijing.maas.qianwenaiapi.com/api-ws/v1/inference");
    }

    @Test void reusesSavedDashscopeKeyAndAddressWhenYamlIsEmptyEvenIfAnotherProviderIsActive() throws Exception {
        var mapper = mock(SystemConfigMapper.class);
        var provider = new DynamicChatClientProvider();
        ReflectionTestUtils.setField(provider, "systemConfigMapper", mapper);
        String providers = json.writeValueAsString(Map.of(
                "openai", Map.of("apiUrl", "https://api.openai.com", "apiKey", "unrelated-key", "model", "gpt-5"),
                "dashscope", Map.of("apiUrl", "https://cn-beijing.maas.qianwenaiapi.com/api/v1",
                        "apiKey", "saved-dashscope-key", "model", "qwen4-max")));
        when(mapper.selectList(any())).thenReturn(List.of(config("ai_provider", "openai"),
                config("ai_provider_configs", providers)));
        var client = mock(QwenMessageAsrClient.class);
        when(client.transcribe(any(), anyString(), anyString(), any(), any())).thenReturn("读取已有配置成功");
        var service = new ChatAudioService(client, provider, "", "https://unused-yaml.example", MODEL, "", 5);

        assertThat(service.capabilities().enabled()).isTrue();
        assertThat(json.writeValueAsString(service.capabilities())).doesNotContain("saved-dashscope-key", "unrelated-key");
        assertThat(service.transcribe(wav(16000))).isEqualTo("读取已有配置成功");
        verify(client).transcribe(eq(URI.create("wss://cn-beijing.maas.qianwenaiapi.com/api-ws/v1/inference")),
                eq("saved-dashscope-key"), eq(MODEL), any(), eq(Duration.ofSeconds(5)));
    }

    @Test void readsCredentialsForEachTenantRequestInsteadOfCachingTheFirstTenantKey() {
        when(chatClientProvider.getRuntimeConfigSnapshot("dashscope", null)).thenAnswer(call -> {
            long tenant = TenantContextHolder.requireTenantId();
            return snapshot("dashscope", "https://tenant" + tenant + ".example/api/v1", "tenant-" + tenant + "-key");
        });
        var client = mock(QwenMessageAsrClient.class);
        when(client.transcribe(any(), anyString(), anyString(), any(), any())).thenReturn("你好");
        var service = new ChatAudioService(client, chatClientProvider, "", "https://unused-yaml.example", MODEL, "", 5);
        try (var scope = TenantContextHolder.use(101L, 1001L)) {
            assertThat(service.capabilities().enabled()).isTrue();
            service.transcribe(wav(16000));
        }
        try (var scope = TenantContextHolder.use(202L, 2002L)) {
            service.transcribe(wav(16000));
        }
        verify(client).transcribe(eq(URI.create("wss://tenant101.example/api-ws/v1/inference")),
                eq("tenant-101-key"), eq(MODEL), any(), any());
        verify(client).transcribe(eq(URI.create("wss://tenant202.example/api-ws/v1/inference")),
                eq("tenant-202-key"), eq(MODEL), any(), any());
    }

    @Test void keepsYamlCredentialsFirstAndNeverUsesAnUnrelatedProviderKey() {
        var client = mock(QwenMessageAsrClient.class);
        when(client.transcribe(any(), anyString(), anyString(), any(), any())).thenReturn("你好");
        var configured = new ChatAudioService(client, chatClientProvider, "yaml-key", "https://yaml.example/api/v1",
                MODEL, "wss://voice.example/custom", 5);
        assertThat(configured.capabilities().enabled()).isTrue();
        configured.transcribe(wav(16000));
        verify(client).transcribe(eq(URI.create("wss://voice.example/custom")), eq("yaml-key"), eq(MODEL), any(), any());
        verifyNoInteractions(chatClientProvider);

        when(chatClientProvider.getRuntimeConfigSnapshot("dashscope", null))
                .thenReturn(snapshot("openai", "https://api.openai.com", "unrelated-key"));
        var unconfigured = new ChatAudioService(client, chatClientProvider, "", "https://unused-yaml.example", MODEL, "", 5);
        assertThat(unconfigured.capabilities().enabled()).isFalse();
        assertThatThrownBy(() -> unconfigured.transcribe(wav(16000))).hasMessageContaining("API Key");
        verifyNoMoreInteractions(client);
    }

    private SystemConfig config(String key, String value) {
        var config = new SystemConfig();
        config.setConfigKey(key);
        config.setConfigValue(value);
        return config;
    }

    private DynamicChatClientProvider.AiRuntimeConfigSnapshot snapshot(String provider, String url, String key) {
        return new DynamicChatClientProvider.AiRuntimeConfigSnapshot(provider, url, key, "text-model", null, null, AiMode.CUSTOM);
    }

    @Test void handlesFailureFragmentsAndPrematureCloseWithoutReturningPartialText() {
        var client = new QwenMessageAsrClient();
        var socket = mock(java.net.http.WebSocket.class);
        var listener = client.new RecognitionListener("task");
        String failure = event("task", "task-failed", Map.of()).text();
        listener.onText(socket, failure.substring(0, 12), false);
        assertThat(listener.finished).isNotDone();
        listener.onText(socket, failure.substring(12), true);
        assertThat(listener.finished).isCompletedExceptionally();
        assertThat(listener.started).isCompletedExceptionally();
        var closed = client.new RecognitionListener("closed");
        closed.onClose(socket, 1006, "closed");
        assertThat(closed.finished).isCompletedExceptionally();
    }

    @Test void timesOutWhenProviderDoesNotAcknowledgeTask() {
        var server = HttpServer.create().host("127.0.0.1").port(0).route(routes ->
                routes.ws("/api-ws/v1/inference", (input, output) -> input.receive().then())).bindNow();
        try {
            var service = new ChatAudioService(new QwenMessageAsrClient(), chatClientProvider, "test-key",
                    "http://127.0.0.1:" + server.port(), MODEL, "", 1);
            assertThatThrownBy(() -> service.transcribe(wav(16000))).hasMessageContaining("超时");
        } finally { server.disposeNow(); }
    }
}
