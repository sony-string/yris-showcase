import { describeCommandType } from '@/components/anime-overview/command-display'
import { describeDigestFailure } from '@/components/command-row-labels'
import { ApiError } from '@/lib/fetch-client'
import { formatTimestamp } from '@/lib/format-timestamp'
import type {
  CastRow,
  CharacterList,
  CharacterMember,
  CharacterRow,
  PendingDecision,
} from '@/schemas/characters'
import type { CharacterSignalFilter, SignalKind } from './rules'

/**
 * 등장인물 탭의 문구 — 스펙의 표(열 §3.2 · 카드 §3.3 · 대기 줄과 오류 §3.4)가 원천이고 코드에서는 이
 * 파일이 그 표다. 같은 문장이 여러 컴포넌트에 흩어지면 표와 어긋난 사본이 남는다.
 *
 * 스펙 표는 뜻을 정하고, 어미는 다른 탭처럼 「~습니다」체로 그린다(안내도 「~합니다」 한 가지). 명사구
 * 라벨 · 단추 · 칩 이름은 그대로다.
 *
 * 다른 탭과 달리 서버의 `detail`을 그린다 — 이 계약의 거절 문장(가면↔본명 · 순환 등)은 사람이 읽으라고
 * 쓴 한국어다(identity-api §2 결정 적재). `detail`은 받은 글 그대로라 어미를 맞추지 않는다.
 */
export const CHARACTER_MESSAGES = {
  loading: '불러오는 중…',
  loadFailed: '불러오지 못했습니다',
  basisLabel: '신호 기준',
  noSignalRecord: '신호 기록 없음 — 반영 실행 뒤 생깁니다',
  timingLabel: '결정이 들어가는 때',
  timing: '다음 반영 실행 — 작품 개요 탭',
  recordLabel: '결정 기록',
  recordLink: '활동 기록 탭',
  recordTail: '에서 봅니다',
  overviewLink: '작품 개요로 가기',
  searchLabel: '이름으로 찾기',
  searchPlaceholder: '예: 에밀리아, Satella',
  pendingOnly: '반영 대기 결정만',
  signalGroup: '신호 좁히기',
  tableLabel: '등장인물 목록',
  none: '—',
  noSignal: '없음',
  portraitHidden: '숨김',
  portraitNone: '없음',
  emptyAll: '이 작품에는 등장인물이 아직 없습니다 — 가이드를 생성하면 생깁니다',
  emptyFiltered: '조건에 맞는 인물이 없습니다',
  resetFilters: '좁히기 초기화',
  decide: '결정',
  closeDecide: '결정 닫기',
  unmergeBlocked: '묶인 인물이 없습니다',
  castBlocked: '이 작품은 출연 목록이 없습니다',
  portraitBlocked: '출연 목록 짝이 없어 초상이 없습니다 — 먼저 출연 목록 지정',
  castClear: '지정 해제',
  pendingList: '반영 대기 결정',
  cancel: '취소',
  reasonLabel: '사유 (필수)',
  reasonHint: '사유를 적으면 확정 단추가 켜집니다',
  close: '닫기',
  retry: '다시 시도',
  mergeTitle: '같은 사람으로 묶기',
  mergeDescription: '같은 사람인 다른 인물을 찾아 한 노드로 묶습니다.',
  mergeSearch: '함께 묶을 인물 찾기',
  mergeSearchPlaceholder: '이름 · 엔티티 id',
  mergeResults: '찾은 인물',
  mergeNoResult: '찾은 인물이 없습니다',
  mergeAbsorbed: '합쳐질 인물',
  mergeKept: '대표 — 남는 노드',
  mergeSwap: '대표 바꾸기',
  mergeAfterTitle: '묶은 뒤(다음 반영 실행)',
  mergeAfterLock:
    '사람이 묶은 무리는 이후 출연 목록 자동 병합에서 빠집니다. 같은 사람의 새 이름이 생기면 사람이 묶습니다.',
  mergeConfirm: '묶기 확정',
  unmergeDescription:
    '정합이 자동으로 잘못 묶었거나, 사람이 묶은 것을 되돌릴 때 씁니다.',
  unmergeMembers: '떼어 낼 인물',
  unmergeAfterTitle: '풀린 뒤(다음 반영 실행)',
  unmergeAfter:
    '떼어 낸 인물이 따로 관계도 노드로 섭니다. 떼어 낸 인물은 잠긴 채라 이후 정합이 다시 묶지 않습니다.',
  unmergeWarning: '묶여 있던 동안 들어온 사실은 대표 쪽에 남습니다',
  unmergeWarningDetail:
    '풀어도 떼어 낸 인물로 돌아가지 않습니다. 옮겨야 하면 사실 목록 탭에서 값 교정을 합니다.',
  unmergeConfirm: '풀기 확정',
  castCandidates: '후보 — 자동 대조가 찾은 행',
  castNoCandidate: '자동 대조가 찾은 후보가 없습니다',
  castSearch: '후보에 없으면 출연 목록 전체에서 찾기',
  castSearchPlaceholder: '이름 · 별칭',
  castNoResult: '찾은 행이 없습니다',
  castNone: '해당 없음',
  castNoneDescription:
    '출연 목록에 이 인물이 없습니다. 초상 없이 노드를 유지하고, 출연 대조 실패 신호에서 뺍니다.',
  castAfterTitle: '지정한 뒤(다음 반영 실행)',
  castAfter:
    '고른 행과 짝으로 다뤄지고, 초상은 그 행의 그림이 공개 회차부터 붙습니다. 처음부터 보이게 하려면 초상 공개 회차를 따로 정합니다.',
  castAfterKeep:
    '지정은 두 인물을 합치지 않습니다. 출연 목록을 다시 수집해도 지정은 그대로입니다.',
  castConfirm: '지정 확정',
  castClearBody: '사람이 정한 짝을 풀고 자동 대조로 돌아갑니다.',
  castClearConfirm: '해제 확정',
  portraitSuspect:
    '정체 노출 의심 그림입니다 — 자동으로는 본명이 공개된 뒤에만 붙입니다.',
  portraitChoices: '언제부터 보일까요',
  portraitAuto: '자동',
  portraitAutoDescription: '수집값 · 이름 공개 회차를 따릅니다',
  portraitFrom: 'N화부터 보임',
  portraitEpisode: '공개 회차',
  portraitEpisodeSuffix: '화',
  portraitEpisodeInvalid: '1 이상의 정수를 적습니다',
  portraitHide: '안 보임',
  portraitHideDescription: '어느 경계에도 붙이지 않습니다',
  portraitUnchanged: '지금 값과 같습니다 — 다른 값을 고르면 확정이 켜집니다',
  portraitNoteNode:
    '노드가 아직 안 나오는 경계에는 초상도 없습니다. 공개 회차는 노드를 더 일찍 보이게 하지 않습니다.',
  portraitNoteKeep:
    '출연 목록 · 초상을 다시 수집해도 이 값은 그대로입니다. 해제하면 「자동」으로 돌아갑니다.',
  portraitConfirm: '공개 회차 확정',
  cancelTitle: '취소 확인',
  cancelBody: '반영 실행 전에만 거둘 수 있습니다.',
  cancelConfirm: '취소 확정',
  cancelBack: '돌아가기',
  splitDescription:
    '한 이름을 두 사람이 쓸 때, 기준 회차부터 그 인물의 이름으로 들어오는 사실을 새 인물로 보냅니다.',
  splitMembers: '나눌 인물',
  splitRepresentative: '대표',
  splitEpisode: '기준 회차',
  splitEpisodeSuffix: '화부터 다른 사람',
  splitEpisodeHint: '2화 이상 · 아직 생성 안 된 회차도 됨',
  splitEpisodeInvalid: '2 이상의 정수를 적습니다',
  splitKeep: '지금 그대로',
  splitNewRow: '등장인물 목록에 새 행',
  splitAfterTitle: '나눈 뒤에 이어서 할 수 있는 것',
  splitAfter:
    '새 인물은 언제나 새 행으로 생깁니다. 실은 이미 있는 인물이면 이어서 그 인물로 묶습니다. 출연 목록 지정 · 초상 공개 회차도 새 행에서 정합니다.',
  splitConfirm: '나누기 확정',
  splitClear: '나누기 해제',
  splitClearBody:
    '규칙을 지우고 새 인물을 이 인물로 다시 묶습니다 — 나뉜 동안 새 인물에 쌓인 사실도 이 인물의 무리로 돌아갑니다.',
  splitClearConfirm: '해제 확정',
} as const

/** 신호 이름 — 표의 신호 칩과 좁히기 칩이 같은 이름을 쓴다(SPEC §3.3). */
export const SIGNAL_NAMES: Record<SignalKind, string> = {
  castUnmatched: '출연 대조 실패',
  castDropped: '출연 게이트 탈락',
  portraitGap: '초상 못 붙임',
  suspicion: '정합 의심',
}

export const SIGNAL_FILTER_LABELS: Record<CharacterSignalFilter, string> = {
  all: '전체',
  any: '신호 있는 인물',
  ...SIGNAL_NAMES,
}

/** 칩 아래 뜻 풀이 네 줄 — 시안 Main 그대로다. */
export const SIGNAL_DEFINITIONS: { kind: SignalKind; text: string }[] = [
  {
    kind: 'castUnmatched',
    text: '출연 목록에서 짝을 못 찾음. 후보가 둘 이상이면 후보 행을 보여 줌',
  },
  { kind: 'castDropped', text: '정체 별칭 · 단역이라 관계도에서 뺀 인물' },
  { kind: 'portraitGap', text: '그림은 있는데 공개 회차를 못 정해 숨긴 인물' },
  { kind: 'suspicion', text: '정합이 남긴 의심(모호한 병합 등)' },
]

/** 결정 카드 — 이름과 한 줄 설명. 닫힌 카드는 설명 대신 닫힌 이유를 적는다. */
export const DECISION_CARDS = {
  merge: {
    title: '같은 사람으로 묶기',
    description: '다른 인물과 한 노드로 합칩니다 — 남는 쪽(대표)을 고릅니다',
  },
  unmerge: {
    title: '묶음 풀기',
    description: '묶인 인물을 다시 따로 세웁니다',
  },
  cast: {
    title: '출연 목록 인물 지정',
    description: '출연 목록의 한 행 또는 「해당 없음」으로 정합니다',
  },
  portrait: {
    title: '초상 공개 회차',
    description: 'N화부터 보임 · 안 보임을 정합니다',
  },
  split: {
    title: '회차 기준 나누기',
    description: '기준 회차부터 이 이름으로 들어오는 사실을 새 인물로 보냅니다',
  },
} as const

export function formatSignalBasis(observedAt: string) {
  return `마지막 반영 실행 ${formatTimestamp(observedAt)}`
}

export function formatPendingBanner(count: number) {
  return `반영 대기 결정 ${count}건 — 작품 개요 탭에서 반영 실행을 걸면 들어갑니다`
}

export function formatPendingChip(count: number) {
  return `반영 대기 ${count}`
}

export function formatPanelLabel(name: string) {
  return `${name} 결정 패널`
}

export function formatPanelIntro(name: string) {
  return `${name}에 내릴 수 있는 결정 — 누르면 확인 창이 열리고, 확정하면 「반영 대기」가 됩니다.`
}

/** 끝 글자의 받침 번호 — 한글 음절이 아니면(라틴·숫자) 받침 없음(0)으로 읽는다. ㄹ은 8이다. */
function finalConsonant(word: string) {
  const code = word.charCodeAt(word.length - 1) - 0xac00
  return code >= 0 && code < 11172 ? code % 28 : 0
}

/** 「에밀리아로」·「렘으로」 — ㄹ 받침 뒤는 받침이 없을 때처럼 「로」다. */
export function withRo(word: string) {
  const final = finalConsonant(word)
  return `${word}${final === 0 || final === 8 ? '로' : '으로'}`
}

/** 「에밀리아가」·「퍽이」. */
export function withSubject(word: string) {
  return `${word}${finalConsonant(word) === 0 ? '가' : '이'}`
}

/** 엔티티 id의 마지막 `:` 뒤 — 한국어 표기가 없을 때의 이름이다. */
export function entityTail(entityId: string) {
  return entityId.slice(entityId.lastIndexOf(':') + 1)
}

export function personName(row: CharacterRow) {
  return row.displayKo ?? entityTail(row.rootEntityId)
}

export function memberName(member: CharacterMember) {
  return member.displayKo ?? entityTail(member.entityId)
}

/** 엔티티 id로 인물 이름 — 어느 무리의 구성원이든 찾는다. 못 찾으면 id 끝 이름이다. */
export function entityName(entityId: string, characters: CharacterRow[]) {
  for (const row of characters) {
    const member = row.members.find(
      (candidate) => candidate.entityId === entityId,
    )
    if (member) return memberName(member)
  }
  return entityTail(entityId)
}

/** 대표가 아닌 구성원 — 「함께 묶인 인물」 칸과 풀기 대화 상자가 쓴다. */
export function boundMembers(row: CharacterRow) {
  return row.members.filter((member) => member.entityId !== row.rootEntityId)
}

/** 이름 한 줄 — `surface`와 「N화~ · 본명 · 가면 — X · 묶인 인물의 이름」 꼬리. */
export function nameLines(row: CharacterRow) {
  return row.members.flatMap((member) =>
    member.names.map((name, index) => {
      const tags = [
        name.revealEpisode === null ? null : `${name.revealEpisode}화~`,
        name.isRealName ? '본명' : null,
        name.maskOf === null ? null : `가면 — ${name.maskOf}`,
        member.entityId === row.rootEntityId ? null : '묶인 인물의 이름',
      ].filter((tag) => tag !== null)
      return {
        key: `${member.entityId}#${index}`,
        surface: name.surface,
        detail: tags.join(' · '),
      }
    }),
  )
}

/** 묶은 쪽 — `admin`이면 어드민, 그 밖의 값은 정합이다. 잠겼으면 덧붙인다. */
export function describeMergeOrigin(member: CharacterMember) {
  const origin =
    member.mergeOrigin === 'admin' ? '어드민이 묶음' : '정합이 묶음'
  return member.mergeLocked ? `${origin} · 잠김` : origin
}

/** 출연 행 이름 — 응답 `cast`에서 찾고, 없으면 id 그대로다. */
export function castName(castId: string, cast: CastRow[]) {
  return cast.find((castRow) => castRow.castId === castId)?.nameFull ?? castId
}

const CAST_MATCH_KINDS: Record<string, string> = {
  real: '자동 · 본명 일치',
  alias: '자동 · 별칭 일치',
  admin: '어드민 지정',
}

/** 두 줄 칸 — 큰 줄과 작은 줄. `isFlagged`면 큰 줄을 신호 색으로 세운다. */
export interface CellLines {
  main: string
  sub: string | null
  isFlagged?: boolean
}

/** 출연 목록 짝 칸 — 판정 순서는 SPEC §3.2 표의 순서다. 모르는 짝 종류는 받은 글자 그대로다. */
export function describeCastPair(
  row: CharacterRow,
  list: CharacterList,
): CellLines {
  if (row.castMatch) {
    return {
      main: castName(row.castMatch.castId, list.cast),
      sub: CAST_MATCH_KINDS[row.castMatch.kind] ?? row.castMatch.kind,
    }
  }
  if (row.castDesignation === 'none') {
    return { main: '해당 없음', sub: '어드민 지정' }
  }
  if (row.signals.castUnmatched) {
    const names = row.castCandidates.map((castId) =>
      castName(castId, list.cast),
    )
    return {
      main: '짝 없음',
      sub:
        names.length === 0
          ? null
          : `후보 ${names.length} — ${names.join(', ')}`,
      isFlagged: true,
    }
  }
  if (!list.castAvailable) return { main: '출연 목록 없음', sub: null }
  return { main: CHARACTER_MESSAGES.none, sub: null }
}

/** 초상 공개 칸 — 그림이 있으면 「어드민 지정」·「자동」 꼬리가 붙는다. */
export function describePortraitReveal(row: CharacterRow): CellLines {
  const { portrait } = row
  if (portrait === null) return { main: '없음', sub: null }
  const sub = portrait.overridden ? '어드민 지정' : '자동'
  if (portrait.hidden) return { main: '안 보임', sub }
  if (portrait.revealEpisode !== null) {
    return { main: `${portrait.revealEpisode}화부터`, sub }
  }
  return { main: '숨김 — 공개 회차를 못 정함', sub, isFlagged: true }
}

/**
 * 대기 결정의 값 — 「렘으로」·「사테라 떼기」·「Emilia 행」·「3화부터」·「자동으로」·「사테라 14화부터」·「사테라 나누기
 * 해제」. 모르면 null이다.
 */
export function describePendingValue(
  decision: PendingDecision,
  list: CharacterList,
): string | null {
  const correction = decision.correction ?? {}
  switch (decision.commandType) {
    case 'entity_merge':
      return typeof correction.into === 'string'
        ? withRo(entityName(correction.into, list.characters))
        : null
    case 'entity_unmerge':
      return decision.targetEntityId === null
        ? null
        : `${entityName(decision.targetEntityId, list.characters)} 떼기`
    case 'cast_designate': {
      const castId = correction.cast_id
      if (castId === 'none') return '해당 없음'
      if (typeof castId !== 'string' && typeof castId !== 'number') return null
      return `${castName(String(castId), list.cast)} 행`
    }
    case 'portrait_reveal':
      if (correction.hidden === true) return '안 보임'
      return typeof correction.reveal_from === 'number'
        ? `${correction.reveal_from}화부터`
        : null
    case 'cast_designate_clear':
    case 'portrait_reveal_clear':
      return '자동으로'
    case 'entity_split':
      return decision.targetEntityId === null ||
        typeof correction.from_episode !== 'number'
        ? null
        : `${entityName(decision.targetEntityId, list.characters)} ${correction.from_episode}화부터`
    case 'entity_split_clear':
      return decision.targetEntityId === null
        ? null
        : `${entityName(decision.targetEntityId, list.characters)} 원래대로`
    default:
      return null
  }
}

/** 대기 줄 머리 — 「반영 대기 · 출연 목록 지정 → Emilia 행」. */
export function describePendingTitle(
  decision: PendingDecision,
  list: CharacterList,
) {
  const name = describeCommandType(decision.commandType)
  const value = describePendingValue(decision, list)
  return value === null
    ? `반영 대기 · ${name}`
    : `반영 대기 · ${name} → ${value}`
}

/** 대기 줄 둘째 줄 — 행위자 · 시각 · 사유. */
export function describePendingMeta(decision: PendingDecision) {
  return [
    decision.actorName,
    formatTimestamp(decision.createdAt),
    decision.reason === null ? null : `사유: ${decision.reason}`,
  ]
    .filter((part) => part !== null)
    .join(' · ')
}

export function describeDigestFailureLine(kind: string) {
  return `소화 실패 — ${describeDigestFailure(kind)} · 취소하고 다시 내립니다`
}

/** 반영된 결정을 되돌리는 반대 결정 — 이름이 고정이라 조사까지 붙여 둔다(SPEC §3.4 `command-consumed` 행). */
const OPPOSITE_DECISIONS: Record<string, string> = {
  entity_merge: '묶음 풀기를',
  entity_unmerge: '같은 사람으로 묶기를',
  cast_designate: '지정 해제를',
  cast_designate_clear: '출연 목록 인물 지정을',
  portrait_reveal: '공개 회차 해제(「자동」)를',
  portrait_reveal_clear: '초상 공개 회차를',
  entity_split: '나누기 해제를',
  entity_split_clear: '회차 기준 나누기를',
}

/** 취소 확인의 안내 — 반영 뒤라면 쓸 반대 결정까지 적는다. */
export function describeCancelNotice(commandType: string) {
  const opposite = OPPOSITE_DECISIONS[commandType]
  return opposite === undefined
    ? CHARACTER_MESSAGES.cancelBody
    : `${CHARACTER_MESSAGES.cancelBody} 이미 반영됐으면 ${opposite} 씁니다.`
}

/** 출연 행 고르기 줄의 보조 글 — 원어 이름 · 별칭 · AniList id. */
export function describeCastOption(castRow: CastRow) {
  return [
    castRow.nameNative,
    castRow.altNames.length === 0
      ? null
      : `별칭 ${castRow.altNames.join(', ')}`,
    `AniList ${castRow.castId}`,
  ]
    .filter((part) => part !== null)
    .join(' · ')
}

/** SD-6 경고 — 고른 행을 이미 짝으로 가진 인물들. */
export function describeCastOverlap(names: string[]) {
  return `${withSubject(names.join(', '))} 이미 이 행과 짝입니다 — 같은 사람이면 묶기를 씁니다. 관계도에 노드 둘이 설 수 있고 초상은 근거가 강한 한쪽만 받습니다`
}

export function describeMergeAfter(keptName: string) {
  return `관계도에는 ${keptName} 노드 하나만 남습니다. 이름은 저마다 제 공개 회차를 지키고, 두 노드의 관계선이 합쳐집니다.`
}

/** 나뉜 구성원 줄 — 「14화부터 나뉨 → 사테라」. */
export function describeSplitInto(
  split: NonNullable<CharacterMember['split']>,
  characters: CharacterRow[],
) {
  return `${split.fromEpisode}화부터 나뉨 → ${entityName(split.intoEntityId, characters)}`
}

/** 새 인물 행 줄 — 「사테라에서 14화부터 나뉜 인물」. */
export function describeSplitSource(
  source: NonNullable<CharacterRow['splitSource']>,
  characters: CharacterRow[],
) {
  return `${entityName(source.entityId, characters)}에서 ${source.fromEpisode}화부터 나뉜 인물`
}

/**
 * 나누기 띠 머리 — 「나눈 뒤 「Satella」로 들어오는 사실이 가는 곳」. 조사는 마지막 이름을 따른다(「」를 건너뛴다).
 */
export function describeSplitStripTitle(surfaces: string[]) {
  const quoted = surfaces.map((surface) => `「${surface}」`).join(' · ')
  const last = surfaces.at(-1) ?? ''
  return `나눈 뒤 ${quoted}${withRo(last).slice(last.length)} 들어오는 사실이 가는 곳`
}

/** 나누기 띠의 앞 칸 — 「1~13화」. 기준 회차가 2면 「1화」, 아직 값이 아니면 「1~(N−1)화」다. */
export function describeSplitBefore(fromEpisode: number | null) {
  if (fromEpisode === null) return '1~(N−1)화'
  return fromEpisode === 2 ? '1화' : `1~${fromEpisode - 1}화`
}

/** 나누기 띠의 뒤 칸 — 「14화~」. 아직 값이 아니면 「N화~」다. */
export function describeSplitAfter(fromEpisode: number | null) {
  return `${fromEpisode ?? 'N'}화~`
}

export function describeSplitFactsNote(fromEpisode: number | null) {
  return `이미 생성된 ${fromEpisode ?? 'N'}화 이후 사실은 옮겨지지 않습니다`
}

export function describeSplitRepresentativeNote(fromEpisode: number | null) {
  return `나눌 인물의 이름 전부가 ${fromEpisode ?? 'N'}화부터 새 인물로 갑니다`
}

export function describeUsedBy(name: string, viaPending: boolean) {
  return viaPending
    ? `쓰는 노드: ${name}(출연 목록 지정 · 반영 대기)`
    : `쓰는 노드: ${name}`
}

export interface WriteFailure {
  message: string
  /** 목록을 다시 읽는 갈래 — 대기 중(그 줄을 보이게) · 없는 결정(목록이 낡음). */
  reload: boolean
  /** 같은 요청을 다시 보내는 것이 곧 복구인 갈래 — 「다시 시도」를 낸다. */
  retryable: boolean
}

/**
 * 적재·취소 실패를 화면 문구로 옮긴다(SPEC §3.4 오류 표). 분기 기준은 슬러그 하나다.
 *
 * `commandType`은 취소한 결정의 유형이다 — 늦은 취소(`command-consumed`) 문구가 그 반대 결정을 가리킨다.
 */
export function describeWriteFailure(
  error: unknown,
  commandType?: string,
): WriteFailure {
  const type = error instanceof ApiError ? error.type : null
  const detail =
    error instanceof ApiError && typeof error.body?.detail === 'string'
      ? error.body.detail
      : null
  const withDetail = (head: string) =>
    detail === null ? head : `${head} — ${detail}`
  const settled = { reload: false, retryable: false }
  switch (type) {
    case 'invalid-request':
      return { message: withDetail('요청이 올바르지 않습니다'), ...settled }
    case 'decision-pending':
      return {
        message:
          '이 인물에 반영 대기 중인 같은 종류 결정이 있습니다. 바꾸려면 그 결정을 먼저 취소합니다',
        reload: true,
        retryable: false,
      }
    case 'contract-rejected':
      return { message: withDetail('확정할 수 없음'), ...settled }
    case 'command-consumed': {
      const opposite =
        commandType === undefined ? undefined : OPPOSITE_DECISIONS[commandType]
      return {
        message:
          opposite === undefined
            ? '이미 반영된 결정입니다'
            : `이미 반영된 결정입니다 — ${opposite} 씁니다`,
        ...settled,
      }
    }
    case 'not-found':
      return {
        message: '그 결정을 찾을 수 없습니다 — 목록을 다시 읽었습니다',
        reload: true,
        retryable: false,
      }
    default:
      return { message: '저장하지 못했습니다', reload: false, retryable: true }
  }
}
