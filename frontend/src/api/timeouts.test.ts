import { beforeEach, describe, expect, it, vi } from 'vitest'
import { request, requestBlob } from './client'
import * as adminApi from './admin'
import * as jdsApi from './jds'
import * as interviewsApi from './interviews'

vi.mock('./client', () => ({
  request: vi.fn(),
  requestBlob: vi.fn(),
}))

const requestMock = vi.mocked(request)
const requestBlobMock = vi.mocked(requestBlob)

beforeEach(() => {
  requestMock.mockReset()
  requestBlobMock.mockReset()
})

describe('同步 AI / 外部工具接口 timeoutMs', () => {
  it('JD 搜索使用 70s 超时（后端搜索预算 60s）', async () => {
    requestMock.mockResolvedValueOnce({ searchToken: 's1', results: [] })

    await jdsApi.searchJds({ query: '前端工程师' })

    expect(requestMock).toHaveBeenCalledWith(
      '/jds/search',
      expect.objectContaining({ method: 'POST', timeoutMs: 70_000 }),
    )
  })

  it('JD 预览使用 220s 覆盖 抓取 90s + 搜索兜底 60s + AI 60s', async () => {
    requestMock.mockResolvedValueOnce({
      needsChoice: false,
      previewToken: 'pv1',
      searchToken: '',
      resolvedBy: 'URL',
      title: '前端工程师',
      rawText: '',
    })

    const preview = await jdsApi.previewJd({ url: 'https://example.com/job/1' })

    expect(preview.structured.seniority).toBe('MID')
    expect(requestMock).toHaveBeenCalledWith(
      '/jds/preview',
      expect.objectContaining({ method: 'POST', timeoutMs: 220_000 }),
    )
  })

  it('JD 匹配使用 70s 超时（同步 AI 60s）', async () => {
    requestMock.mockResolvedValueOnce({
      matchScore: 80,
      matchedSkills: [],
      missingSkills: [],
      risks: [],
      evidence: [],
    })

    await jdsApi.matchJd('1', '2')

    expect(requestMock).toHaveBeenCalledWith(
      '/jds/1/match',
      expect.objectContaining({ method: 'POST', timeoutMs: 70_000 }),
    )
  })

  it('追问生成使用 150s 超时（同步等待完整推理输出）', async () => {
    requestMock.mockResolvedValueOnce({
      id: 'q1',
      seq: 2,
      text: '追问',
      dimension: 'PROJECT',
      difficulty: 'MEDIUM',
      referencePoints: [],
    })

    await interviewsApi.requestFollowUp('9', '8', 'key-1')

    expect(requestMock).toHaveBeenCalledWith(
      '/interviews/9/questions/8/follow-up',
      expect.objectContaining({ method: 'POST', timeoutMs: 150_000, idempotencyKey: 'key-1' }),
    )
  })

  it('主动重试评分使用 150s 超时（同步等待完整推理输出）', async () => {
    requestMock.mockResolvedValueOnce({ feedbackId: 'f1', overallScore: 80 })

    await interviewsApi.generateAnswerFeedback('9', '7')

    expect(requestMock).toHaveBeenCalledWith(
      '/interviews/9/answers/7/feedback',
      expect.objectContaining({ method: 'POST', timeoutMs: 150_000 }),
    )
  })

  it('题目朗读使用 130s 超时（TTS 120s）', async () => {
    requestBlobMock.mockResolvedValueOnce({
      blob: new Blob(['audio']),
      headers: new Headers(),
    })

    await interviewsApi.fetchQuestionSpeech('9', '8')

    expect(requestBlobMock).toHaveBeenCalledWith(
      '/interviews/9/questions/8/speech',
      expect.objectContaining({ timeoutMs: 130_000 }),
    )
  })

  it('管理端 AI 配置连通性测试使用 120s 超时（后端探活默认 90s）', async () => {
    requestMock.mockResolvedValueOnce({ ok: true, model: 'deepseek-chat', latencyMs: 120 })

    await adminApi.testAiConfig()

    expect(requestMock).toHaveBeenCalledWith(
      '/admin/ai-config/test',
      expect.objectContaining({ method: 'POST', timeoutMs: 120_000 }),
    )
  })

  it('语音作答使用 200s 超时（ASR 180s，超过表单默认 120s）', async () => {
    requestMock.mockResolvedValueOnce({ answerId: 'a1', status: 'SCORING' })

    await interviewsApi.submitVoiceAnswer(
      '9',
      { questionId: '8', file: new Blob(['wav']), durationMs: 1000 },
      'key-1',
    )

    expect(requestMock).toHaveBeenCalledWith(
      '/interviews/9/answers/audio',
      expect.objectContaining({ method: 'POST', timeoutMs: 200_000 }),
    )
  })
})
