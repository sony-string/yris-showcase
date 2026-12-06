/**
 * OTT 목록(SPEC-FDH-409-extension §2.1 · §3.2 · ARCH-FDH-409 LD-6).
 *
 * 백그라운드(넘김·회차 열기·되돌림)·패널(입장 뒤 탭 옮김·재생 화면 떠남·탭 통로)·탭 스크립트(회차 코드)가
 * 함께 쓰는 주소 규칙이다. 주소의 OTT는 `providerOf` 하나로 판정한다 — `https:`이고 host가 표와 정확히
 * 같을 때만 그 OTT다. `tving.com`·`m.tving.com`은 TVING이 `www`로 넘기므로 `www`만 본다. 쿠팡플레이도
 * 맨 도메인을 `www`로 넘기므로 `www`만 본다(cowatch-extension#66 계약 §2).
 *
 * TVING·쿠팡플레이 코드 식은 cowatch-api 보고 검사 식(DB CHECK)과 같아야 한다(SPEC §6 · 계약 §2·§3).
 * TVING 코드는 회차 `E`+9자리와 영화 `M`+1~9자리 두 꼴이다(FDH-409 SD-40 — 영화 재생 화면은 `/player/M…`.
 * 오래된 영화는 `M38433`처럼 짧은 번호가 재생 주소·페이지 데이터에 그대로 쓰인다).
 */

export type Provider = 'NETFLIX' | 'TVING' | 'COUPANG_PLAY'

/** 쿠팡플레이 작품·회차 UUID(소문자만, 계약 §2). */
const COUPANG_PLAY_UUID =
  '[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}'

interface ProviderEntry {
  host: string
  /** 재생 화면 경로 — 1번 묶음이 회차 코드. 쿼리·해시는 보지 않는다. */
  watchPath: RegExp
  /** 회차 코드 식. */
  videoId: RegExp
  watchUrl(videoId: string): string
}

const PROVIDERS: Record<Provider, ProviderEntry> = {
  NETFLIX: {
    host: 'www.netflix.com',
    watchPath: /^\/watch\/([0-9]{1,20})(\/|$)/,
    videoId: /^[0-9]{1,20}$/,
    watchUrl: (videoId) => `https://www.netflix.com/watch/${videoId}`,
  },
  TVING: {
    host: 'www.tving.com',
    watchPath: /^\/player\/(E[0-9]{9}|M[0-9]{1,9})(\/|$)/,
    videoId: /^(?:E[0-9]{9}|M[0-9]{1,9})$/,
    watchUrl: (videoId) => `https://www.tving.com/player/${videoId}`,
  },
  // 재생 화면 `/play/<회차 UUID>/episode`(앱 안에서 연 주소엔 쿼리가 붙지만 경로만 본다). `/play/<UUID>`만
  // 열어도 쿠팡플레이가 `/episode`를 붙인다(11-17 실측).
  COUPANG_PLAY: {
    host: 'www.coupangplay.com',
    watchPath: new RegExp(`^/play/(${COUPANG_PLAY_UUID})(/|$)`),
    videoId: new RegExp(`^${COUPANG_PLAY_UUID}$`),
    watchUrl: (videoId) =>
      `https://www.coupangplay.com/play/${videoId}/episode`,
  },
}

const PROVIDER_NAMES = Object.keys(PROVIDERS) as Provider[]

/** 세 OTT 코드 식의 합. 탭 메시지 스키마가 쓴다. */
export const VIDEO_ID_PATTERN = new RegExp(
  `^(?:[0-9]{1,20}|E[0-9]{9}|M[0-9]{1,9}|${COUPANG_PLAY_UUID})$`,
)

/** 'NETFLIX'·'TVING'·'COUPANG_PLAY'면 그 값, 아니면 null. */
export function parseProvider(value: unknown): Provider | null {
  return typeof value === 'string' &&
    (PROVIDER_NAMES as string[]).includes(value)
    ? (value as Provider)
    : null
}

function parseUrl(value: unknown): URL | null {
  if (typeof value !== 'string') return null
  try {
    return new URL(value)
  } catch {
    return null
  }
}

/** https:이고 host가 표와 같으면 그 OTT. */
export function providerOf(url: unknown): Provider | null {
  const parsed = parseUrl(url)
  if (parsed === null || parsed.protocol !== 'https:') return null
  return (
    PROVIDER_NAMES.find(
      (provider) => PROVIDERS[provider].host === parsed.hostname,
    ) ?? null
  )
}

/** 그 OTT 재생 화면 경로의 회차 코드. 재생 화면이 아니면 `null`. */
export function watchVideoIdOf(
  provider: Provider,
  pathname: string,
): string | null {
  return PROVIDERS[provider].watchPath.exec(pathname)?.[1] ?? null
}

/** 어느 OTT든 재생 화면 주소면 참. */
export function isWatchUrl(url: unknown): boolean {
  const provider = providerOf(url)
  if (provider === null) return false
  return watchVideoIdOf(provider, new URL(url as string).pathname) !== null
}

/** 그 OTT 코드 식에 맞는 회차 코드인가. */
export function isVideoIdOf(provider: Provider, videoId: string): boolean {
  return PROVIDERS[provider].videoId.test(videoId)
}

/** 그 OTT 회차 코드의 재생 화면 주소. */
export function watchUrlOf(provider: Provider, videoId: string): string {
  return PROVIDERS[provider].watchUrl(videoId)
}
