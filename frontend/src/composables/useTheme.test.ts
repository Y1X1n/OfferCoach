import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const STORAGE_KEY = 'oc_theme_pref'
const LEGACY_KEY = 'oc_theme'

function stubMatchMedia(): void {
  const list = {
    matches: false,
    media: '(prefers-color-scheme: dark)',
    onchange: null,
    addEventListener: vi.fn(),
    removeEventListener: vi.fn(),
    addListener: vi.fn(),
    removeListener: vi.fn(),
    dispatchEvent: vi.fn(),
  } as unknown as MediaQueryList
  if (typeof window.matchMedia === 'function') {
    vi.spyOn(window, 'matchMedia').mockReturnValue(list)
  } else {
    vi.stubGlobal('matchMedia', vi.fn(() => list))
  }
}

beforeEach(() => {
  vi.resetModules()
  stubMatchMedia()
})

afterEach(() => {
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
  vi.resetModules()
})

describe('useTheme 存储兜底', () => {
  it('localStorage 抛 SecurityError 时 initTheme 回退 system 不白屏', async () => {
    vi.stubGlobal('localStorage', {
      getItem: vi.fn(() => {
        throw new DOMException('storage disabled', 'SecurityError')
      }),
      setItem: vi.fn(() => {
        throw new DOMException('storage disabled', 'SecurityError')
      }),
      removeItem: vi.fn(),
    })

    const { initTheme, useTheme } = await import('./useTheme')
    expect(() => initTheme()).not.toThrow()
    const { preference, setTheme, toggle } = useTheme()
    expect(preference.value).toBe('system')
    expect(() => setTheme('dark')).not.toThrow()
    expect(preference.value).toBe('dark')
    expect(() => toggle()).not.toThrow()
    expect(preference.value).toBe('light')
  })

  it('旧键迁移写入失败时仍采用已读取的偏好', async () => {
    const removeItem = vi.fn()
    vi.stubGlobal('localStorage', {
      getItem: vi.fn((key: string) => (key === LEGACY_KEY ? 'dark' : null)),
      setItem: vi.fn(() => {
        throw new DOMException('quota exceeded', 'QuotaExceededError')
      }),
      removeItem,
    })

    const { initTheme, useTheme } = await import('./useTheme')
    expect(() => initTheme()).not.toThrow()
    const { preference } = useTheme()
    expect(preference.value).toBe('dark')
    expect(removeItem).not.toHaveBeenCalled()
  })

  it('正常读取已保存偏好', async () => {
    vi.stubGlobal('localStorage', {
      getItem: vi.fn((key: string) => (key === STORAGE_KEY ? 'light' : null)),
      setItem: vi.fn(),
      removeItem: vi.fn(),
    })

    const { initTheme, useTheme } = await import('./useTheme')
    initTheme()
    expect(useTheme().preference.value).toBe('light')
  })
})
