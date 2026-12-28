import { onScopeDispose, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { getChatAudioCapabilities, transcribeChatAudio } from '@/api/chatAudio'
import { isRequestErrorHandled } from '@/utils/requestError'
import {
  canCaptureMobileAudioFile,
  captureMobileAudioFile,
  discardNativeAndroidVoiceRecording,
  hasMobileAudioInputSupport,
  requestMobileAudioStream,
  shouldPreferMobileAudioFileCapture,
  shouldUseMobileAudioFileCapture,
  shouldUseNativeAndroidVoiceRecorder,
  startNativeAndroidVoiceRecording,
  stopNativeAndroidVoiceRecording
} from '@/utils/mobileAudioRecording'

interface VoiceAttempt {
  contextKey: string
  inputBase: string
  controller: AbortController
}

interface ChatVoiceInputOptions {
  contextKey: () => string
  input: { value: string }
  isMobile: () => boolean
  onTranscript: () => void
}

/** Each recording owns its context from permission checks through the final ASR response. */
export function useChatVoiceInput(options: ChatVoiceInputOptions) {
  const isRecording = ref(false)
  const isTranscribing = ref(false)
  const isStartingRecording = ref(false)
  const isNativeVoiceRecorderStopping = ref(false)
  let activeAttempt: VoiceAttempt | null = null
  let recorder: MediaRecorder | null = null
  let stream: MediaStream | null = null
  let nativeRecording = false

  function isCurrent(attempt: VoiceAttempt): boolean {
    return activeAttempt === attempt && !attempt.controller.signal.aborted
      && attempt.contextKey === options.contextKey()
  }

  function releaseBrowserRecording() {
    if (recorder) {
      // Queued events from A must not read or reset B's recorder buffers.
      recorder.ondataavailable = null
      recorder.onstop = null
      recorder.onerror = null
      if (recorder.state !== 'inactive') recorder.stop()
      recorder = null
    }
    stream?.getTracks().forEach(track => track.stop())
    stream = null
  }

  function cancelRecording() {
    const previous = activeAttempt
    activeAttempt = null
    previous?.controller.abort()
    if (nativeRecording && previous) void stopNativeRecording(previous, true)
    releaseBrowserRecording()
    isRecording.value = false
    isTranscribing.value = false
  }

  watch(options.contextKey, cancelRecording, { flush: 'sync' })
  onScopeDispose(cancelRecording)

  async function ensureSupported(attempt: VoiceAttempt): Promise<boolean> {
    try {
      const config = await getChatAudioCapabilities(attempt.controller.signal)
      if (!isCurrent(attempt)) return false
      if (config.enabled) return true
      ElMessage.warning('语音服务未配置，请联系管理员')
    } catch (error) {
      if (isCurrent(attempt) && !isRequestErrorHandled(error)) {
        ElMessage.warning('暂时无法获取语音识别能力，请稍后再试')
      }
    }
    return false
  }

  async function transcribe(file: File | null, attempt: VoiceAttempt) {
    if (!isCurrent(attempt)) return
    if (!file) {
      ElMessage.warning('未采集到有效录音，请重试')
      return
    }
    isTranscribing.value = true
    try {
      const transcript = (await transcribeChatAudio(file, attempt.controller.signal)).trim()
      if (!isCurrent(attempt)) return
      if (!transcript) {
        ElMessage.warning('未识别到有效语音内容，请重试')
        return
      }
      options.input.value = attempt.inputBase ? `${attempt.inputBase}\n${transcript}` : transcript
      options.onTranscript()
      ElMessage.success('语音已转成文字，可继续编辑后发送')
    } catch (error) {
      if (isCurrent(attempt) && !isRequestErrorHandled(error)) {
        ElMessage.warning(error instanceof Error ? error.message : '语音识别失败，请稍后重试')
      }
    } finally {
      if (isCurrent(attempt)) isTranscribing.value = false
    }
  }

  async function stopNativeRecording(attempt: VoiceAttempt, discard = false) {
    if (!nativeRecording || isNativeVoiceRecorderStopping.value) return
    isRecording.value = false
    isNativeVoiceRecorderStopping.value = true
    let file: File | null = null
    try {
      file = await stopNativeAndroidVoiceRecording('chat-recording')
    } catch (error) {
      if (!discard && isCurrent(attempt)) ElMessage.warning('录音失败，请检查麦克风权限后重试')
      return
    } finally {
      nativeRecording = false
      isNativeVoiceRecorderStopping.value = false
    }
    if (!discard) await transcribe(file, attempt)
  }

  function stopRecording() {
    if (!activeAttempt) return
    if (nativeRecording) {
      void stopNativeRecording(activeAttempt)
    } else if (recorder && recorder.state !== 'inactive') {
      recorder.stop()
      isRecording.value = false
    }
  }

  async function startRecording() {
    if (isRecording.value || isTranscribing.value || isStartingRecording.value || isNativeVoiceRecorderStopping.value) return
    cancelRecording()
    const attempt: VoiceAttempt = {
      contextKey: options.contextKey(),
      inputBase: options.input.value.trim(),
      controller: new AbortController()
    }
    activeAttempt = attempt
    isStartingRecording.value = true
    try {
      if (shouldUseNativeAndroidVoiceRecorder()) {
        if (!(await ensureSupported(attempt))) return
        const started = await startNativeAndroidVoiceRecording()
        if (!isCurrent(attempt)) {
          if (started) await discardNativeAndroidVoiceRecording()
          return
        }
        if (!started) {
          ElMessage.warning('无法启动录音，请检查浏览器和麦克风权限')
          return
        }
        nativeRecording = true
        isRecording.value = true
        return
      }

      const mobile = options.isMobile()
      const hasAudioInput = mobile ? hasMobileAudioInputSupport() : Boolean(navigator.mediaDevices?.getUserMedia)
      const useFileCapture = shouldUseMobileAudioFileCapture({
        useMobileAudioApi: mobile,
        hasAudioInput,
        hasMediaRecorder: typeof MediaRecorder !== 'undefined',
        canCaptureAudioFile: canCaptureMobileAudioFile(),
        preferFileCapture: shouldPreferMobileAudioFileCapture()
      })
      if (useFileCapture) {
        const file = await captureMobileAudioFile()
        if (!file || !isCurrent(attempt) || !(await ensureSupported(attempt))) return
        isStartingRecording.value = false
        await transcribe(file, attempt)
        return
      }
      if (!(await ensureSupported(attempt))) return
      if (!hasAudioInput || typeof MediaRecorder === 'undefined') {
        ElMessage.warning(window.isSecureContext
          ? '当前浏览器不支持录音，请改用文字输入'
          : '浏览器录音需要通过 HTTPS 或 localhost 访问')
        return
      }
      const capturedStream = mobile
        ? await requestMobileAudioStream({ audio: true })
        : await navigator.mediaDevices.getUserMedia({ audio: true })
      if (!isCurrent(attempt)) {
        capturedStream.getTracks().forEach(track => track.stop())
        return
      }
      stream = capturedStream
      const mimeType = ['audio/webm;codecs=opus', 'audio/webm', 'audio/mp4']
        .find(type => typeof MediaRecorder.isTypeSupported === 'function' && MediaRecorder.isTypeSupported(type))
      const capturedRecorder = mimeType ? new MediaRecorder(stream, { mimeType }) : new MediaRecorder(stream)
      recorder = capturedRecorder
      const chunks: Blob[] = []
      capturedRecorder.ondataavailable = (event: BlobEvent) => {
        if (isCurrent(attempt) && event.data?.size > 0) chunks.push(event.data)
      }
      capturedRecorder.onstop = () => {
        if (!isCurrent(attempt)) return
        const type = capturedRecorder.mimeType || chunks[0]?.type || 'audio/webm'
        const extension = type.includes('mp4') ? 'm4a' : type.includes('wav') ? 'wav' : 'webm'
        const file = chunks.length ? new File(chunks, `chat-recording.${extension}`, { type }) : null
        releaseBrowserRecording()
        isRecording.value = false
        void transcribe(file, attempt)
      }
      capturedRecorder.onerror = () => {
        if (!isCurrent(attempt)) return
        cancelRecording()
        ElMessage.warning('录音失败，请检查麦克风权限后重试')
      }
      capturedRecorder.start()
      isRecording.value = true
    } catch (error) {
      if (isCurrent(attempt)) {
        cancelRecording()
        ElMessage.warning('无法启动录音，请检查浏览器和麦克风权限')
      }
    } finally {
      // Keep another native start from racing a pending permission/stop operation.
      isStartingRecording.value = false
    }
  }

  return { isRecording, isTranscribing, isStartingRecording, isNativeVoiceRecorderStopping, startRecording, stopRecording }
}
