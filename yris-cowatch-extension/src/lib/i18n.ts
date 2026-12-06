import i18next from 'i18next'
import { initReactI18next } from 'react-i18next'
import { browser } from 'wxt/browser'
import type { Browser } from 'wxt/browser'
import ko from '@/locales/ko.json'
import en from '@/locales/en.json'

/**
 * 패널 언어(SPEC-FDH-234-ext-shell §2 「패널 언어」 · §3.5 · SD-16 · NFR-5).
 *
 * 채팅 설정 패널의 언어 선택란이 정하고 `chrome.storage.local`의 `yris.language`에 둔다. 웹 표시
 * 언어와 따로 가고, 계정 상태가 바뀌어도(로그아웃 포함) 지우지 않는다. 키는 core-web과 같이
 * `영역.화면.요소` 평면 문자열이다(`keySeparator: false`).
 */

export const SUPPORTED_LANGUAGES = ['ko', 'en'] as const

export type Language = (typeof SUPPORTED_LANGUAGES)[number]

export const LANGUAGE_STORAGE_KEY = 'yris.language'

function isLanguage(value: unknown): value is Language {
  return SUPPORTED_LANGUAGES.some((language) => language === value)
}

/** 저장값이 `ko`·`en`이면 그 값, 아니면 크롬 언어가 `ko`로 시작할 때 `ko`, 그 밖은 `en`. */
export function resolveLanguage(stored: unknown, uiLanguage: string): Language {
  if (isLanguage(stored)) return stored
  return uiLanguage.toLowerCase().startsWith('ko') ? 'ko' : 'en'
}

/** 첫 렌더 전에 읽는 패널 언어. **저장하지 않는다** — 고른 순간에만 저장한다. */
export async function readInitialLanguage(): Promise<Language> {
  const stored = await browser.storage.local.get(LANGUAGE_STORAGE_KEY)
  return resolveLanguage(
    stored[LANGUAGE_STORAGE_KEY],
    browser.i18n.getUILanguage(),
  )
}

export const i18n = i18next.createInstance()

void i18n.use(initReactI18next).init({
  lng: 'ko',
  fallbackLng: 'en',
  supportedLngs: SUPPORTED_LANGUAGES,
  resources: {
    ko: { translation: ko },
    en: { translation: en },
  },
  keySeparator: false,
  interpolation: { escapeValue: false },
  initAsync: false,
})

/** 지금 패널 언어. */
export function currentLanguage(): Language {
  return isLanguage(i18n.language) ? i18n.language : 'en'
}

/** 패널 언어를 바꾸고 `<html lang>`을 맞춘다. 저장은 하지 않는다. */
export async function applyLanguage(language: Language): Promise<void> {
  if (typeof document !== 'undefined') {
    document.documentElement.lang = language
  }
  if (i18n.language !== language) await i18n.changeLanguage(language)
}

/** 사용자가 고른 언어 — 저장하면 열린 모든 창의 패널이 저장소 알림으로 따라 바뀐다. */
export async function setLanguage(language: Language): Promise<void> {
  await browser.storage.local.set({ [LANGUAGE_STORAGE_KEY]: language })
  await applyLanguage(language)
}

/** 다른 창 패널이 고른 언어를 따라간다(케이스 55). 돌려준 함수로 걷는다. */
export function startLanguageSync(): () => void {
  const handleChanged = (changes: {
    [key: string]: Browser.storage.StorageChange
  }) => {
    const next: unknown = changes[LANGUAGE_STORAGE_KEY]?.newValue
    if (isLanguage(next)) void applyLanguage(next)
  }
  browser.storage.local.onChanged.addListener(handleChanged)
  return () => browser.storage.local.onChanged.removeListener(handleChanged)
}
