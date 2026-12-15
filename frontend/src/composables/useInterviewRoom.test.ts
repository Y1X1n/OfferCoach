import { createApp, defineComponent } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { InterviewSession, Question } from '@/types'
import * as interviewsApi from '@/api/interviews'
import { useInterviewRoom } from './useInterviewRoom'

vi.mock('@/api/interviews', () => ({
  getInterview: vi.fn(),
  getQuestions: vi.fn(),
}))

const getInterviewMock = vi.mocked(interviewsApi.getInterview)
const getQuestionsMock = vi.mocked(interviewsApi.getQuestions)

function sessionFixture(): InterviewSession {
  return {
    id: 's1',
    status: 'IN_PROGRESS',
    config: {
      questionCount: 1,
      difficulty: 'MIXED',
      interviewerStyle: 'STANDARD',
      answerMode: 'TEXT',
      timeLimitSec: 180,
      language: 'zh-CN',
    },
    currentSeq: 1,
    totalScore: null,
    startedAt: null,
    lastActiveAt: null,
    resumeId: 'r1',
    jdId: 'j1',
    resumeTitle: '简历',
    jdTitle: '岗位',
    jdCompany: '公司',
    jdSourceType: null,
    jdSourceUrl: null,
    questionCount: 1,
    reportId: null,
  }
}

function questionFixture(status: Question['status']): Question {
  return {
    id: 'q1',
    seq: 1,
    text: '请介绍项目',
    dimension: 'PROJECT',
    difficulty: 'MEDIUM',
    referencePoints: [],
    whyThisQuestion: '',
    status,
    answerText: status === 'ANSWERED' ? '我的回答内容足够长' : null,
    durationMs: null,
    answerId: status === 'ANSWERED' ? 'a1' : null,
  }
}

function mountRoom(sessionId: string): {
  room: ReturnType<typeof useInterviewRoom>
  unmount: () => void
} {
  let room!: ReturnType<typeof useInterviewRoom>
  const app = createApp(
    defineComponent({
      setup() {
        room = useInterviewRoom(sessionId)
        return () => null
      },
    }),
  )
  app.mount(document.createElement('div'))
  return { room, unmount: () => app.unmount() }
}

beforeEach(() => {
  vi.useFakeTimers()
  localStorage.clear()
  getInterviewMock.mockReset()
  getQuestionsMock.mockReset()
})

afterEach(() => {
  vi.useRealTimers()
  vi.restoreAllMocks()
  localStorage.clear()
})

describe('useInterviewRoom 单题计时', () => {
  it('当前题已作答时 reload 不重启计时也不写 oc_timer_*', async () => {
    getInterviewMock.mockResolvedValue(sessionFixture())
    getQuestionsMock.mockResolvedValue([questionFixture('ANSWERED')])
    const { room, unmount } = mountRoom('s1')

    await room.reload(false)

    expect(room.currentQuestion.value?.status).toBe('ANSWERED')
    expect(localStorage.getItem('oc_timer_s1_q1')).toBeNull()
    expect(localStorage.getItem('oc_timer_rem_s1_q1')).toBeNull()
    const before = room.remaining.value
    await vi.advanceTimersByTimeAsync(5000)
    expect(room.remaining.value).toBe(before)
    unmount()
  })

  it('当前题已跳过时同样不启动计时', async () => {
    getInterviewMock.mockResolvedValue(sessionFixture())
    getQuestionsMock.mockResolvedValue([questionFixture('SKIPPED')])
    const { room, unmount } = mountRoom('s1')

    await room.reload(false)

    expect(room.currentQuestion.value?.status).toBe('SKIPPED')
    expect(localStorage.getItem('oc_timer_s1_q1')).toBeNull()
    unmount()
  })

  it('当前题未作答时正常启动计时并倒计时', async () => {
    getInterviewMock.mockResolvedValue(sessionFixture())
    getQuestionsMock.mockResolvedValue([questionFixture('PENDING')])
    const { room, unmount } = mountRoom('s1')

    await room.reload(false)

    expect(localStorage.getItem('oc_timer_s1_q1')).not.toBeNull()
    expect(room.remaining.value).toBe(180)
    await vi.advanceTimersByTimeAsync(3000)
    expect(room.remaining.value).toBe(177)
    unmount()
  })
})
