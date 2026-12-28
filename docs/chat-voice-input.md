# AI 会话语音输入

普通 AI 会话和项目会话使用 `qwen-audio-3.1-asr-flash-message` 识别录音。输入框为空时，点击麦克风开始录音，再次点击停止；识别文字填入输入框，确认或编辑后发送。聊天回复仍使用用户选择的聊天模型。

输入草稿按会话独立保存，已识别的文字只会在原会话中恢复。切换会话或离开页面时会停止录音并取消未完成的识别，旧的录音事件、权限回调和识别结果不会填入其他会话。项目与项目任务也分别保存草稿。

## 配置

语音识别优先读取运行中的 `spring.ai.openai.api-key`。该值为空时，复用当前租户在系统设置中已保存的「阿里云百炼 / 通义千问」Key 和地址，即使当前聊天选用了其他服务商。无需重复配置 Key，也不会将 Key 返回前端。仓库默认 yml 通过 `OPENAI_API_KEY` 注入全局 Key，部署时沿用现有配置。

语音状态检查和识别接口使用同一条配置读取路径，按请求读取当前租户的配置；在系统设置中更新百炼 Key 后无需重启。若 yml 和当前租户均未配置百炼 Key，才会提示语音服务未配置。其他服务商的 Key 不会被用于此语音模型。

```yaml
chat:
  audio:
    model: qwen-audio-3.1-asr-flash-message
    websocket-url: ${CHAT_AUDIO_WEBSOCKET_URL:}
    timeout-seconds: 100
```

未指定 `websocket-url` 时，后端沿用 Key 所属配置的主机和端口：使用 yml Key 时读取 `spring.ai.openai.base-url`，使用租户百炼 Key 时读取该百炼配置的 API 地址。后端将路径替换为 `/api-ws/v1/inference`，通过 WSS 调用。若部署所用网关需要独立语音地址，可设置 `CHAT_AUDIO_WEBSOCKET_URL`。现有 Key 需要拥有该模型的调用权限。

## 数据处理与接口

前端将浏览器或 Android 录音转换为 16kHz、单声道、16-bit PCM WAV，最长支持 5 分钟。后端验证音频格式，以 WebSocket 二进制帧发送 PCM，等待任务结束后返回最终识别文本；中间结果和心跳不填入输入框。录音不会由此接口写入业务文件库。

- `GET /chat/audio/capabilities`：返回是否配置 Key、语音模型和采样率。
- `POST /chat/audio/transcribe`：multipart 表单字段 `file`，返回识别文本。

两个接口均要求登录，使用聊天接口的认证规则。麦克风采集需要浏览器授权，桌面浏览器通常要求 HTTPS 或 localhost。

接入协议参考：[千问 WebSocket 接入指南](https://platform.qianwenai.com/docs/api-reference/speech-recognition/qwen-asr-message/websocket-api)、[客户端事件](https://platform.qianwenai.com/docs/api-reference/speech-recognition/qwen-asr-message/client-events)、[服务端事件](https://platform.qianwenai.com/docs/api-reference/speech-recognition/qwen-asr-message/server-events)。

## 验证

在 `backend/` 使用 Java 21 执行 `mvn -Dtest=ChatAudioServiceTest test`。测试只连接本机模拟 WebSocket，不加载 Spring 上下文，不访问业务数据库或真实模型。

在 `frontend/` 执行 `node verification/chatVoiceAudio.test.mjs`，验证 WAV 编码、采样转换参数、时长限制和音频资源释放。

执行 `node verification/chatVoiceSessionIsolation.test.mjs`，验证会话切换、草稿恢复、迟到的浏览器/移动端回调、连续新建会话以及解码阶段的取消处理。
