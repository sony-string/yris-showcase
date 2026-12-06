import { hasPlayableLink, linkOf, providerLabel } from '@/lib/cowatch-links'
import type { Provider } from '@/lib/cowatch-links'
import type { CowatchEpisode } from '@/schemas/cowatch-titles'

/**
 * 편성·봇 창의 OTT 칸 공용 (SPEC-FDH-409-admin §2 「편성·봇」·§3.11).
 *
 * 「링크 있음」은 `lib/cowatch-links.ts` `hasPlayableLink` 하나로 판정하고, 이 파일은 두 창이 함께 쓰는 OTT
 * 칸 규칙(기본값·바꿀 때 비우기·OTT 길이·문구 조각)만 둔다.
 */

/** OTT 칸·열 이름 — 두 창(편성·봇)이 같은 글이다. */
export const OTT_LABEL = 'OTT'

/** 새로 만들 때 OTT 기본값 — 넷플릭스(SD-5). */
export const DEFAULT_PROVIDER: Provider = 'NETFLIX'

/** 「{OTT} 링크」 — 「넷플릭스 링크」·「TVING 링크」·「쿠팡플레이 링크」. 모르는 값은 원문이다. */
export function linkName(provider: string): string {
  return `${providerLabel(provider)} 링크`
}

type LinkedEpisode = Pick<CowatchEpisode, 'cowatchEpisodeId' | 'links'>

/** 그 OTT 링크가 있는 회차 수. */
export function linkCountOf(
  episodes: readonly Pick<CowatchEpisode, 'links'>[],
  provider: Provider,
): number {
  return episodes.filter((episode) => hasPlayableLink(episode, provider)).length
}

/**
 * OTT를 바꿀 때 고른 회차를 둘지 — 새 OTT 링크가 없는 회차면 비운다(null). 작품 회차를 아직 못 받았으면
 * 판정할 수 없어 그대로 둔다(검사는 회차를 받은 뒤 칸 오류로 한다).
 */
export function keepIfLinked(
  episodes: readonly LinkedEpisode[] | undefined,
  cowatchEpisodeId: number | null,
  provider: Provider,
): number | null {
  if (cowatchEpisodeId === null || episodes === undefined) {
    return cowatchEpisodeId
  }
  const episode = episodes.find(
    (candidate) => candidate.cowatchEpisodeId === cowatchEpisodeId,
  )
  return episode !== undefined && hasPlayableLink(episode, provider)
    ? cowatchEpisodeId
    : null
}

/**
 * 고른 OTT의 회차 길이(초) — TVING·쿠팡플레이는 그 OTT 링크 초 → 회차 `runtimeSec`, 넷플릭스는 회차
 * `runtimeSec`(넷플릭스 링크에는 길이가 없다, SD-16). 없으면 null이고 대체값(TMDB 분 × 60 · 1,440초)은 쓰는 곳이 정한다
 * (SPEC-FDH-409-admin §3.6 길이 표).
 */
export function ottRuntimeSec(
  episode: Pick<CowatchEpisode, 'links' | 'runtimeSec'>,
  provider: Provider,
): number | null {
  if (provider !== 'NETFLIX') {
    const link = linkOf(episode, provider)
    if (link !== null && link.runtimeSec !== null) return link.runtimeSec
  }
  return episode.runtimeSec
}
