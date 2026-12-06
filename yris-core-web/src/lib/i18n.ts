import i18next from 'i18next'
import { initReactI18next } from 'react-i18next'
import ko from '@/locales/ko.json'
import en from '@/locales/en.json'
import { STORAGE_KEYS, readStored, writeStored } from '@/lib/storage'

/**
 * 표시 언어 배선의 싱글턴 (SPEC-FDH-26-shell §3 UI chrome i18n · FR-11).
 *
 * 감지는 i18next 감지 플러그인이 아니라 **순수 함수**가 진다(결정 2026-07-25) — 규칙이
 * 세 줄이라 플러그인이 풀어 줄 복잡도가 없고, 플러그인의 `caches: ['localStorage']`
 * 자동 저장이 FDH-28 D-51("로그아웃 = 최초 방문 상태" → `yris.language` 삭제)과
 * 저장 시점을 다툰다. 저장은 **사용자가 전환한 순간에만** 일어난다(`setLanguage`).
 *
 * 키는 `<도메인>.<표면>.<요소>` 평면 문자열이고 중첩하지 않는다(`keySeparator: false`).
 * 파일 경로·export 이름은 FDH-105 `src/lib/i18n.ts`와 맞춘다(결정 2026-07-25).
 */

export const SUPPORTED_LANGUAGES = ['ko', 'en'] as const

export type Language = (typeof SUPPORTED_LANGUAGES)[number]

/** 폴백 기본값은 shell 소유다(ARCH §6 LD-10) — 감지 실패는 전부 영어로 떨어진다. */
export const FALLBACK_LANGUAGE: Language = 'en'

export function normalizeLanguage(
  value: string | null | undefined,
): Language | null {
  const base = value?.toLowerCase().split('-')[0]
  return SUPPORTED_LANGUAGES.find((language) => language === base) ?? null
}

/**
 * 표시 언어 결정 — 저장값 → 브라우저 언어 → `en` 순(§2 FR-11 · §8).
 *
 * `ko-KR`류 지역 변종은 기본 코드로 좁히고, 지원 밖 값(오염된 저장값 포함)은 다음 후보로 넘긴다.
 */
export function detectLanguage(
  stored: string | null,
  navigatorLanguage: string | undefined,
): Language {
  return (
    normalizeLanguage(stored) ??
    normalizeLanguage(navigatorLanguage) ??
    FALLBACK_LANGUAGE
  )
}

/** 첫 진입 주소의 `lang`을 이 탭에 붙들어 두는 탭 저장소 키 — 언어를 직접 바꾸면 지운다. */
const ENTRY_LANGUAGE_KEY = 'yris.entryLanguage'

/**
 * 검색 진입 언어 — 첫 진입 주소에 `lang=ko|en`이 있으면 그 탭에서는 저장값·브라우저 언어보다 먼저 쓴다.
 *
 * 구글 검색 로봇은 언어 설정 없이 들어와 브라우저 언어 감지만으로는 영어판만 색인한다. 그래서 검색에는
 * 언어를 주소에 실은 주소를 내보낸다. 이 언어는 `yris.language`에 **저장하지 않는다** — 검색으로 한 번
 * 들어온 언어가 사용자의 평소 선택을 덮으면 안 된다. 화면 안 링크는 루트 라우트가 `lang`을 이어 붙이지만
 * 주소창에 직접 친 주소나 `lang` 없는 외부 링크로 옮겨도 언어가 바뀌지 않게 탭 저장소에도 둔다.
 */
export function readEntryLanguage(search: string): Language | null {
  const fromUrl = normalizeLanguage(new URLSearchParams(search).get('lang'))
  try {
    if (fromUrl !== null) {
      window.sessionStorage.setItem(ENTRY_LANGUAGE_KEY, fromUrl)
      return fromUrl
    }
    return normalizeLanguage(window.sessionStorage.getItem(ENTRY_LANGUAGE_KEY))
  } catch {
    return fromUrl
  }
}

export const i18n = i18next.createInstance()

i18n.use(initReactI18next).init({
  lng:
    (typeof window === 'undefined'
      ? null
      : readEntryLanguage(window.location.search)) ??
    detectLanguage(
      readStored(STORAGE_KEYS.language),
      typeof navigator === 'undefined' ? undefined : navigator.language,
    ),
  fallbackLng: FALLBACK_LANGUAGE,
  supportedLngs: SUPPORTED_LANGUAGES,
  resources: {
    ko: { translation: ko },
    en: { translation: en },
  },
  keySeparator: false,
  interpolation: { escapeValue: false },
})

/** 현재 표시 언어. 소비 슬라이스가 `?lang=`·`queryKey`에 실을 값이 이것이다(ARCH §6 LD-10). */
export function currentLanguage(): Language {
  return normalizeLanguage(i18n.language) ?? FALLBACK_LANGUAGE
}

/** 전환 + 지속. `useTranslation` 구독 컴포넌트가 재렌더된다(FR-11). 검색 진입 언어는 여기서 끝난다. */
export async function setLanguage(language: Language): Promise<void> {
  writeStored(STORAGE_KEYS.language, language)
  try {
    window.sessionStorage.removeItem(ENTRY_LANGUAGE_KEY)
  } catch {
    // 탭 저장소가 막힌 브라우저는 처음부터 진입 언어를 붙들지 못했다.
  }
  await i18n.changeLanguage(language)
}

// 문서 언어(`<html lang>`)를 표시 언어에 맞춘다 — 검색엔진과 화면 낭독기가 이 값으로 언어를 읽는다.
if (typeof document !== 'undefined') {
  document.documentElement.lang = currentLanguage()
  i18n.on('languageChanged', () => {
    document.documentElement.lang = currentLanguage()
  })
}
