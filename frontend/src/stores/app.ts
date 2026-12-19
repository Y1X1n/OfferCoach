import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import type { AuthResponse, Me, Quota, UserSummary } from '@/types'
import {
  ApiError,
  clearAccessToken,
  getAccessToken,
  setAccessToken,
  wasRefreshRejected,
} from '@/api/client'
import * as authApi from '@/api/auth'
import * as quotaApi from '@/api/quota'
import * as usersApi from '@/api/users'
import { setDisplayTimezone } from '@/utils/format'
import { bindInterviewOwner, removeAllInterviewStorage } from '@/utils/interviewStorage'

const EMPTY_QUOTA: Quota = {
  planCode: 'FREE',
  planName: '免费版',
  interviewCredits: 0,
  resumeCredits: 0,
  periodEnd: '',
  daily: { date: '', sessionsUsed: 0, sessionsLimit: 0 },
  features: {},
}

function fallbackMe(summary: UserSummary): Me {
  return {
    id: summary.id,
    email: '',
    nickname: summary.nickname,
    avatarUrl: null,
    role: summary.role,
    timezone: 'Asia/Shanghai',
    planCode: summary.planCode,
    createdAt: '',
  }
}

/** 认证与当前用户态：Access Token 只在内存，Refresh 依赖 HttpOnly Cookie。 */
export const useAppStore = defineStore('app', () => {
  const user = ref<Me | null>(null)
  const quota = ref<Quota>({ ...EMPTY_QUOTA })
  const quotaLoaded = ref(false)
  const tokenPresent = ref(false)
  const restoreAttempted = ref(false)
  const booting = ref(false)
  /** 会话恢复去重：并发调用共享同一请求，避免后到者读到「未登录」。 */
  let restorePromise: Promise<void> | null = null

  const isAuthenticated = computed(() => tokenPresent.value && user.value !== null)
  const isPro = computed(() => quota.value.planCode === 'PRO')

  function applySession(res: AuthResponse): void {
    bindInterviewOwner(res.user.id)
    setAccessToken(res.accessToken)
    tokenPresent.value = true
  }

  function clearSession({ keepDrafts = false } = {}): void {
    clearAccessToken()
    tokenPresent.value = false
    user.value = null
    quota.value = { ...EMPTY_QUOTA }
    quotaLoaded.value = false
    restoreAttempted.value = true
    setDisplayTimezone(null)
    if (!keepDrafts) clearDrafts()
  }

  function clearDrafts(): void {
    // 草稿之外还有 `oc_timer_*` 计时快照，前缀集中定义在 utils/interviewStorage，
    // 这里统一清掉，避免换账号后仍留着上一个人的作答内容与计时状态。
    removeAllInterviewStorage()
  }

  async function loadMe(): Promise<Me | null> {
    try {
      const me = await usersApi.getMe()
      user.value = me
      setDisplayTimezone(me.timezone)
      return me
    } catch {
      return null
    }
  }

  async function loadQuota(): Promise<boolean> {
    try {
      quota.value = await quotaApi.getQuota()
      quotaLoaded.value = true
      return true
    } catch {
      // 加载失败标记为「未知」而不是 0 额度：调用方只在 quotaLoaded 时按额度拦截，
      // 并据此展示重试入口，避免把网络错误误判成额度耗尽。
      quotaLoaded.value = false
      return false
    }
  }

  function setQuota(value: Quota): void {
    quota.value = value
    quotaLoaded.value = true
  }

  async function login(account: string, password: string): Promise<Me> {
    const res = await authApi.login({ account: account.trim(), password })
    applySession(res)
    const me = (await loadMe()) ?? fallbackMe(res.user)
    user.value = me
    await loadQuota()
    return me
  }

  async function register(input: {
    email: string
    password: string
    nickname: string
    verifyCode?: string | undefined
    inviteCode?: string | undefined
    captchaId?: string | undefined
    captchaAnswer?: string | undefined
  }): Promise<Me> {
    const res = await authApi.register({
      email: input.email.trim(),
      password: input.password,
      nickname: input.nickname.trim(),
      ...(input.verifyCode?.trim() ? { verifyCode: input.verifyCode.trim() } : {}),
      ...(input.inviteCode?.trim() ? { inviteCode: input.inviteCode.trim() } : {}),
      ...(input.captchaId ? { captchaId: input.captchaId } : {}),
      ...(input.captchaAnswer?.trim() ? { captchaAnswer: input.captchaAnswer.trim() } : {}),
    })
    applySession(res)
    const me = (await loadMe()) ?? fallbackMe(res.user)
    user.value = me
    await loadQuota()
    return me
  }

  /** 用 Refresh Cookie 静默恢复会话；失败即视为未登录，不跳转。 */
  async function refresh(): Promise<boolean> {
    try {
      const res = await authApi.refresh()
      applySession(res)
      const me = (await loadMe()) ?? fallbackMe(res.user)
      user.value = me
      await loadQuota()
      return true
    } catch (cause) {
      clearSession({ keepDrafts: !(cause instanceof ApiError && cause.status === 401) })
      return false
    }
  }

  /**
   * 首次进入路由前执行一次；之后由 isAuthenticated 判定。
   *
   * 并发调用共享同一个 Promise：仅用 restoreAttempted 提前置位时，第二个调用会立刻返回
   * 而未登录，路由守卫可能据此把刚恢复成功的用户踢回登录页。这里让后来者等待同一结果。</p>
   */
  async function ensureSession(): Promise<void> {
    if (restorePromise) return restorePromise
    if (restoreAttempted.value) return
    restorePromise = (async () => {
      booting.value = true
      try {
        await refresh()
      } finally {
        restoreAttempted.value = true
        booting.value = false
        restorePromise = null
      }
    })()
    return restorePromise
  }

  async function logout(): Promise<boolean> {
    try {
      await authApi.logout()
    } catch (cause) {
      if (cause instanceof ApiError && (cause.status === 401 || cause.status === 403)) {
        // 只有"Refresh 被服务端明确拒绝（401）"时才能当已经登出：那时 Cookie 与家族都已失效，
        // 本地清理足够。网络错误、5xx、或网关/WAF 返回的 403 都可能是暂时故障——把这些当成功
        // 就等于什么都没做：Cookie 还活着，刷新页面又自动登入。
        if (wasRefreshRejected()) {
          clearSession()
          return true
        }
        return false
      }
      // 服务端吊销失败时保留本地会话，避免“看似登出、刷新后自动重登”。
      return false
    }
    clearSession()
    return true
  }

  async function updateProfile(input: {
    nickname?: string | undefined
    timezone?: string | undefined
    allowRawResumeToLlm?: boolean | undefined
  }): Promise<void> {
    const me = await usersApi.updateMe(input)
    user.value = {
      ...me,
      allowRawResumeToLlm: me.allowRawResumeToLlm ?? input.allowRawResumeToLlm,
    }
    // 时区改动要立刻作用到时间格式化，否则设置页看起来「保存了但没效果」。
    setDisplayTimezone(me.timezone)
  }

  function hasAccessToken(): boolean {
    return getAccessToken() !== null
  }

  return {
    user,
    quota,
    quotaLoaded,
    booting,
    isAuthenticated,
    isPro,
    restoreAttempted,
    login,
    register,
    refresh,
    ensureSession,
    loadMe,
    loadQuota,
    setQuota,
    logout,
    clearSession,
    updateProfile,
    hasAccessToken,
  }
})
