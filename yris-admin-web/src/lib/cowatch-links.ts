import type { CowatchEpisode } from '@/schemas/cowatch-titles'

/**
 * 같이보기 회차의 OTT 링크 판정 — 「링크 있음」은 이 파일 하나로 판정한다(SPEC-FDH-409-admin §3.11).
 *
 * 회차의 링크는 작품 조회 `episodes[].links[]`(OTT마다 한 줄)다. 옛 넷플릭스 칸(`netflixVideoId`)은 한
 * 릴리스 동안 같은 값으로 남지만 판정에 쓰지 않는다 — 판정이 화면마다 흩어지면 OTT 하나를 더할 때 어긋난
 * 사본이 남는다.
 */

/** 같이보기가 링크를 다루는 OTT — 와이어 값 그대로(대문자). */
export const PROVIDERS = ['NETFLIX', 'TVING', 'COUPANG_PLAY'] as const
export type Provider = (typeof PROVIDERS)[number]

/** OTT 이름 — 모르는 값은 원문 그대로 그린다(US-7.4). */
const PROVIDER_LABELS: Record<string, string> = {
  NETFLIX: '넷플릭스',
  TVING: 'TVING',
  COUPANG_PLAY: '쿠팡플레이',
}

export function providerLabel(provider: string): string {
  return PROVIDER_LABELS[provider] ?? provider
}

/** 와이어 값이 아는 OTT인가. */
export function isProvider(value: unknown): value is Provider {
  return (PROVIDERS as readonly unknown[]).includes(value)
}

/** 그 OTT로 볼 수 있는 링크가 있는가 — 사라진 링크(`videoId` null)는 링크가 아니다. */
export function hasPlayableLink(
  episode: Pick<CowatchEpisode, 'links'>,
  provider: Provider,
): boolean {
  return episode.links.some(
    (link) => link.provider === provider && link.videoId !== null,
  )
}

/** 그 OTT의 링크 한 줄(사라짐 포함). 없으면 null. */
export function linkOf(
  episode: Pick<CowatchEpisode, 'links'>,
  provider: Provider,
): CowatchEpisode['links'][number] | null {
  return episode.links.find((link) => link.provider === provider) ?? null
}
