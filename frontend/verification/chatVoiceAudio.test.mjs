import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import ts from 'typescript'

const source = await readFile('src/utils/chatVoiceAudio.ts', 'utf8')
const compiled = ts.transpileModule(source, {
  compilerOptions: { module: ts.ModuleKind.ES2022, target: ts.ScriptTarget.ES2020 }
}).outputText
const { encodeChatVoiceWav, prepareChatVoiceAudio } = await import(
  'data:text/javascript;base64,' + Buffer.from(compiled).toString('base64')
)
const wav = encodeChatVoiceWav(new Float32Array([-2, -1, 0, 0.5, 1, 2, NaN]))
const header = new DataView(wav)
assert.equal(Buffer.from(wav).subarray(0, 4).toString(), 'RIFF')
assert.equal(header.getUint32(4, true), wav.byteLength - 8)
assert.equal(header.getUint16(22, true), 1)
assert.equal(header.getUint32(24, true), 16000)
assert.equal(header.getUint16(34, true), 16)
assert.deepEqual(Array.from({ length: 7 }, (_, i) => header.getInt16(44 + i * 2, true)),
  [-32768, -32768, 0, 16384, 32767, 32767, 0])

let closed = false
let renderSettings
class Decoder {
  decodeAudioData(_data, resolve) {
    resolve({ length: 48000, duration: 1, sampleRate: 48000, numberOfChannels: 2 })
  }
  async close() { closed = true }
}
globalThis.window = {
  AudioContext: Decoder,
  OfflineAudioContext: class {
    constructor(...args) { renderSettings = args }
    createBufferSource() { return { connect() {}, start() {} } }
    async startRendering() { return { getChannelData: () => new Float32Array(16000) } }
  }
}
const result = await prepareChatVoiceAudio(new File(['mock'], 'voice.webm', { type: 'audio/webm' }))
assert.deepEqual(renderSettings, [1, 16000, 16000])
assert.equal(result.type, 'audio/wav')
assert.equal(result.size, 32044)
assert.equal(closed, true)
closed = false
window.AudioContext = class extends Decoder {
  decodeAudioData(_data, resolve) { resolve({ length: 1, duration: 301 }) }
}
await assert.rejects(prepareChatVoiceAudio(new File(['mock'], 'voice.m4a')), /5 分钟/)
assert.equal(closed, true)
console.log('Chat voice WAV encoding, resampling and cleanup checks passed')
