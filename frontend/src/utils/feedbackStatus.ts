import type { Feedback } from '@/types'

export type FeedbackStatus = 'READY' | 'SCORING' | 'FAILED' | 'REJECTED'

export type FeedbackLookup =
  | { status: 'SCORING' }
  | { status: 'READY'; feedback: Feedback }
  | { status: 'FAILED' | 'REJECTED'; message: string }

/** 终态反馈在 UI 上的提示；SCORING/READY 返回 null，表示继续等待或直接展示结果。 */
export function feedbackTerminalMessage(status: FeedbackStatus): string | null {
  switch (status) {
    case 'FAILED':
      return '评分生成失败，请点击重新评分'
    case 'REJECTED':
      return '该回答未通过内容审核，无法生成评分'
    default:
      return null
  }
}

/**
 * 先查状态，只有 READY 才拉取反馈；把可测试的决策从轮询循环里拆出来。
 */
export async function lookupFeedback(
  getStatus: () => Promise<FeedbackStatus>,
  getFeedback: () => Promise<Feedback>,
): Promise<FeedbackLookup> {
  const status = await getStatus()
  if (status === 'READY') return { status, feedback: await getFeedback() }
  if (status === 'SCORING') return { status }
  return { status, message: feedbackTerminalMessage(status) ?? '' }
}
