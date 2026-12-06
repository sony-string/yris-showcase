import type { Provider } from '@/lib/ott/providers'
import type { TitleEpisodes, TitleLink } from '@/sync/engine/schemas'

/**
 * 패널의 회차 링크 판정(SPEC-FDH-409-extension §2.5 · §2.7 · §2.9 · §3.5 · ARCH-FDH-409 LD-4·LD-8).
 *
 * 순수 함수다. 작품 조회 `links[]`에서 방 OTT 링크를 고르고(옛 서버면 넷플릭스 방만 옛 칸으로), 짧은 끝
 * (TVING 미리보기 끝)과 건너뛰기 종류를 판정한다. 건너뛰기 구간은 칸마다 탭 보고의 페이지 값이 먼저,
 * 없으면 링크 값이다(SD-36 — TVING 링크 구간은 늘 null).
 */

export type TitleEpisode = TitleEpisodes['seasons'][number]['episodes'][number]

export interface RoomLink {
  videoId: string
  url: string
  /** `runtimeSec × 1000`. */
  runtimeMs: number | null
  /** 초 × 1000. */
  openingMs: [number, number] | null
  recapMs: [number, number] | null
}

/** 건너뛰기 착지 폭, 붙은 구간(요약 끝 ↔ 오프닝 시작) 폭. */
export const SKIP_LANDING_MS = 1_000
/** 짧은 끝 — 링크 길이의 이 비율보다 앞에서 끝나면 미리보기 끝(SD-4). */
export const SHORT_END_RATIO = 0.5
/** 같은 방 영상·같은 탭 코드 쌍을 다시 되돌리지 않는 시간(§2.8). */
export const EPISODE_REVERT_DEDUP_MS = 60_000

function rangeMs(range: [number, number] | null): [number, number] | null {
  return range === null ? null : [range[0] * 1000, range[1] * 1000]
}

function positiveSecToMs(sec: number | null | undefined): number | null {
  return typeof sec === 'number' && sec > 0 ? sec * 1000 : null
}

function fromLink(link: TitleLink): RoomLink {
  return {
    videoId: link.videoId,
    url: link.url,
    runtimeMs: positiveSecToMs(link.runtimeSec),
    openingMs: rangeMs(link.openingSec),
    recapMs: rangeMs(link.recapSec),
  }
}

/**
 * 회차의 방 링크 — `links[]`에서 `provider`가 방 OTT인 첫 항목. `links` 키가 없으면(옛 서버) 넷플릭스 방만
 * 옛 칸(`urlStatus` OK·`netflixVideoId`·`netflixUrl`, 길이는 옛 `runtimeSec`)으로 만들고 링크 방(TVING·
 * 쿠팡플레이)은 없음.
 */
export function roomLinkOf(
  episode: TitleEpisode,
  provider: Provider,
): RoomLink | null {
  if (episode.links !== undefined) {
    const link = episode.links.find((entry) => entry.provider === provider)
    return link === undefined ? null : fromLink(link)
  }
  if (provider !== 'NETFLIX') return null
  const { urlStatus, netflixVideoId, netflixUrl } = episode
  if (urlStatus !== 'OK' || netflixVideoId === null || netflixUrl === null) {
    return null
  }
  return {
    videoId: netflixVideoId,
    url: netflixUrl,
    runtimeMs: positiveSecToMs(episode.runtimeSec),
    openingMs: null,
    recapMs: null,
  }
}

/** 시즌·화 순서로 편 회차들(`receiveTitle` 순서 규칙). */
function orderedEpisodes(title: TitleEpisodes): TitleEpisode[] {
  return [...title.seasons]
    .sort((a, b) => a.number - b.number)
    .flatMap((season) =>
      [...season.episodes].sort((a, b) => a.number - b.number),
    )
}

/** 그 회차(`cowatchEpisodeId`)가 작품 조회에 있으면 그 회차. */
export function episodeOf(
  title: TitleEpisodes,
  cowatchEpisodeId: number,
): TitleEpisode | null {
  return (
    orderedEpisodes(title).find(
      (episode) => episode.cowatchEpisodeId === cowatchEpisodeId,
    ) ?? null
  )
}

/** 시즌·화 순서에서 방 회차 다음 회차들 중 방 OTT 링크가 있는 첫 회차의 링크. */
export function nextLinkOf(
  title: TitleEpisodes,
  roomEpisodeId: number,
  provider: Provider,
): RoomLink | null {
  const episodes = orderedEpisodes(title)
  const index = episodes.findIndex(
    (episode) => episode.cowatchEpisodeId === roomEpisodeId,
  )
  if (index < 0) return null
  for (const episode of episodes.slice(index + 1)) {
    const link = roomLinkOf(episode, provider)
    if (link !== null) return link
  }
  return null
}

/** 짧은 끝 — `ended`이고 링크 길이가 있고 위치가 링크 길이 × 0.5보다 작음(§2.7). */
export function isShortEnd(
  report: { ended: boolean; positionMs: number },
  runtimeMs: number | null,
): boolean {
  return (
    report.ended &&
    runtimeMs !== null &&
    report.positionMs < runtimeMs * SHORT_END_RATIO
  )
}

/** 건너뛰기 판정에 쓰는 두 구간(ms). `RoomLink`도 그대로 넘길 수 있다. */
export type SkipRanges = Pick<RoomLink, 'openingMs' | 'recapMs'>

/**
 * 칸마다 페이지 값(초 × 1000) 먼저, 없으면 링크 값. 둘 다 없으면 null(§2.9 · §3.5 · SD-36). `page`는 이동으로
 * 본 탭 보고, `link`는 방 링크(작품 조회가 없으면 null).
 */
export function skipRangesOf(
  page: { pageOpeningSec?: [number, number]; pageRecapSec?: [number, number] },
  link: RoomLink | null,
): SkipRanges {
  return {
    openingMs: rangeMs(page.pageOpeningSec ?? null) ?? link?.openingMs ?? null,
    recapMs: rangeMs(page.pageRecapSec ?? null) ?? link?.recapMs ?? null,
  }
}

function inRange(range: [number, number], atMs: number): boolean {
  return range[0] <= atMs && atMs < range[1]
}

function landsAt(endMs: number, atMs: number): boolean {
  return Math.abs(atMs - endMs) <= SKIP_LANDING_MS
}

/**
 * 건너뛰기 종류(§2.9) — 이동 전 기대 위치 `fromMs`, 보고 위치 `toMs`. 첫 맞는 줄:
 * 요약(요약 안 → 요약 끝 ±1초) · 붙은 구간(요약 끝과 오프닝 시작 차이 1초 이하, 요약 안 → 오프닝 끝
 * ±1초, 요약 줄) · 오프닝(오프닝 안 → 오프닝 끝 ±1초). 「구간 안」은 `시작 ≤ from < 끝`.
 */
export function skipKindOf(
  fromMs: number,
  toMs: number,
  ranges: SkipRanges,
): 'intro' | 'recap' | null {
  const { recapMs: recap, openingMs: opening } = ranges
  if (recap !== null && inRange(recap, fromMs)) {
    if (landsAt(recap[1], toMs)) return 'recap'
    const joined =
      opening !== null && Math.abs(opening[0] - recap[1]) <= SKIP_LANDING_MS
    if (joined && landsAt(opening[1], toMs)) return 'recap'
  }
  if (opening !== null && inRange(opening, fromMs)) {
    if (landsAt(opening[1], toMs)) return 'intro'
  }
  return null
}
