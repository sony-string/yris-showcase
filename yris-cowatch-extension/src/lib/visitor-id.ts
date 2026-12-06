import { browser } from 'wxt/browser'
import type { Browser } from 'wxt/browser'
import { env } from '@/lib/env'

/**
 * 방문자 번호 — core-api가 심는 `yris_vid` 쿠키(api 호스트 전용, `Path=/v1`)를 읽어 메모리에 둔다.
 * 패널과 서비스 워커가 각자 이 모듈을 쓰고, 정본은 쿠키 하나다(사본을 저장소에 두지 않는다).
 *
 * - 값은 요청 헤더(`X-Yris-Visitor-Id`)에만 싣는다. 콘솔·`chrome.storage`·메시지에 남기지 않는다
 * - 넷플릭스 탭 스크립트(`src/player/**`)는 이 모듈을 쓰지 않는다
 */

export const VISITOR_COOKIE = 'yris_vid'
export const VISITOR_HEADER = 'X-Yris-Visitor-Id'

/** core-api `VisitorIdFilter`와 같은 형식 — 8-4-4-4-12 16진. */
const VISITOR_ID_PATTERN =
  /^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$/

/** 형식이 맞으면 소문자, 아니면 `null`. */
export function normalizeVisitorId(
  raw: string | null | undefined,
): string | null {
  if (!raw || !VISITOR_ID_PATTERN.test(raw)) return null
  return raw.toLowerCase()
}

function visitorCookieUrl(): string {
  return `${env.coreApiBaseUrl}/v1/`
}

/** core 주소 `/v1`로 가는 `yris_vid`인가 — 도메인 쿠키(`.yris.live`)도 받는다. */
export function isCoreVisitorCookie(cookie: Browser.cookies.Cookie): boolean {
  if (cookie.name !== VISITOR_COOKIE) return false
  const url = new URL(visitorCookieUrl())
  const domain = cookie.domain.replace(/^\./, '')
  const domainMatches =
    url.hostname === domain || url.hostname.endsWith(`.${domain}`)
  return domainMatches && url.pathname.startsWith(cookie.path)
}

let cached: string | null = null
/** 쿠키 알림마다 늘린다 — 알림보다 늦게 끝난 쿠키 읽기가 새 값을 덮지 않게 한다. */
let generation = 0
let listening = false

function handleCookieChanged(info: Browser.cookies.CookieChangeInfo): void {
  if (!isCoreVisitorCookie(info.cookie)) return
  if (info.removed) {
    // 덮어쓰기는 지우고 바로 새 값을 심는 순서라, 뒤따르는 설정 알림이 값을 바꾼다.
    if (info.cause === 'overwrite') return
    generation += 1
    cached = null
    return
  }
  generation += 1
  cached = normalizeVisitorId(info.cookie.value)
}

function listenOnce(): void {
  if (listening) return
  listening = true
  browser.cookies.onChanged.addListener(handleCookieChanged)
}

/** 캐시 → 쿠키 순서로 읽는다. 없거나 형식이 틀리거나 읽기에 실패하면 `null`이다. reject하지 않는다. */
export async function getVisitorId(): Promise<string | null> {
  try {
    listenOnce()
    if (cached !== null) return cached
    const startedAt = generation
    const cookie = await browser.cookies.get({
      url: visitorCookieUrl(),
      name: VISITOR_COOKIE,
    })
    const value = normalizeVisitorId(cookie?.value)
    if (generation !== startedAt) return cached
    // 없음·읽기 실패는 담지 않는다 — 다음 요청이 다시 읽는다.
    if (value !== null) cached = value
    return value
  } catch {
    // 오류 객체에 쿠키 값이 섞일 일은 없지만, 번호에 닿는 것은 아무것도 남기지 않는다.
    console.warn('[yris] 방문자 번호 쿠키를 읽지 못했습니다')
    return null
  }
}

/** 시험용 — 캐시를 비우고 쿠키 알림 처리기를 걷는다. */
export function resetVisitorIdForTest(): void {
  cached = null
  generation += 1
  if (!listening) return
  listening = false
  browser.cookies?.onChanged.removeListener(handleCookieChanged)
}
