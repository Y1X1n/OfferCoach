import { computed, ref, watch } from 'vue'

export type ThemePreference = 'light' | 'dark' | 'system'

const STORAGE_KEY = 'oc_theme_pref'
const LEGACY_KEY = 'oc_theme'
const preference = ref<ThemePreference>('system')
const systemDark = ref(false)
let media: MediaQueryList | null = null
let initialized = false

const isDark = computed(
  () => preference.value === 'dark' || (preference.value === 'system' && systemDark.value),
)

function applyTheme() {
  if (typeof document === 'undefined') return
  document.documentElement.classList.toggle('dark', isDark.value)
}

function readPreference(): ThemePreference {
  let saved: string | null
  try {
    saved = localStorage.getItem(STORAGE_KEY)
  } catch {
    // 存储被禁用（隐私模式 / SecurityError）时回退系统主题，避免首屏挂载前抛错白屏
    return 'system'
  }
  if (saved === 'light' || saved === 'dark' || saved === 'system') return saved
  let legacy: string | null
  try {
    legacy = localStorage.getItem(LEGACY_KEY)
  } catch {
    return 'system'
  }
  if (legacy === 'light' || legacy === 'dark') {
    try {
      localStorage.setItem(STORAGE_KEY, legacy)
      localStorage.removeItem(LEGACY_KEY)
    } catch {
      // 旧键迁移失败不影响本次采用已读取的偏好
    }
    return legacy
  }
  return 'system'
}

export function initTheme() {
  if (initialized || typeof window === 'undefined') return
  initialized = true
  preference.value = readPreference()
  media = window.matchMedia('(prefers-color-scheme: dark)')
  systemDark.value = media.matches
  media.addEventListener('change', (event) => {
    systemDark.value = event.matches
  })
  applyTheme()
}

export function useTheme() {
  function setTheme(value: ThemePreference) {
    preference.value = value
    try {
      localStorage.setItem(STORAGE_KEY, value)
    } catch {
      // 存储不可用时仅当前会话生效，不影响主题切换
    }
    applyTheme()
  }

  function toggle() {
    setTheme(isDark.value ? 'light' : 'dark')
  }

  watch(isDark, applyTheme)
  return { isDark, preference, toggle, setTheme }
}
