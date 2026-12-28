package com.kakarote.ai_crm.service;

import com.kakarote.ai_crm.ai.DynamicChatClientProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.time.Duration;

@Service
public class ChatAudioService {
    private final QwenMessageAsrClient client;
    private final DynamicChatClientProvider chatClientProvider;
    private final String apiKey;
    private final String baseUrl;
    private final String websocketUrl;
    private final String model;
    private final long timeoutSeconds;
    private static final int MAX_PCM_BYTES = 16000 * 2 * 300;

    public ChatAudioService(QwenMessageAsrClient client,
                           @Lazy DynamicChatClientProvider chatClientProvider,
                           @Value("${spring.ai.openai.api-key:}") String apiKey,
                           @Value("${spring.ai.openai.base-url:https://dashscope.aliyuncs.com/compatible-mode}") String baseUrl,
                           @Value("${chat.audio.model:qwen-audio-3.1-asr-flash-message}") String model,
                           @Value("${chat.audio.websocket-url:}") String websocketUrl,
                           @Value("${chat.audio.timeout-seconds:100}") long timeoutSeconds) {
        this.client = client;
        this.chatClientProvider = chatClientProvider;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.baseUrl = baseUrl;
        this.websocketUrl = websocketUrl;
        this.model = model;
        this.timeoutSeconds = Math.max(1, timeoutSeconds);
    }

    static URI resolveEndpoint(String baseUrl, String override) {
        if (override != null && !override.isBlank()) return URI.create(override.trim());
        URI base = URI.create(baseUrl.trim());
        return URI.create(("http".equals(base.getScheme()) ? "ws" : "wss") + "://"
                + base.getRawAuthority() + "/api-ws/v1/inference");
    }

    public Capabilities capabilities() {
        return new Capabilities(resolveCredentials() != null, model, 16000);
    }

    public String transcribe(MultipartFile file) {
        Credentials credentials = resolveCredentials();
        if (credentials == null) throw QwenMessageAsrClient.failure("语音服务未配置 API Key，请联系管理员");
        if (file == null || file.isEmpty()) throw QwenMessageAsrClient.failure("请先录制语音");
        if (file.getSize() > MAX_PCM_BYTES + 4096) throw QwenMessageAsrClient.failure("语音输入最长支持 5 分钟");
        byte[] pcm;
        try (var audio = AudioSystem.getAudioInputStream(new ByteArrayInputStream(file.getBytes()))) {
            AudioFormat format = audio.getFormat();
            if (format.getEncoding() != AudioFormat.Encoding.PCM_SIGNED || format.getChannels() != 1
                    || format.getSampleRate() != 16000 || format.getSampleSizeInBits() != 16 || format.isBigEndian()) {
                throw QwenMessageAsrClient.failure("请上传 16kHz 单声道 PCM WAV 音频");
            }
            pcm = audio.readNBytes(MAX_PCM_BYTES + 2);
        } catch (com.kakarote.ai_crm.common.exception.BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw QwenMessageAsrClient.failure("无法读取录音，请重新录制后重试");
        }
        if (pcm.length == 0 || pcm.length > MAX_PCM_BYTES) {
            throw QwenMessageAsrClient.failure("录音为空或超过 5 分钟，请重新录制");
        }
        return client.transcribe(credentials.endpoint(), credentials.apiKey(), model, pcm, Duration.ofSeconds(timeoutSeconds));
    }

    private Credentials resolveCredentials() {
        if (!apiKey.isBlank()) {
            return new Credentials(resolveEndpoint(baseUrl, websocketUrl), apiKey);
        }
        // Read through the same tenant-scoped path as chat; do not cache a tenant's key in this singleton.
        var runtimeConfig = chatClientProvider.getRuntimeConfigSnapshot("dashscope", null);
        // The provider resolver may fall back to another active provider when DashScope is absent.
        if (runtimeConfig == null || !"dashscope".equals(runtimeConfig.providerCode())
                || runtimeConfig.apiKey() == null || runtimeConfig.apiKey().isBlank()) {
            return null;
        }
        return new Credentials(resolveEndpoint(runtimeConfig.apiUrl(), websocketUrl), runtimeConfig.apiKey().trim());
    }

    private record Credentials(URI endpoint, String apiKey) {}

    public record Capabilities(boolean enabled, String model, int sampleRate) {}
}
