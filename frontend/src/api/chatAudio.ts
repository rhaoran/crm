import { get, upload } from '@/utils/request'
import { CanceledError } from 'axios'
import { prepareChatVoiceAudio } from '@/utils/chatVoiceAudio'

export interface ChatAudioCapabilities {
  enabled: boolean
  model: string
  sampleRate: number
}

export function getChatAudioCapabilities(signal?: AbortSignal): Promise<ChatAudioCapabilities> {
  return get('/chat/audio/capabilities', { signal })
}

export async function transcribeChatAudio(file: File, signal?: AbortSignal): Promise<string> {
  if (signal?.aborted) throw new CanceledError()
  const audio = await prepareChatVoiceAudio(file)
  if (signal?.aborted) throw new CanceledError()
  const data = new FormData()
  data.append('file', audio)
  return upload('/chat/audio/transcribe', data, { signal })
}
