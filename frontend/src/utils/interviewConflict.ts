/**
 * 解析创建/启动面试返回的 409 冲突详情。
 *
 * <p>后端 start 对非 CREATED 会话返回 details.status；若幂等重放拿回的是旧的 FAILED /
 * ABANDONED 会话，该会话已不可继续，也不应引导用户「继续未结束的面试」，应让用户重新创建。</p>
 */
export interface InterviewConflict {
  /** 可继续的未结束会话 id；空串表示没有可继续会话。 */
  sessionId: string
  /** 冲突指向的会话已失败或放弃，需重新创建。 */
  closed: boolean
}

export function resolveInterviewConflict(
  details: Record<string, unknown>,
  createdSessionId = '',
): InterviewConflict {
  const status = typeof details.status === 'string' ? details.status : ''
  if (status === 'FAILED' || status === 'ABANDONED') {
    return { sessionId: '', closed: true }
  }
  const rawId = details.sessionId ?? details.session_id
  if (typeof rawId === 'string' && rawId) {
    return { sessionId: rawId, closed: false }
  }
  if (status && createdSessionId) {
    return { sessionId: createdSessionId, closed: false }
  }
  return { sessionId: '', closed: false }
}
