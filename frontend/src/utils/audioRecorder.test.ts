import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { startRecording } from './audioRecorder'

let trackStop: ReturnType<typeof vi.fn>
let closeMock: ReturnType<typeof vi.fn<() => Promise<void>>>
let addModuleMock: ReturnType<typeof vi.fn<(...args: unknown[]) => Promise<void>>>
let getUserMediaMock: ReturnType<typeof vi.fn>
let createObjectUrlMock: ReturnType<typeof vi.fn>
let revokeObjectUrlMock: ReturnType<typeof vi.fn>
let urlDescriptors: {
  create: PropertyDescriptor | undefined
  revoke: PropertyDescriptor | undefined
}

class FakeAudioContext {
  sampleRate = 48_000
  destination = {}
  audioWorklet = { addModule: (...args: unknown[]) => addModuleMock(...args) }
  createMediaStreamSource = vi.fn(() => ({ connect: vi.fn() }))
  createGain = vi.fn(() => ({ gain: { value: 0 }, connect: vi.fn() }))
  close = () => closeMock()
}

beforeEach(() => {
  trackStop = vi.fn()
  closeMock = vi.fn().mockResolvedValue(undefined)
  addModuleMock = vi.fn().mockResolvedValue(undefined)
  getUserMediaMock = vi.fn().mockResolvedValue({
    getTracks: () => [{ stop: trackStop }],
  })
  createObjectUrlMock = vi.fn(() => 'blob:worklet')
  revokeObjectUrlMock = vi.fn()
  urlDescriptors = {
    create: Object.getOwnPropertyDescriptor(URL, 'createObjectURL'),
    revoke: Object.getOwnPropertyDescriptor(URL, 'revokeObjectURL'),
  }
  Object.defineProperty(URL, 'createObjectURL', {
    configurable: true,
    writable: true,
    value: createObjectUrlMock,
  })
  Object.defineProperty(URL, 'revokeObjectURL', {
    configurable: true,
    writable: true,
    value: revokeObjectUrlMock,
  })
  vi.stubGlobal('navigator', {
    mediaDevices: { getUserMedia: getUserMediaMock },
  })
  vi.stubGlobal('AudioContext', FakeAudioContext)
  vi.stubGlobal(
    'AudioWorkletNode',
    vi.fn(function () {
      throw new Error('worklet node failed')
    }),
  )
})

afterEach(() => {
  vi.unstubAllGlobals()
  if (urlDescriptors.create) {
    Object.defineProperty(URL, 'createObjectURL', urlDescriptors.create)
  } else {
    Reflect.deleteProperty(URL, 'createObjectURL')
  }
  if (urlDescriptors.revoke) {
    Object.defineProperty(URL, 'revokeObjectURL', urlDescriptors.revoke)
  } else {
    Reflect.deleteProperty(URL, 'revokeObjectURL')
  }
})

describe('startRecording 初始化失败清理', () => {
  it('addModule 失败时停止麦克风轨道并关闭 AudioContext', async () => {
    addModuleMock.mockRejectedValueOnce(new Error('worklet load failed'))

    await expect(startRecording()).rejects.toThrow('worklet load failed')

    expect(getUserMediaMock).toHaveBeenCalledTimes(1)
    expect(trackStop).toHaveBeenCalledTimes(1)
    expect(closeMock).toHaveBeenCalledTimes(1)
    expect(revokeObjectUrlMock).toHaveBeenCalledWith('blob:worklet')
  })

  it('AudioWorkletNode 构造失败时停止麦克风轨道并关闭 AudioContext', async () => {
    await expect(startRecording()).rejects.toThrow('worklet node failed')

    expect(trackStop).toHaveBeenCalledTimes(1)
    expect(closeMock).toHaveBeenCalledTimes(1)
    expect(revokeObjectUrlMock).toHaveBeenCalledWith('blob:worklet')
  })

  it('getUserMedia 被拒绝时不创建音频上下文', async () => {
    getUserMediaMock.mockRejectedValueOnce(new DOMException('denied', 'NotAllowedError'))

    await expect(startRecording()).rejects.toThrow('denied')

    expect(trackStop).not.toHaveBeenCalled()
    expect(closeMock).not.toHaveBeenCalled()
  })
})
