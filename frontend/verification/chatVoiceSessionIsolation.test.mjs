import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { computed, effectScope } from 'vue'
import { createPinia } from 'pinia'
import ts from 'typescript'

const dataModule = source => 'data:text/javascript;base64,' + Buffer.from(source).toString('base64')
const storage = new Map()
globalThis.localStorage = {
  getItem: key => storage.get(key) ?? null,
  setItem: (key, value) => storage.set(key, value),
  removeItem: key => storage.delete(key)
}
const deferred = () => {
  let resolve, reject
  const promise = new Promise((yes, no) => { resolve = yes; reject = no })
  return { promise, resolve, reject }
}
const flush = async () => { for (let i = 0; i < 12; i++) await Promise.resolve() }

async function loadTypeScript(path, replacements) {
  let source = ts.transpileModule(await readFile(path, 'utf8'), {
    compilerOptions: { module: ts.ModuleKind.ES2022, target: ts.ScriptTarget.ES2020 }
  }).outputText
  for (const [name, replacement] of Object.entries({
    vue: import.meta.resolve('vue'), pinia: import.meta.resolve('pinia'), axios: import.meta.resolve('axios'), ...replacements
  })) {
    source = source.replaceAll(`from '${name}'`, `from '${replacement}'`).replaceAll(`from "${name}"`, `from '${replacement}'`)
  }
  return import(dataModule(source))
}

const chatApi = dataModule(`
  export const createSession = async () => 'created-session';
  export const getSessionList = async () => [];
  export const getMessageList = async () => [];
  export const deleteSession = async () => {};
  export const setSessionPinned = async () => {};
  export const getChatModelOptions = async () => [];
  export const getChatAppOptions = async () => [];
  export const sendMessageStream = () => {};
  export const sendMessageSync = async () => {};
`)
const { useChatStore } = await loadTypeScript('src/stores/chat.ts', {
  '@/api/chat': chatApi,
  '@/utils/chatStream': dataModule('export const isChatQuotaExhaustedError = () => false'),
  '@/utils/events': dataModule('export const appEvents = { emit() {} }; export const APP_EVENT = {}'),
  '@/utils/tenantStorage': dataModule('export const tenantStorageKey = key => key')
})

let mocks
globalThis.voiceSessionMocks = {
  call: (name, ...args) => mocks[name](...args),
  message: (type, message) => mocks.messages.push({ type, message })
}
const mobileMethods = [
  'canCaptureMobileAudioFile', 'captureMobileAudioFile', 'discardNativeAndroidVoiceRecording',
  'hasMobileAudioInputSupport', 'requestMobileAudioStream', 'shouldPreferMobileAudioFileCapture',
  'shouldUseMobileAudioFileCapture', 'shouldUseNativeAndroidVoiceRecorder',
  'startNativeAndroidVoiceRecording', 'stopNativeAndroidVoiceRecording'
]
const { useChatVoiceInput } = await loadTypeScript('src/composables/useChatVoiceInput.ts', {
  'element-plus': dataModule(`export const ElMessage = Object.fromEntries(['warning', 'success'].map(type =>
    [type, message => globalThis.voiceSessionMocks.message(type, message)]))`),
  '@/api/chatAudio': dataModule(`
    export const getChatAudioCapabilities = (...args) => globalThis.voiceSessionMocks.call('capabilities', ...args);
    export const transcribeChatAudio = (...args) => globalThis.voiceSessionMocks.call('transcribe', ...args);
  `),
  '@/utils/requestError': dataModule('export const isRequestErrorHandled = () => false'),
  '@/utils/mobileAudioRecording': dataModule(mobileMethods.map(name =>
    `export const ${name} = (...args) => globalThis.voiceSessionMocks.call('${name}', ...args);`).join('\n'))
})

class FakeRecorder {
  static instances = []
  static isTypeSupported() { return true }
  constructor(stream) {
    this.stream = stream
    this.mimeType = 'audio/webm'
    this.state = 'inactive'
    FakeRecorder.instances.push(this)
  }
  start() { this.state = 'recording' }
  stop() {
    this.state = 'inactive'
    const onData = this.ondataavailable
    const onStop = this.onstop
    queueMicrotask(() => {
      onData?.({ data: new Blob(['voice'], { type: this.mimeType }) })
      onStop?.()
    })
  }
}
globalThis.MediaRecorder = FakeRecorder
globalThis.window = { isSecureContext: true }
const makeStream = () => ({ closed: false, getTracks() { return [{ stop: () => { this.closed = true } }] } })
Object.defineProperty(globalThis, 'navigator', {
  configurable: true,
  value: { mediaDevices: { getUserMedia: (...args) => mocks.getUserMedia(...args) } }
})

const store = useChatStore(createPinia())
let scope, voice
function createVoice() {
  mocks = {
    requests: [], messages: [], mobile: false,
    capabilities: async () => ({ enabled: true }),
    getUserMedia: async () => makeStream(),
    canCaptureMobileAudioFile: () => true,
    captureMobileAudioFile: async () => null,
    discardNativeAndroidVoiceRecording: async () => {},
    hasMobileAudioInputSupport: () => true,
    requestMobileAudioStream: async () => makeStream(),
    shouldPreferMobileAudioFileCapture: () => false,
    shouldUseMobileAudioFileCapture: () => false,
    shouldUseNativeAndroidVoiceRecorder: () => false,
    startNativeAndroidVoiceRecording: async () => true,
    stopNativeAndroidVoiceRecording: async () => new File(['voice'], 'native.m4a'),
    transcribe: (file, signal) => {
      const request = { ...deferred(), file, signal }
      mocks.requests.push(request)
      // Deliberately ignore abort to exercise protection against an already completed response.
      return request.promise
    }
  }
  scope = effectScope()
  voice = scope.run(() => useChatVoiceInput({
    contextKey: () => store.composerContextKey,
    input: computed({ get: () => store.composerDraft, set: value => { store.composerDraft = value } }),
    isMobile: () => mocks.mobile,
    onTranscript: () => {}
  }))
}

// A is still being recognized when B opens. The late response and success notice stay out of B.
await store.selectSession('A')
createVoice()
await voice.startRecording()
voice.stopRecording()
await flush()
assert.equal(voice.isTranscribing.value, true)
const lateA = mocks.requests[0]
await store.selectSession('B')
store.composerDraft = 'B 的独立草稿'
assert.equal(lateA.signal.aborted, true)
assert.equal(voice.isTranscribing.value, false)
lateA.resolve('A 的迟到识别内容')
await flush()
assert.equal(store.composerDraft, 'B 的独立草稿')
assert.equal(mocks.messages.length, 0)

// Completed transcripts belong to A's draft and reappear only when A is selected again.
await store.selectSession('A')
await voice.startRecording()
voice.stopRecording()
await flush()
mocks.requests[1].resolve('A 的语音草稿')
await flush()
assert.equal(store.composerDraft, 'A 的语音草稿')
await store.selectSession('B')
assert.equal(store.composerDraft, 'B 的独立草稿')
await store.selectSession('A')
assert.equal(store.composerDraft, 'A 的语音草稿')
store.composerDraft = ''
assert.equal(store.getComposerDraft('B'), 'B 的独立草稿')

// Leaving an active recorder releases A's microphone; queued A events cannot stop B's recorder.
await voice.startRecording()
const recorderA = FakeRecorder.instances.at(-1)
const oldData = recorderA.ondataavailable
const oldStop = recorderA.onstop
await store.selectSession('B')
assert.equal(recorderA.stream.closed, true)
assert.equal(recorderA.state, 'inactive')
await voice.startRecording()
oldData({ data: new Blob(['old A chunk']) })
oldStop()
assert.equal(voice.isRecording.value, true)
assert.equal(FakeRecorder.instances.at(-1).state, 'recording')
assert.equal(mocks.requests.length, 2)
scope.stop()

// Permission checks resolving after A -> B -> A remain invalid even though the ID matches again.
createVoice()
await store.selectSession('A')
const permission = deferred()
mocks.getUserMedia = () => permission.promise
const pendingStart = voice.startRecording()
await flush()
await store.selectSession('B')
await store.selectSession('A')
const lateStream = makeStream()
permission.resolve(lateStream)
await pendingStart
assert.equal(lateStream.closed, true)
assert.equal(voice.isRecording.value, false)
scope.stop()

// Leaving the component cancels a pending recognition and suppresses its late error.
createVoice()
await voice.startRecording()
voice.stopRecording()
await flush()
const unmountedRequest = mocks.requests[0]
const beforeUnmount = store.composerDraft
scope.stop()
assert.equal(unmountedRequest.signal.aborted, true)
unmountedRequest.reject(new Error('old request failed'))
await flush()
assert.equal(store.composerDraft, beforeUnmount)
assert.equal(mocks.messages.length, 0)

// A late disabled-capability response must not display a warning in B or open its microphone.
createVoice()
const capabilities = deferred()
mocks.capabilities = () => capabilities.promise
const pendingCapabilities = voice.startRecording()
await store.selectSession('B')
capabilities.resolve({ enabled: false })
await pendingCapabilities
assert.equal(mocks.messages.length, 0)
assert.equal(voice.isRecording.value, false)
scope.stop()

// Mobile file capture and native stop callbacks are bound to the original context too.
createVoice()
await store.selectSession('A')
mocks.mobile = true
mocks.shouldUseMobileAudioFileCapture = () => true
const capture = deferred()
mocks.captureMobileAudioFile = () => capture.promise
const pendingCapture = voice.startRecording()
await store.selectSession('B')
capture.resolve(new File(['voice'], 'captured.wav'))
await pendingCapture
assert.equal(mocks.requests.length, 0)
scope.stop()
createVoice()
mocks.shouldUseNativeAndroidVoiceRecorder = () => true
const nativeStop = deferred()
mocks.stopNativeAndroidVoiceRecording = () => nativeStop.promise
await voice.startRecording()
voice.stopRecording()
await store.selectSession('A')
nativeStop.resolve(new File(['voice'], 'native.m4a'))
await flush()
assert.equal(mocks.requests.length, 0)
assert.equal(voice.isNativeVoiceRecorderStopping.value, false)
scope.stop()

// Two new-chat actions without a server session ID must still have different identities.
createVoice()
store.beginNewSessionDraft()
store.composerDraft = '上一条新会话的草稿'
const firstNewKey = store.composerContextKey
await voice.startRecording()
voice.stopRecording()
await flush()
const lateNew = mocks.requests[0]
store.beginNewSessionDraft()
assert.notEqual(store.composerContextKey, firstNewKey)
assert.equal(store.composerDraft, '')
lateNew.resolve('旧新会话的识别结果')
await flush()
assert.equal(store.composerDraft, '')
scope.stop()

// Cancellation while decoding must prevent uploading old audio even before Axios is called.
const decode = deferred()
let uploads = 0
globalThis.voiceApiMocks = { decode: () => decode.promise, upload: () => { uploads++; return Promise.resolve('text') } }
const audioApi = await loadTypeScript('src/api/chatAudio.ts', {
  '@/utils/request': dataModule(`export const get = async () => ({});
    export const upload = (...args) => globalThis.voiceApiMocks.upload(...args)`),
  '@/utils/chatVoiceAudio': dataModule('export const prepareChatVoiceAudio = () => globalThis.voiceApiMocks.decode()')
})
const controller = new AbortController()
const pendingUpload = audioApi.transcribeChatAudio(new File(['voice'], 'old.webm'), controller.signal)
controller.abort()
decode.resolve(new File(['pcm'], 'converted.wav'))
await assert.rejects(pendingUpload, error => error.code === 'ERR_CANCELED')
assert.equal(uploads, 0)

console.log('Chat voice session isolation, late callbacks, draft restoration and cancellation checks passed')
