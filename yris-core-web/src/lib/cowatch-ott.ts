import type { Language } from '@/lib/i18n'
import type { CowatchEpisode, CowatchTitleDetail } from '@/schemas/cowatch'

/**
 * 같이보기 OTT — 방마다 OTT 하나(SPEC-FDH-409-web §3.3, SD-1). 웹이 아는 OTT 값과 그 값을 읽는 도우미의 유일한
 * 자리다. 이 파일 밖에서 `'NETFLIX'`·`'TVING'`·`'COUPANG_PLAY'` 글자를 비교하지 않는다(목·시험 제외).
 *
 * 와이어는 열거값을 닫지 않는다 — 방·편성의 `provider`, 링크의 `provider`는 문자열로 받아 여기서만 가른다.
 * 키가 없거나 null인 방·편성은 TVING 이전 서버가 보낸 넷플릭스 방이고(LD-4), 모르는 값이면 OTT를 모르는
 * 것이다(배지를 빼고 문구는 아는 OTT 이름을 모두 나열). 쿠팡플레이는 cowatch-extension#66에서 더했다.
 */

/** 웹이 아는 OTT — 카드·링크 순서다(cowatch-api `links` 순서와 같다). */
export const OTT_PROVIDERS = ['NETFLIX', 'TVING', 'COUPANG_PLAY'] as const

export type OttProvider = (typeof OTT_PROVIDERS)[number]

/** 회차의 OTT 링크 하나 — 웹은 OTT와 길이만 읽는다(영상 코드·주소는 버린다, NFR-3). */
export type OttLink = CowatchEpisode['links'][number]

/** 설치 안내 주소의 `ott` 인자 값 — 넷플릭스는 싣지 않는다(LD-17). */
export const OTT_SEARCH_PARAMS = ['tving', 'coupang-play'] as const

export type OttSearchParam = (typeof OTT_SEARCH_PARAMS)[number]

export function isOttProvider(value: unknown): value is OttProvider {
  return (OTT_PROVIDERS as readonly unknown[]).includes(value)
}

/** 넷플릭스 방인가 — 모르는 OTT(null)는 아니다. */
export function isNetflix(provider: OttProvider | null): boolean {
  return provider === 'NETFLIX'
}

/** TVING 방인가 — 이용권 줄·확장 규약 3 판정에 쓴다. */
export function isTving(provider: OttProvider | null): boolean {
  return provider === 'TVING'
}

/** 쿠팡플레이 방인가 — 이용권 줄·확장 규약 4 판정에 쓴다. */
export function isCoupangPlay(provider: OttProvider | null): boolean {
  return provider === 'COUPANG_PLAY'
}

/** 방·편성의 OTT — 없음·null은 넷플릭스, 아는 값은 그 값, 그 밖은 null(모르는 OTT). */
export function roomOtt(raw: string | null | undefined): OttProvider | null {
  if (raw === undefined || raw === null) return 'NETFLIX'
  return isOttProvider(raw) ? raw : null
}

/** 회차에서 그 OTT의 첫 링크 — 없으면 `undefined`. */
export function linkFor(
  episode: Pick<CowatchEpisode, 'links'>,
  provider: OttProvider,
): OttLink | undefined {
  return episode.links.find((link) => link.provider === provider)
}

export function hasLink(
  episode: Pick<CowatchEpisode, 'links'>,
  provider: OttProvider,
): boolean {
  return linkFor(episode, provider) !== undefined
}

/** 그 OTT로 본 회차 길이(초) — 링크 길이, 없으면 회차 길이, 그것도 없으면 null. */
export function runtimeOf(
  episode: Pick<CowatchEpisode, 'links' | 'runtimeSec'>,
  provider: OttProvider,
): number | null {
  return linkFor(episode, provider)?.runtimeSec ?? episode.runtimeSec ?? null
}

/** 링크 있는 회차가 하나라도 있는 OTT — {@link OTT_PROVIDERS} 순서. 모르는 OTT 링크는 세지 않는다. */
export function ottsWithLinks(detail: CowatchTitleDetail): OttProvider[] {
  return OTT_PROVIDERS.filter((provider) =>
    detail.seasons.some((season) =>
      season.episodes.some((episode) => hasLink(episode, provider)),
    ),
  )
}

/**
 * i18next `context` 값 — OTT가 든 문장은 `_NETFLIX`·`_TVING`·`_COUPANG_PLAY` 키를 둔다(§3.10). 모르는 OTT면
 * `undefined`라 기본 키(아는 OTT 이름을 모두 나열한 문장)를 쓴다.
 */
export function ottContext(
  provider: OttProvider | null,
): OttProvider | undefined {
  return provider ?? undefined
}

/** 방문 분석 `link_provider` 값 — 소문자, 모르는 OTT면 칸을 뺀다. */
const GA_LINK_PROVIDER = {
  NETFLIX: 'netflix',
  TVING: 'tving',
  COUPANG_PLAY: 'coupang_play',
} as const satisfies Record<OttProvider, string>

export function gaLinkProvider(
  provider: OttProvider | null,
): (typeof GA_LINK_PROVIDER)[OttProvider] | undefined {
  if (provider === null) return undefined
  return GA_LINK_PROVIDER[provider]
}

/** OTT ↔ 설치 안내 주소의 `ott` 인자 — 넷플릭스는 싣지 않는다. */
const SEARCH_PARAM_OF: Record<OttProvider, OttSearchParam | undefined> = {
  NETFLIX: undefined,
  TVING: 'tving',
  COUPANG_PLAY: 'coupang-play',
}

/** 설치 안내 주소의 `ott` 인자 — TVING이면 `tving`, 쿠팡플레이면 `coupang-play`, 그 밖은 싣지 않는다. */
export function ottSearchParam(
  provider: OttProvider | null,
): OttSearchParam | undefined {
  if (provider === null) return undefined
  return SEARCH_PARAM_OF[provider]
}

/** 설치 안내 주소의 `ott` 인자 → OTT. 인자가 없으면 null(방 OTT를 모름). */
export function ottFromSearchParam(
  param: OttSearchParam | undefined,
): OttProvider | null {
  if (param === undefined) return null
  return (
    OTT_PROVIDERS.find((provider) => SEARCH_PARAM_OF[provider] === param) ??
    null
  )
}

/**
 * 푸터 OTT 고지(`footer.ottNotice`의 `{{tvingOwner}}`)의 TVING 상표권자 이름 — 언어마다 한 값(SD-27). 고유명사라
 * 번들 밖에 둔다(넷플릭스 줄의 `Netflix, Inc.`처럼).
 */
export const TVING_TRADEMARK_OWNER: Record<Language, string> = {
  ko: '주식회사 티빙',
  en: 'TVING Corp.',
}

/** 푸터 OTT 고지(`{{coupangPlayOwner}}`)의 쿠팡플레이 상표권자 이름 — 언어마다 한 값(TVING과 같은 자리). */
export const COUPANG_PLAY_TRADEMARK_OWNER: Record<Language, string> = {
  ko: '쿠팡 주식회사',
  en: 'Coupang Corp.',
}
