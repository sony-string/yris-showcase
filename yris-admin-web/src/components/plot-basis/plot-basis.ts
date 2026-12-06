import type { PlotBasisEpisode, SubtitleBasis } from '@/schemas/anime'

/**
 * 회차 칸의 모양 규칙 (SPEC-FDH-135-plot-basis-ui §5) — 편집 화면의 회차 목록과 잡 실행 카드가 함께 쓴다.
 *
 * 원천 판정은 서버가 내린 값 그대로다(D-13). 화면이 가르는 것은 수집 전 회차가 자동인지 자막 지정인지
 * 하나뿐이고, 그 재료는 등록 설정의 회차 지정이다.
 */

/** 정해진 원천 둘(`wiki`·`subtitle`)과 수집 전 회차의 두 갈래(`auto`·`designated`). */
export type CellKind = 'wiki' | 'subtitle' | 'auto' | 'designated'

export const CELL_LABELS: Record<CellKind, string> = {
  wiki: '위키',
  subtitle: '자막',
  auto: '수집 전 자동',
  designated: '수집 전 자막 지정',
}

/** 칸 하나의 크기·글자 — 회차 목록의 버튼 칸과 잡 실행 카드의 읽기 전용 칸이 같은 값을 쓴다. */
export const CELL_BASE_CLASS =
  'inline-flex h-8 w-10 shrink-0 items-center justify-center rounded-[4px] text-[12px] tabular-nums'

/** 정해진 원천은 면, 수집 전 회차는 테두리 — 바꿀 수 있는지가 모양에서 먼저 보인다. */
export const CELL_CLASSES: Record<CellKind, string> = {
  wiki: 'bg-blue-subtle text-blue-vivid',
  subtitle: 'bg-red-subtle text-red-vivid',
  auto: 'bg-surface text-secondary border border-dashed border-border-strong',
  designated: 'bg-surface text-red-vivid border-2 border-red-ring font-bold',
}

export function isDesignated(ordinal: number, basis: SubtitleBasis): boolean {
  return (
    basis.ordinals.includes(ordinal) ||
    (basis.fromOrdinal !== null && ordinal >= basis.fromOrdinal)
  )
}

export function cellKind(
  episode: Pick<PlotBasisEpisode, 'episodeOrdinal' | 'state'>,
  basis: SubtitleBasis,
): CellKind {
  if (episode.state !== 'pending') return episode.state
  return isDesignated(episode.episodeOrdinal, basis) ? 'designated' : 'auto'
}

/** 회차 목록의 마지막 통산 회차. 목록이 비면 0이라 끝 줄이 「1화 이후」가 된다. */
export function lastOrdinal(episodes: readonly PlotBasisEpisode[]): number {
  return episodes.at(-1)?.episodeOrdinal ?? 0
}

/**
 * 끝 줄 「N화 이후」의 N — 마지막 회차 다음이다. 다른 경로로 그보다 뒤에서 시작하는 지정이 저장돼
 * 있으면 그 회차를 그대로 보인다 — 마지막 회차 다음으로 그리면 그 사이 회차가 지정된 것처럼 읽힌다.
 */
export function tailStart(last: number, fromOrdinal: number | null): number {
  return fromOrdinal === null ? last + 1 : Math.max(last + 1, fromOrdinal)
}
