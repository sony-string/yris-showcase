import type {
  CastRow,
  CharacterDecision,
  CharacterList,
  CharacterRow,
  PendingDecision,
} from '@/schemas/characters'
import { CHARACTER_MESSAGES } from './messages'

/**
 * 등장인물 탭의 판정 한 벌 — 신호 판정 · 이름 검색 · 반영 대기 · 카드 열림 · 초상 대상 · SD-6 겹침 · 회차 칸
 * (SPEC-FDH-355-identity-ui §2 · §3.3 · §5, 나누기는 SPEC-FDH-355-split §2). 화면은 이 결과를 그리기만 한다.
 *
 * 칩의 숫자와 그 칩을 눌렀을 때 남는 행 수는 **같은 좁히기 함수**로 센다. 두 벌이면 둘이 어긋나고,
 * 어드민은 그 어긋남을 「데이터가 이상하다」로 읽지 화면 버그로 읽지 않는다.
 *
 * 순환·대기 같은 계약 규칙은 여기 두지 않는다 — 서버가 판정한다(화면이 같은 규칙을 두 벌 갖지 않는다).
 */

/** 신호 칩 — 「전체」 · 「신호 있는 인물」 · 신호 네 종류. 하나만 고른다. */
export const CHARACTER_SIGNALS = [
  'all',
  'any',
  'castUnmatched',
  'castDropped',
  'portraitGap',
  'suspicion',
] as const

export type CharacterSignalFilter = (typeof CHARACTER_SIGNALS)[number]
export type SignalKind = Exclude<CharacterSignalFilter, 'all' | 'any'>

/** 좁히기 세 축 — 주소(search)가 원천이다. */
export interface CharacterFilterState {
  q: string
  signal: CharacterSignalFilter
  pending: boolean
}

/** 걸린 신호 — 정합 의심은 사유가 하나라도 있으면 걸린 것이다. */
export function signalsOf(row: CharacterRow): SignalKind[] {
  const kinds: SignalKind[] = []
  if (row.signals.castUnmatched) kinds.push('castUnmatched')
  if (row.signals.castDropped) kinds.push('castDropped')
  if (row.signals.portraitGap) kinds.push('portraitGap')
  if (row.signals.suspicionReasons.length > 0) kinds.push('suspicion')
  return kinds
}

function matchesSignal(row: CharacterRow, signal: CharacterSignalFilter) {
  if (signal === 'all') return true
  const kinds = signalsOf(row)
  return signal === 'any' ? kinds.length > 0 : kinds.includes(signal)
}

/** 이름 검색 — 무리의 모든 이름(`surface`) · 한국어 표기 · 엔티티 id에 대소문자 무시 부분 일치. */
export function matchesName(row: CharacterRow, q: string) {
  const needle = q.trim().toLowerCase()
  if (needle === '') return true
  const haystack = [
    row.rootEntityId,
    row.displayKo,
    ...row.members.flatMap((member) => [
      member.entityId,
      member.displayKo,
      ...member.names.map((name) => name.surface),
    ]),
  ]
  return haystack.some((value) => value?.toLowerCase().includes(needle))
}

/** AniList 캐릭터 id — 숫자만이다(`r0`·`none`은 아니다). 대기 결정의 `cast_id`는 숫자로도 올 수 있다. */
export function aniListIdOf(value: unknown): string | null {
  if (typeof value === 'number' && Number.isSafeInteger(value) && value > 0) {
    return String(value)
  }
  return typeof value === 'string' && /^\d+$/.test(value) ? value : null
}

/**
 * 초상 대상 그림 — 붙은 초상 → 지금 짝 → 사람이 정한 짝(숫자) → 반영 대기 출연 지정(숫자) 순으로 처음
 * 나온 AniList id. 마지막 자리가 있어 짝을 지정해 둔 채 반영 전에 초상 공개 회차까지 정할 수 있다.
 */
export function portraitTarget(row: CharacterRow): string | null {
  if (row.portrait) return row.portrait.castId
  if (row.castMatch) return row.castMatch.castId
  const designated = aniListIdOf(row.castDesignation)
  if (designated) return designated
  for (const decision of row.pending) {
    if (decision.commandType !== 'cast_designate') continue
    const castId = aniListIdOf(decision.correction?.cast_id)
    if (castId) return castId
  }
  return null
}

/** 초상 대상이 반영 대기 출연 지정에서 왔는가 — 대화 상자가 「쓰는 노드」 줄에 그 사실을 적는다. */
export function isTargetFromPendingDesignation(row: CharacterRow) {
  return (
    row.portrait === null &&
    row.castMatch === null &&
    aniListIdOf(row.castDesignation) === null &&
    portraitTarget(row) !== null
  )
}

/**
 * 행의 반영 대기 결정 — 행에 붙은 것에 그 행의 초상 대상 출연 행에 붙은 초상 결정을 더한다.
 *
 * 서버는 초상 결정을 그 그림이 붙은 행(없으면 짝지어진 행)에 붙인다. 짝이 아직 반영 대기인 인물의 초상
 * 결정은 출연 행에만 실리므로, 그 결정을 내린 행에서 보이고 거둘 수 있게 여기서 합친다.
 */
export function pendingOf(row: CharacterRow, cast: CastRow[]) {
  const target = portraitTarget(row)
  const castPending =
    target === null
      ? []
      : (cast.find((castRow) => castRow.castId === target)?.pending ?? [])
  const seen = new Set(row.pending.map((decision) => decision.commandId))
  return [
    ...row.pending,
    ...castPending.filter((decision) => !seen.has(decision.commandId)),
  ]
}

/** 작품 전체의 반영 대기 결정 수 — 인물 행과 출연 행에 함께 실린 결정은 한 번만 센다. */
export function countPendingDecisions(list: CharacterList) {
  const all: PendingDecision[] = [
    ...list.characters.flatMap((row) => row.pending),
    ...list.cast.flatMap((castRow) => castRow.pending),
  ]
  return new Set(all.map((decision) => decision.commandId)).size
}

/** 세 축이 함께 걸린다 — 서버가 준 순서는 그대로 둔다(화면이 다시 정렬하지 않는다). */
export function narrowCharacters(
  list: CharacterList,
  filter: CharacterFilterState,
) {
  return list.characters.filter(
    (row) =>
      matchesSignal(row, filter.signal) &&
      matchesName(row, filter.q) &&
      (!filter.pending || pendingOf(row, list.cast).length > 0),
  )
}

/** 칩마다 그 칩을 눌렀을 때 남는 행 수 — 좁히기 함수에 칩 값만 바꿔 넣는다. */
export function countBySignal(
  list: CharacterList,
  filter: CharacterFilterState,
) {
  return Object.fromEntries(
    CHARACTER_SIGNALS.map((signal) => [
      signal,
      narrowCharacters(list, { ...filter, signal }).length,
    ]),
  ) as Record<CharacterSignalFilter, number>
}

export type DecisionCard = 'merge' | 'unmerge' | 'cast' | 'portrait' | 'split'

/** 카드마다 닫힌 이유 — null이면 열린 카드다(SPEC §3.3 표의 「열리는 조건」 열). */
export function cardBlockers(
  row: CharacterRow,
  castAvailable: boolean,
): Record<DecisionCard, string | null> {
  return {
    merge: null,
    unmerge: row.members.length >= 2 ? null : CHARACTER_MESSAGES.unmergeBlocked,
    cast: castAvailable ? null : CHARACTER_MESSAGES.castBlocked,
    portrait:
      portraitTarget(row) === null ? CHARACTER_MESSAGES.portraitBlocked : null,
    // 나누기는 늘 열린다 — 이미 나뉜 구성원은 대화 상자에서 고를 수 없게 막는다(split §2 화면).
    split: null,
  }
}

/**
 * 묶기 찾기 — 다른 인물 행만, 이름 검색과 같은 규칙으로. 순환이 될 행·이미 그 인물로 가는 묶기가 대기
 * 중인 행도 거르지 않는다 — 서버가 판정한다.
 */
export function mergeCandidates(
  row: CharacterRow,
  characters: CharacterRow[],
  q: string,
) {
  if (q.trim() === '') return []
  return characters.filter(
    (other) => other.rootEntityId !== row.rootEntityId && matchesName(other, q),
  )
}

/** 출연 지정 대상 행 — AniList id가 있는 행만이다(`r0` 등은 뺀다). */
function designatable(cast: CastRow[]) {
  return cast.filter((castRow) => aniListIdOf(castRow.castId) !== null)
}

/** 후보 행 — 자동 대조가 찾은 순서대로. 출연 목록에 없는 id는 고를 행이 없어 뺀다. */
export function candidateCast(row: CharacterRow, cast: CastRow[]) {
  const rows = designatable(cast)
  return row.castCandidates.flatMap((castId) =>
    rows.filter((castRow) => castRow.castId === castId),
  )
}

/** 출연 목록 전체 찾기 — 본명 · 원어 이름 · 별칭에 부분 일치. 빈 검색어는 아무것도 찾지 않는다. */
export function searchCast(cast: CastRow[], q: string) {
  const needle = q.trim().toLowerCase()
  if (needle === '') return []
  return designatable(cast).filter((castRow) =>
    [castRow.nameFull, castRow.nameNative, ...castRow.altNames].some((value) =>
      value?.toLowerCase().includes(needle),
    ),
  )
}

/**
 * SD-6 겹침 — 고른 출연 행을 이미 짝(자동이든 사람이 정했든)으로 가진 다른 인물 행. 확정은 막지 않는다 —
 * 같은 사람인지는 검수자가 판단하고, 화면은 노드 둘이 설 수 있음만 알린다.
 */
export function castPartners(
  castId: string,
  row: CharacterRow,
  characters: CharacterRow[],
) {
  return characters.filter(
    (other) =>
      other.rootEntityId !== row.rootEntityId &&
      (other.castMatch?.castId === castId || other.castDesignation === castId),
  )
}

export type PortraitChoice = 'auto' | 'from' | 'hidden'

export interface PortraitValue {
  choice: PortraitChoice
  revealFrom: number | null
}

/** 지금 사람 값 — 출연 행의 `hidden` · `revealFrom`. 둘 다 없으면(행이 없어도) 자동이다. */
export function currentPortraitValue(
  castRow: CastRow | undefined,
): PortraitValue {
  if (castRow?.hidden) return { choice: 'hidden', revealFrom: null }
  if (castRow?.revealFrom != null) {
    return { choice: 'from', revealFrom: castRow.revealFrom }
  }
  return { choice: 'auto', revealFrom: null }
}

/**
 * 회차 칸 — `min` 이상의 정수만 값이다(빈 값 · 1.5는 아니다). 초상 「N화부터」는 1, 나누기 기준 회차는 2부터다
 * (앞에 남는 회차가 있어야 한다 — split US-4 수용기준 3).
 */
export function parseEpisodeFrom(text: string, min: number) {
  const trimmed = text.trim()
  if (!/^\d+$/.test(trimmed)) return null
  const value = Number(trimmed)
  return Number.isSafeInteger(value) && value >= min ? value : null
}

/**
 * 초상 결정 — 지금 값에서 바뀌지 않았거나 회차가 값이 아니면 null이고 확정이 꺼진다. 「자동」은 사람
 * 값을 지우는 해제다(별도 반대 단추가 없다).
 */
export function portraitDecision(
  castId: string,
  current: PortraitValue,
  choice: PortraitChoice,
  episodeText: string,
): CharacterDecision | null {
  if (choice === 'from') {
    const revealFrom = parseEpisodeFrom(episodeText, 1)
    if (revealFrom === null) return null
    if (current.choice === 'from' && current.revealFrom === revealFrom) {
      return null
    }
    return { commandType: 'portrait_reveal', castId, revealFrom }
  }
  if (choice === current.choice) return null
  return choice === 'hidden'
    ? { commandType: 'portrait_reveal', castId, hidden: true }
    : { commandType: 'portrait_reveal_clear', castId }
}
