import { browser } from 'wxt/browser'
import type { Browser } from 'wxt/browser'

/**
 * 패널 테마 — 채팅 설정의 「다크 모드」 스위치가 정하고 `chrome.storage.local`의 `yris.theme`에 둔다.
 * 이 기기에만 남는 설정이다(서버·계정과 무관, 로그아웃해도 지우지 않는다). 고른 적이 없으면 OS 설정을 따른다.
 *
 * 값은 `<html data-theme>`에 싣는다 — Astryx reset이 그 속성으로 `color-scheme`을 정하고 `light-dark()`
 * 토큰이 따라 풀린다. Tailwind `dark:` 변형도 같은 속성을 본다(`styles.css`).
 */

export type Theme = 'light' | 'dark'

export const THEME_STORAGE_KEY = 'yris.theme'

const OS_DARK = '(prefers-color-scheme: dark)'

function isTheme(value: unknown): value is Theme {
  return value === 'light' || value === 'dark'
}

/** 첫 렌더 전에 읽는 테마 — 저장값이 없거나 잘못되면 OS 설정. **저장하지 않는다**. */
export async function readInitialTheme(): Promise<Theme> {
  // 저장소를 기다리는 사이 `matchMedia`가 바뀔 수 있어 OS 값을 먼저 읽어 둔다.
  const os: Theme = window.matchMedia(OS_DARK).matches ? 'dark' : 'light'
  const stored = await browser.storage.local.get(THEME_STORAGE_KEY)
  const value: unknown = stored[THEME_STORAGE_KEY]
  return isTheme(value) ? value : os
}

const listeners = new Set<() => void>()

/** 지금 패널 테마. */
export function currentTheme(): Theme {
  return document.documentElement.dataset.theme === 'dark' ? 'dark' : 'light'
}

/** `useSyncExternalStore`용 구독. */
export function subscribeTheme(listener: () => void): () => void {
  listeners.add(listener)
  return () => listeners.delete(listener)
}

/** 패널 테마를 바꾼다. 저장은 하지 않는다. */
export function applyTheme(theme: Theme): void {
  document.documentElement.dataset.theme = theme
  listeners.forEach((listener) => listener())
}

/** 사용자가 고른 테마 — 화면을 먼저 바꾸고 저장한다. 저장하면 열린 다른 창의 패널도 따라 바뀐다. */
export async function setTheme(theme: Theme): Promise<void> {
  applyTheme(theme)
  await browser.storage.local.set({ [THEME_STORAGE_KEY]: theme })
}

/** 다른 창 패널이 고른 테마와, 고른 적이 없을 때의 OS 설정 변화를 따라간다. 돌려준 함수로 걷는다. */
export function startThemeSync(): () => void {
  const handleChanged = (changes: {
    [key: string]: Browser.storage.StorageChange
  }) => {
    const next: unknown = changes[THEME_STORAGE_KEY]?.newValue
    if (isTheme(next)) applyTheme(next)
  }
  const os = window.matchMedia(OS_DARK)
  const handleOs = () => void readInitialTheme().then(applyTheme)
  browser.storage.local.onChanged.addListener(handleChanged)
  os.addEventListener('change', handleOs)
  return () => {
    browser.storage.local.onChanged.removeListener(handleChanged)
    os.removeEventListener('change', handleOs)
  }
}
