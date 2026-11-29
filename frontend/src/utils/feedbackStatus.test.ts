import { describe, expect, it, vi } from 'vitest'
import type { Feedback } from '@/types'
import { feedbackTerminalMessage, lookupFeedback } from './feedbackStatus'

const feedback = { overallScore: 7.5 } as Feedback

describe('feedbackTerminalMessage', () => {
  it('评分失败时提示重试', () => {
    expect(feedbackTerminalMessage('FAILED')).toContain('重新评分')
  })

  it('回答被拒绝时给出明确原因', () => {
    expect(feedbackTerminalMessage('REJECTED')).toContain('内容审核')
  })

  it('SCORING/READY 不返回终态文案', () => {
    expect(feedbackTerminalMessage('SCORING')).toBeNull()
    expect(feedbackTerminalMessage('READY')).toBeNull()
  })
})

describe('lookupFeedback', () => {
  it('SCORING 时不拉取反馈，让轮询继续', async () => {
    const getFeedback = vi.fn<() => Promise<Feedback>>()

    await expect(lookupFeedback(() => Promise.resolve('SCORING'), getFeedback)).resolves.toEqual({
      status: 'SCORING',
    })
    expect(getFeedback).not.toHaveBeenCalled()
  })

  it('READY 时才拉取并返回反馈', async () => {
    const getFeedback = vi.fn(() => Promise.resolve(feedback))

    await expect(lookupFeedback(() => Promise.resolve('READY'), getFeedback)).resolves.toEqual({
      status: 'READY',
      feedback,
    })
    expect(getFeedback).toHaveBeenCalledOnce()
  })

  it('FAILED/REJECTED 返回终态提示而不是继续等待', async () => {
    const getFeedback = vi.fn<() => Promise<Feedback>>()

    const failed = await lookupFeedback(() => Promise.resolve('FAILED'), getFeedback)
    const rejected = await lookupFeedback(() => Promise.resolve('REJECTED'), getFeedback)

    expect(failed.status).toBe('FAILED')
    expect(rejected.status).toBe('REJECTED')
    expect(getFeedback).not.toHaveBeenCalled()
  })
})
