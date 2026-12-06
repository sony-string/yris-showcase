import { STORAGE_KEYS, readStored, writeStored } from '@/lib/storage'

/**
 * 채팅 화면 테마 — 확장 `lib/theme.ts`를 복사했다(SPEC-FDH-344-chat-web §2 「테마」 · SD-5). ⋯ 방 메뉴의
 * 「다크 모드」 스위치가 정하고 localStorage `yris.theme`에 둔다. 이 기기에만 남는 설정이다(서버·계정과
 * 무관). 고른 적이 없으면 기기 설정을 따른다. 웹은 로그아웃 때 `yris.` 값을 함께 지운다(웹 규칙
 * 「로그아웃 = 최초 방문 상태」 — 확장은 남긴다).
 *
 * 값은 채팅 화면이 떠 있는 동안만 `<html data-theme>`에 싣는다 — Astryx reset이 그 속성으로
 * `color-scheme`을 정하고 `light-dark()` 토큰이 따라 풀린다. Tailwind `dark:` 변형도 같은 속성을 본다
 * (`styles.css`). 화면을 떠나면 `clearTheme`이 속성을 지워 사이트 나머지가 기기 설정만 따른다.
 */

export type Theme = 'light' | 'dark'

export const THEME_STORAGE_KEY = STORAGE_KEYS.theme

const OS_DARK = '(prefers-color-scheme: dark)'

function isTheme(value: unknown): value is Theme {
  return value === 'light' || value === 'dark'
}

/**
 * 첫 렌더 전에 읽는 테마 — 저장값이 없거나 잘못되면 기기 설정. **저장하지 않는다**. 웹 저장소는 바로
 * 읽혀(확장은 `chrome.storage`라 비동기) 값을 곧바로 준다.
 */
export function readInitialTheme(): Theme {
  const stored = readStored(THEME_STORAGE_KEY)
  if (isTheme(stored)) return stored
  return window.matchMedia(OS_DARK).matches ? 'dark' : 'light'
}

const listeners = new Set<() => void>()

/** 지금 채팅 화면 테마. */
export function currentTheme(): Theme {
  return document.documentElement.dataset.theme === 'dark' ? 'dark' : 'light'
}

/** `useSyncExternalStore`용 구독. */
export function subscribeTheme(listener: () => void): () => void {
  listeners.add(listener)
  return () => listeners.delete(listener)
}

/** 채팅 화면 테마를 바꾼다. 저장은 하지 않는다. */
export function applyTheme(theme: Theme): void {
  document.documentElement.dataset.theme = theme
  listeners.forEach((listener) => listener())
}

/** 채팅 화면을 떠난다 — 속성을 지워 사이트 나머지가 기기 설정만 따르게 한다. */
export function clearTheme(): void {
  delete document.documentElement.dataset.theme
  listeners.forEach((listener) => listener())
}

/** 사용자가 고른 테마 — 화면을 먼저 바꾸고 저장한다. 저장하지 못해도(프라이빗 모드) 이 화면은 바뀐다. */
export async function setTheme(theme: Theme): Promise<void> {
  applyTheme(theme)
  writeStored(THEME_STORAGE_KEY, theme)
}

/**
 * 고른 적이 없을 때의 기기 설정 변화를 따라간다. 돌려준 함수로 걷는다. 확장의 「다른 창 패널이 고른 테마
 * 따라가기」(`storage.onChanged`)는 웹에 두지 않는다.
 */
export function startThemeSync(): () => void {
  const os = window.matchMedia(OS_DARK)
  const handleOs = () => applyTheme(readInitialTheme())
  os.addEventListener('change', handleOs)
  return () => os.removeEventListener('change', handleOs)
}
