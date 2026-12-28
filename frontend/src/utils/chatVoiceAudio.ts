export const CHAT_VOICE_SAMPLE_RATE = 16000
export const CHAT_VOICE_MAX_SECONDS = 300

/** Encode mono samples as signed 16-bit little-endian PCM in a WAV container. */
export function encodeChatVoiceWav(samples: Float32Array): ArrayBuffer {
  const buffer = new ArrayBuffer(44 + samples.length * 2)
  const view = new DataView(buffer)
  const text = (offset: number, value: string) => {
    for (let i = 0; i < value.length; i++) view.setUint8(offset + i, value.charCodeAt(i))
  }
  text(0, 'RIFF')
  view.setUint32(4, buffer.byteLength - 8, true)
  text(8, 'WAVE')
  text(12, 'fmt ')
  view.setUint32(16, 16, true)
  view.setUint16(20, 1, true)
  view.setUint16(22, 1, true)
  view.setUint32(24, CHAT_VOICE_SAMPLE_RATE, true)
  view.setUint32(28, CHAT_VOICE_SAMPLE_RATE * 2, true)
  view.setUint16(32, 2, true)
  view.setUint16(34, 16, true)
  text(36, 'data')
  view.setUint32(40, samples.length * 2, true)
  samples.forEach((sample, index) => {
    const value = Math.max(-1, Math.min(1, Number.isFinite(sample) ? sample : 0))
    view.setInt16(44 + index * 2, Math.round(value * (value < 0 ? 32768 : 32767)), true)
  })
  return buffer
}

export async function prepareChatVoiceAudio(file: File): Promise<File> {
  const legacyWindow = window as typeof window & {
    webkitAudioContext?: typeof AudioContext
    webkitOfflineAudioContext?: typeof OfflineAudioContext
  }
  const Context = window.AudioContext || legacyWindow.webkitAudioContext
  const OfflineContext = window.OfflineAudioContext || legacyWindow.webkitOfflineAudioContext
  if (!Context || !OfflineContext) throw new Error('当前设备不支持录音转换，请更换浏览器后重试')
  const context = new Context()
  try {
    const input = typeof file.arrayBuffer === 'function'
      ? await file.arrayBuffer()
      : await new Promise<ArrayBuffer>((resolve, reject) => {
          const reader = new FileReader()
          reader.onload = () => resolve(reader.result as ArrayBuffer)
          reader.onerror = () => reject(new Error('无法读取录音'))
          reader.readAsArrayBuffer(file)
        })
    // Callback form also works in older mobile WebViews.
    const audio = await new Promise<AudioBuffer>((resolve, reject) => {
      context.decodeAudioData(input, resolve, reject)
    })
    if (!audio.length || !Number.isFinite(audio.duration)) throw new Error('录音内容为空')
    if (audio.duration > CHAT_VOICE_MAX_SECONDS) throw new Error('语音输入最长支持 5 分钟')
    const renderer = new OfflineContext(1, Math.ceil(audio.duration * CHAT_VOICE_SAMPLE_RATE), CHAT_VOICE_SAMPLE_RATE)
    const source = renderer.createBufferSource()
    source.buffer = audio
    source.connect(renderer.destination)
    source.start()
    const mono = await renderer.startRendering()
    return new File([encodeChatVoiceWav(mono.getChannelData(0))], 'chat-voice.wav', { type: 'audio/wav' })
  } catch (error) {
    if (error instanceof Error && (error.message === '语音输入最长支持 5 分钟' || error.message === '录音内容为空')) {
      throw error
    }
    throw new Error('无法解码录音，请重新录制或改用 WAV 音频')
  } finally {
    await context.close().catch(() => {})
  }
}
