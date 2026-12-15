import { describe, expect, it } from 'vitest'
import { resolveInterviewConflict } from './interviewConflict'

describe('resolveInterviewConflict', () => {
  it('FAILED/ABANDONED 会话判定为已关闭，不返回可继续会话 id', () => {
    expect(resolveInterviewConflict({ status: 'FAILED', sessionId: '10' }, '11')).toEqual({
      sessionId: '',
      closed: true,
    })
    expect(resolveInterviewConflict({ status: 'ABANDONED' })).toEqual({
      sessionId: '',
      closed: true,
    })
  })

  it('详情携带 sessionId 时优先使用', () => {
    expect(resolveInterviewConflict({ sessionId: '10', status: 'IN_PROGRESS' }, '11')).toEqual({
      sessionId: '10',
      closed: false,
    })
    expect(resolveInterviewConflict({ session_id: '12' })).toEqual({
      sessionId: '12',
      closed: false,
    })
  })

  it('启动冲突只带 status 时回退到本次创建的会话 id', () => {
    expect(resolveInterviewConflict({ status: 'READY' }, '11')).toEqual({
      sessionId: '11',
      closed: false,
    })
  })

  it('无可用详情时返回空会话', () => {
    expect(resolveInterviewConflict({})).toEqual({ sessionId: '', closed: false })
  })
})
