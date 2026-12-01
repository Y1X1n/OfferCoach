import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError, clearAccessToken } from './client'
import {
  generateAnswerFeedback,
  getAnswerFeedback,
  getFeedbackStatus,
  requestFollowUp,
} from './interviews'

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })
}

const fetchMock = vi.fn<typeof fetch>()

beforeEach(() => {
  clearAccessToken()
  fetchMock.mockReset()
  vi.stubGlobal('fetch', fetchMock)
})

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('getFeedbackStatus', () => {
  it.each(['SCORING', 'READY', 'FAILED', 'REJECTED'] as const)('透传 %s 状态', async (status) => {
    fetchMock.mockResolvedValueOnce(jsonResponse({ status }))

    await expect(getFeedbackStatus('146', '40001')).resolves.toBe(status)
    expect(fetchMock.mock.calls[0]?.[0]).toBe(
      '/api/v1/interviews/146/answers/40001/feedback/status',
    )
  })

  it('未知状态按 SCORING 处理，避免误报终态', async () => {
    fetchMock.mockResolvedValueOnce(jsonResponse({ status: 'UNKNOWN' }))

    await expect(getFeedbackStatus('146', '40001')).resolves.toBe('SCORING')
  })
})

describe('getAnswerFeedback', () => {
  it('评分就绪时映射为 Feedback', async () => {
    fetchMock.mockResolvedValueOnce(
      jsonResponse({
        feedbackId: '50001',
        version: 1,
        answerId: '40001',
        overallScore: 7.5,
        dimensions: { content: 8, structure: 7, depth: 7, fit: 7.5, language: 8 },
        strengths: ['结构清晰'],
        improvements: ['补充量化'],
        evidence: [{ quote: '先把需求拆成三步', reason: '有步骤' }],
      }),
    )

    const feedback = await getAnswerFeedback('146', '40001')

    expect(feedback.overallScore).toBe(7.5)
    expect(feedback.dimensions.content).toBe(8)
    expect(feedback.evidence).toHaveLength(1)
  })

  it('仍向上抛出 404，供旧后端回退轮询识别', async () => {
    fetchMock.mockResolvedValueOnce(
      jsonResponse({ code: 'RESOURCE_NOT_FOUND', message: '资源不存在' }, 404),
    )

    const error = await getAnswerFeedback('146', '40001').catch((cause: unknown) => cause)

    expect(error).toBeInstanceOf(ApiError)
    expect((error as ApiError).status).toBe(404)
  })
})

describe('generateAnswerFeedback', () => {
  it('同步评分使用放宽的超时，避免推理模型 30s 被中断', async () => {
    fetchMock.mockResolvedValueOnce(
      jsonResponse({
        feedbackId: '50002',
        answerId: '40001',
        overallScore: 6.7,
        dimensions: { content: 7, structure: 7, depth: 5.2, fit: 6.8, language: 8.3 },
        strengths: [],
        improvements: [],
        evidence: [],
      }),
    )
    const timeoutSpy = vi.spyOn(window, 'setTimeout')

    await generateAnswerFeedback('146', '40001')

    expect(timeoutSpy).toHaveBeenCalledWith(expect.any(Function), 150_000)
    expect(fetchMock.mock.calls[0]?.[1]?.method).toBe('POST')
    timeoutSpy.mockRestore()
  })
})

describe('requestFollowUp', () => {
  it('追问同样放宽超时，避免主模型 30s 被中断', async () => {
    fetchMock.mockResolvedValueOnce(
      jsonResponse({
        id: '90001',
        seq: 4,
        text: '再具体说说你如何确认决策链？',
        dimension: 'PROJECT',
        difficulty: 'MEDIUM',
        referencePoints: ['决策链'],
      }),
    )
    const timeoutSpy = vi.spyOn(window, 'setTimeout')

    await requestFollowUp('146', '248', 'follow-up-request', 150_000)

    expect(timeoutSpy).toHaveBeenCalledWith(expect.any(Function), 150_000)
    expect(fetchMock.mock.calls[0]?.[0]).toBe('/api/v1/interviews/146/questions/248/follow-up')
    const headers = new Headers(fetchMock.mock.calls[0]?.[1]?.headers)
    expect(headers.get('Idempotency-Key')).toBe('follow-up-request')
    timeoutSpy.mockRestore()
  })
})
