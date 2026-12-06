import type {
  RevealGroup,
  RevealRevertRow,
  RevealRow,
  RevealSaveRow,
} from '@/schemas/name-reveals'

/**
 * 수정 칸의 편집 상태 — 순수 함수만 둔다. 화면은 이 결과를 그리기만 한다.
 *
 * `draft`는 세 값이다: `undefined` = 바꾸지 않음, `null` = 끝까지 가림, 숫자 = 그 회차부터 공개.
 * `seen…`은 상세(또는 충돌 응답)에서 읽은 지금 값이고, 저장 요청에 그대로 실어 서버가 그사이 바뀐 것을
 * 알아보게 한다.
 */

export type EditorMode = 'bulk' | 'perLine'

export interface EditorLine {
  nameKey: string
  role: string
  kind: string
  surfaces: string[]
  displayKo: string | null
  seenRevealStart: number | null
  seenBasis: string | null
  draft: number | null | undefined
  /** 충돌 뒤 지금 값이 달라진 줄. */
  justChanged: boolean
}

export interface EditorState {
  mode: EditorMode
  bulkDraft: number | null | undefined
  lines: EditorLine[]
  reason: string
  /** 표기별에서 값이 서로 다른 채로 일괄로 넘어왔다 — 「값을 바꾸면 모든 줄이 이 값으로 바뀝니다」를 보인다. */
  bulkOverrides: boolean
}

export const REASON_MAX_LENGTH = 1_000

function toLine(row: RevealRow, groupKind: string): EditorLine {
  return {
    nameKey: row.nameKey,
    role: row.role,
    kind: row.kind ?? groupKind,
    surfaces: row.surfaces,
    displayKo: row.displayKo,
    seenRevealStart: row.revealStart,
    seenBasis: row.basis,
    draft: undefined,
    justChanged: false,
  }
}

/** 줄의 지금 보이는 값 — 바꾼 값이 있으면 그것, 없으면 지금 값이다. */
export function lineValue(line: EditorLine): number | null {
  return line.draft === undefined ? line.seenRevealStart : line.draft
}

function allSame(values: (number | null)[]) {
  return new Set(values).size <= 1
}

/** 처음 모드 — 줄 값이 모두 같거나 줄이 하나면 일괄, 다르면 표기별이다. */
export function createEditorState(group: RevealGroup): EditorState {
  const lines = group.rows.map((row) => toLine(row, group.kind))
  return {
    mode: allSame(lines.map((line) => line.seenRevealStart))
      ? 'bulk'
      : 'perLine',
    bulkDraft: undefined,
    lines,
    reason: '',
    bulkOverrides: false,
  }
}

/** 줄이 하나면 모드 전환을 숨긴다 — 일괄과 표기별이 같은 뜻이다. */
export function hasModeToggle(state: EditorState) {
  return state.lines.length > 1
}

/** 일괄 입력에 보일 값 — 아직 정하지 않았으면 첫 줄의 지금 값이다. */
export function bulkValue(state: EditorState): number | null {
  if (state.bulkDraft !== undefined) return state.bulkDraft
  return state.lines[0] ? lineValue(state.lines[0]) : null
}

export function setBulkDraft(
  state: EditorState,
  value: number | null,
): EditorState {
  return {
    ...state,
    bulkDraft: value,
    lines: state.lines.map((line) => ({ ...line, draft: value })),
  }
}

export function setLineDraft(
  state: EditorState,
  nameKey: string,
  value: number | null,
): EditorState {
  return {
    ...state,
    lines: state.lines.map((line) =>
      line.nameKey === nameKey ? { ...line, draft: value } : line,
    ),
  }
}

/** 그 줄을 지금 값으로 — 바꾸지 않은 줄이 된다. */
export function resetLine(state: EditorState, nameKey: string): EditorState {
  return {
    ...state,
    lines: state.lines.map((line) =>
      line.nameKey === nameKey ? { ...line, draft: undefined } : line,
    ),
  }
}

/**
 * 모드 전환. 표기별 → 일괄은 일괄 입력에 첫 줄 값을 **보여 주기만** 하고 줄 값은 건드리지 않는다 — 일괄
 * 값을 실제로 바꾸는 순간(`setBulkDraft`) 모든 줄에 적용한다. 그래서 일괄을 들여다보고 값을 안 바꾼 채
 * 돌아오면 줄 값이 전환 전 그대로이고, 일괄 값을 바꾼 뒤 돌아오면 모든 줄이 그 값으로 채워져 있다.
 */
export function switchMode(state: EditorState, mode: EditorMode): EditorState {
  if (mode === state.mode) return state
  if (mode === 'perLine') {
    return { ...state, mode, bulkOverrides: false }
  }
  return {
    ...state,
    mode,
    bulkDraft: undefined,
    bulkOverrides: !allSame(state.lines.map(lineValue)),
  }
}

/** 줄의 새 값 — 일괄이면 일괄 값(충돌 뒤 더해진 줄도 같은 값을 받는다), 표기별이면 그 줄 값이다. */
export function lineDraft(
  state: EditorState,
  line: EditorLine,
): number | null | undefined {
  return state.mode === 'bulk' ? state.bulkDraft : line.draft
}

export function isLineChanged(state: EditorState, line: EditorLine) {
  const draft = lineDraft(state, line)
  return draft !== undefined && draft !== line.seenRevealStart
}

export function changedLines(state: EditorState) {
  return state.lines.filter((line) => isLineChanged(state, line))
}

/** 사유 — 앞뒤 공백을 걷고 1~1,000자. */
export function reasonProblem(reason: string): 'empty' | 'tooLong' | null {
  const trimmed = reason.trim()
  if (trimmed.length === 0) return 'empty'
  if (trimmed.length > REASON_MAX_LENGTH) return 'tooLong'
  return null
}

export function canSave(state: EditorState) {
  return changedLines(state).length > 0 && reasonProblem(state.reason) === null
}

/**
 * 저장·미리보기 요청의 줄 — 묶음 줄 전부를 지금 값과 함께 싣는다. 일괄은 모든 줄을 바뀐 줄로 보내고
 * (값이 이미 같은 줄도 — 같은 값 저장은 그 값으로 고정한다), 표기별은 바뀐 줄만 `change`가 참이다.
 */
export function buildSaveRows(state: EditorState): RevealSaveRow[] {
  return state.lines.map((line) => {
    const draft = lineDraft(state, line)
    const change =
      state.mode === 'bulk' ? draft !== undefined : isLineChanged(state, line)
    return {
      nameKey: line.nameKey,
      seenRevealStart: line.seenRevealStart,
      seenBasis: line.seenBasis,
      change,
      revealStart: change && draft !== undefined ? draft : line.seenRevealStart,
    }
  })
}

/** 미리보기 요청 지문 — 바뀐 줄의 (이름 키, 새 값)을 정렬해 이은 것. 바뀐 줄이 없으면 빈 문자열이다. */
export function previewFingerprint(rows: RevealSaveRow[]) {
  return rows
    .filter((row) => row.change)
    .map((row) => `${row.nameKey}=${row.revealStart ?? 'end'}`)
    .sort()
    .join('|')
}

/**
 * 요청이 기댄 지금 값의 서명 — 줄마다 (이름 키, 읽은 값, 읽은 근거). 충돌로 지금 값을 합치면 바뀐 줄이
 * 같아도 서명이 바뀌어 미리보기를 다시 부른다.
 */
export function seenSignature(rows: RevealSaveRow[]) {
  return rows
    .map(
      (row) =>
        `${row.nameKey}:${row.seenRevealStart ?? 'end'}:${row.seenBasis ?? ''}`,
    )
    .join('|')
}

/** 되돌리기 요청의 줄 — 묶음 줄 전부를 싣고 고정 줄만 `revert`가 참이다. */
export function buildRevertRows(rows: RevealRow[]): RevealRevertRow[] {
  return rows.map((row) => ({
    nameKey: row.nameKey,
    seenRevealStart: row.revealStart,
    seenBasis: row.basis,
    revert: row.pinned,
  }))
}

/**
 * 409 충돌 합치기 — 지금 줄로 `seen…`을 바꾸고, 지금 값이 달라진 줄에 「방금 바뀜」을 단다. 넣은 값·
 * 사유·모드는 지킨다. 새 줄은 바꾸지 않은 줄로 더하고, 없어진 줄은 뺀다. 순서는 지금 줄을 따른다.
 */
export function mergeConflictRows(
  state: EditorState,
  rows: RevealRow[],
): EditorState {
  const groupKind = state.lines[0]?.kind ?? 'person'
  const lines = rows.map((row) => {
    const previous = state.lines.find((line) => line.nameKey === row.nameKey)
    if (!previous) return toLine(row, groupKind)
    return {
      ...previous,
      kind: row.kind ?? previous.kind,
      surfaces: row.surfaces,
      displayKo: row.displayKo,
      seenRevealStart: row.revealStart,
      seenBasis: row.basis,
      justChanged:
        previous.seenRevealStart !== row.revealStart ||
        previous.seenBasis !== row.basis,
    }
  })
  return { ...state, lines }
}

/** 줄 표 머리의 표기 수 — 줄 표기 ∪ 한국어 표기의 서로 다른 수. */
export function surfaceCount(lines: EditorLine[]) {
  return new Set(
    lines.flatMap((line) =>
      line.displayKo === null
        ? line.surfaces
        : [...line.surfaces, line.displayKo],
    ),
  ).size
}

/** 줄의 표기들 — 정책 표기 ∪ 한국어 표기, 「 · 」로 잇는다. */
export function lineSurfaces(line: EditorLine) {
  const all =
    line.displayKo === null ? line.surfaces : [...line.surfaces, line.displayKo]
  return [...new Set(all)].join(' · ')
}
