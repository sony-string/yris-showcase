import type {
  CowatchEpisode,
  LinkSuggestionRow,
} from '@/schemas/cowatch-titles'
import { formatRanges } from './display'

/**
 * ③ 우리 회차 연결의 줄 초안(SPEC-FDH-230-web §3.5 ③ 표).
 *
 * 줄은 **우리 회차**다 — 우리 회차마다 같이보기 회차 하나를 고른다. 저장 본문은 반대로
 * 같이보기 회차 기준(`links[]`)이라 보내기 전에 뒤집는다. 초안은 이 화면에만 있고 저장해야 남는다.
 */

/** 우리 회차 번호(`episodeId`) → 고른 같이보기 회차 번호. null = 매칭 안 됨. */
export type LinkDraft = Record<number, number | null>

export type RowState = 'auto' | 'manual' | 'unmatched' | 'used'

export const ROW_STATE_LABELS: Record<Exclude<RowState, 'used'>, string> = {
  auto: '자동 매칭',
  manual: '직접 지정',
  unmatched: '매칭 안 됨',
}

/**
 * 처음 값 — 이미 이은 우리 작품이면 저장된 짝, 새로 고른 작품이면 제안.
 * 다른 같이보기 작품이 쓴 줄은 고를 수 없어 비워 둔다.
 */
export function createDraft(
  rows: LinkSuggestionRow[],
  isLinkedAnime: boolean,
): LinkDraft {
  return Object.fromEntries(
    rows.map((row) => [
      row.episodeId,
      row.usedByCowatchTitleId !== null
        ? null
        : isLinkedAnime
          ? row.currentCowatchEpisodeId
          : row.suggestedCowatchEpisodeId,
    ]),
  )
}

/** 「처음부터 다시 매칭」 — 제안 값으로 되돌린다. */
export function suggestedDraft(rows: LinkSuggestionRow[]): LinkDraft {
  return createDraft(rows, false)
}

export function rowState(
  row: LinkSuggestionRow,
  value: number | null,
): RowState {
  if (row.usedByCowatchTitleId !== null) return 'used'
  if (value === null) return 'unmatched'
  return value === row.suggestedCowatchEpisodeId ? 'auto' : 'manual'
}

/** 줄마다 처음 값과 다른가. */
export function isDirty(draft: LinkDraft, initial: LinkDraft): boolean {
  return Object.keys(initial).some(
    (key) => (draft[Number(key)] ?? null) !== (initial[Number(key)] ?? null),
  )
}

/** 같은 같이보기 회차를 고른 줄들 — 그 줄을 표시하고 저장을 끈다. */
export function duplicateRows(draft: LinkDraft): Set<number> {
  const byCowatch = new Map<number, number[]>()
  for (const [episodeId, value] of Object.entries(draft)) {
    if (value === null) continue
    byCowatch.set(value, [...(byCowatch.get(value) ?? []), Number(episodeId)])
  }
  return new Set(
    [...byCowatch.values()].filter((rows) => rows.length > 1).flat(),
  )
}

/** 저장 본문 — 값이 있는 줄만, 같이보기 회차 순으로 뒤집는다. */
export function toLinks(
  draft: LinkDraft,
): { cowatchEpisodeId: number; episodeId: number }[] {
  return Object.entries(draft)
    .filter((entry): entry is [string, number] => entry[1] !== null)
    .map(([episodeId, cowatchEpisodeId]) => ({
      cowatchEpisodeId,
      episodeId: Number(episodeId),
    }))
    .sort((a, b) => a.cowatchEpisodeId - b.cowatchEpisodeId)
}

export function draftChips(rows: LinkSuggestionRow[], draft: LinkDraft) {
  const counts = { auto: 0, manual: 0, unmatched: 0 }
  for (const row of rows) {
    const state = rowState(row, draft[row.episodeId] ?? null)
    if (state === 'auto') counts.auto += 1
    else if (state === 'manual') counts.manual += 1
    else counts.unmatched += 1
  }
  return counts
}

/** 어느 줄도 고르지 않은 같이보기 회차의 통산 번호. */
export function unusedCowatchNumbers(
  episodes: CowatchEpisode[],
  draft: LinkDraft,
): number[] {
  const chosen = new Set(Object.values(draft).filter((value) => value !== null))
  return episodes
    .filter((episode) => !chosen.has(episode.cowatchEpisodeId))
    .map((episode) => episode.cumulativeNumber)
}

export function unusedCowatchRanges(
  episodes: CowatchEpisode[],
  draft: LinkDraft,
): string {
  return formatRanges(unusedCowatchNumbers(episodes, draft))
}

/**
 * 저장된 연결이 가리키는 우리 회차 중 연결안에 없는 것의 수 — 메타 게시가 우리 회차 행을 다시
 * 만들면 생긴다(ARCH §7). 다른 우리 작품의 연결안을 보고 있으면 세지 않는다.
 */
export function missingLinkedCount(
  episodes: CowatchEpisode[],
  rows: LinkSuggestionRow[],
): number {
  const known = new Set(rows.map((row) => row.episodeId))
  return episodes.filter(
    (episode) => episode.episodeId !== null && !known.has(episode.episodeId),
  ).length
}
