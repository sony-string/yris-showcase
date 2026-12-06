import { describe, expect, it } from 'vitest'
import {
  FALLBACK_LANGUAGE,
  SUPPORTED_LANGUAGES,
  detectLanguage,
  i18n,
  normalizeLanguage,
  readEntryLanguage,
  setLanguage,
} from '@/lib/i18n'
import { STORAGE_KEYS } from '@/lib/storage'

/**
 * 표시 언어 배선 — SPEC-FDH-26-shell §4 케이스 14·15.
 *
 * 감지 규칙은 i18next 감지 플러그인이 아니라 **순수 함수**가 진다(사용자 결정 2026-07-25).
 * 근거 — ① 규칙이 몇 줄이라 플러그인이 대신 풀어 줄 복잡도가 없고 ② 플러그인의
 * `caches: ['localStorage']` 자동 저장이 FDH-28 D-51("로그아웃 = 최초 방문 상태" →
 * `yris.language` 삭제)과 저장 시점을 다툰다. 이 결정으로 shell SPEC §7 태스크 9의
 * "i18next 언어 감지 플러그인" 문면은 **개정 대상**이다(역류 관찰).
 *
 * 폴백 기본값 결정은 shell 소유다(ARCH §6 LD-10) — 다른 슬라이스는 확정된 표시 언어를
 * `?lang=`로 소비만 한다.
 */
describe('normalizeLanguage', () => {
  it('지역 변종을 기본 언어 코드로 좁힌다', () => {
    expect(normalizeLanguage('ko-KR')).toBe('ko')
    expect(normalizeLanguage('en-US')).toBe('en')
  })

  it('지원 목록 밖의 값은 좁히지 못하고 null을 준다', () => {
    expect(normalizeLanguage('ja')).toBeNull()
    expect(normalizeLanguage('zh-Hans-CN')).toBeNull()
    expect(normalizeLanguage('')).toBeNull()
    expect(normalizeLanguage(null)).toBeNull()
    expect(normalizeLanguage(undefined)).toBeNull()
  })
})

describe('detectLanguage', () => {
  it('저장된 표시 언어가 있으면 브라우저 언어보다 먼저 쓴다', () => {
    expect(detectLanguage('en', 'ko-KR')).toBe('en')
    expect(detectLanguage('ko', 'en-US')).toBe('ko')
  })

  it('첫 방문이면 브라우저 언어를 따른다', () => {
    expect(detectLanguage(null, 'ko-KR')).toBe('ko')
    expect(detectLanguage(null, 'en-GB')).toBe('en')
  })

  it('브라우저 언어가 지원 밖이거나 감지되지 않으면 영어로 폴백한다', () => {
    expect(detectLanguage(null, 'ja')).toBe('en')
    expect(detectLanguage(null, 'fr-FR')).toBe('en')
    expect(detectLanguage(null, undefined)).toBe('en')
  })

  it('저장값이 오염됐으면 무시하고 브라우저 언어로 되돌아간다', () => {
    expect(detectLanguage('klingon', 'ko-KR')).toBe('ko')
    expect(detectLanguage('klingon', 'ja')).toBe('en')
  })
})

describe('i18n 언어 규약', () => {
  it('지원 언어와 폴백이 en·ko 규약대로 설정된다', () => {
    expect(SUPPORTED_LANGUAGES).toStrictEqual(['ko', 'en'])
    expect(FALLBACK_LANGUAGE).toBe('en')
  })
})

describe('readEntryLanguage', () => {
  it('첫 진입 주소의 lang을 그 탭의 언어로 쓰고 표시 언어 저장값에는 남기지 않는다', () => {
    expect(readEntryLanguage('?lang=en&utm_source=x')).toBe('en')
    // 같은 탭에서 lang 없는 주소로 옮겨도 그대로다.
    expect(readEntryLanguage('')).toBe('en')
    expect(window.localStorage.getItem(STORAGE_KEYS.language)).toBeNull()
  })

  it('지원 밖 lang이나 lang 없는 첫 진입이면 없다', () => {
    expect(readEntryLanguage('?lang=ja')).toBeNull()
    expect(readEntryLanguage('?q=a')).toBeNull()
  })

  it('언어를 직접 고르면 검색 진입 언어가 끝난다', async () => {
    readEntryLanguage('?lang=en')
    await setLanguage('ko')

    expect(readEntryLanguage('')).toBeNull()
    expect(window.localStorage.getItem(STORAGE_KEYS.language)).toBe('ko')
  })
})

describe('문서 언어', () => {
  it('표시 언어를 바꾸면 <html lang>이 따라온다', async () => {
    await i18n.changeLanguage('en')
    expect(document.documentElement.lang).toBe('en')
    await i18n.changeLanguage('ko')
    expect(document.documentElement.lang).toBe('ko')
  })
})
