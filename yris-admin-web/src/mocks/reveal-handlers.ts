import { http, HttpResponse } from 'msw'
import type {
  RevealActivityRow,
  RevealGroupSummary,
  RevealResult,
  RevealRow,
} from '@/schemas/name-reveals'
import {
  REVEAL_ADMIN_EDITED_BOUNDARIES,
  REVEAL_MOCK_ANIME_ID,
  REVEAL_MOCK_LAST_BOUNDARY,
  REVEAL_VIEWS_PER_BOUNDARY,
  createMockRevealChanges,
  createMockRevealGroups,
  type MockRevealGroup,
} from './reveal-fixtures'
import { currentMockAccountId } from './session-state'

/**
 * 공개 회차 API의 목 핸들러 — 조회 2종·미리보기·저장·되돌리기·활동 기록.
 *
 * 쓰기가 상태를 실제로 바꾸고, 검사 순서는 서버의 사본이다: 묶음 참조 → 본문 형식 → 바꿀 줄이 묶음 안의
 * 대상 아닌 줄(단서·설정)이면 400 → 요청 줄 집합·`seen`이 지금 대상 줄과 다르면 409(지금 줄을 `rows`에
 * 싣는다 — 대상 줄이 하나도 없으면 404) → 되돌릴 줄이 고정이 아니면 409.
 * 거절이면 상태는 그대로다. 테스트는 `resetRevealMocks()`로 초기 상태를 되돌리고, 다른 어드민의 저장은
 * `changeMockRevealRow`·`addMockRevealRow`·`removeMockRevealRow`로 흉내 낸다.
 */

let groups = createMockRevealGroups()
let changes = createMockRevealChanges()
let changeSequence = changes.length

export function resetRevealMocks() {
  groups = createMockRevealGroups()
  changes = createMockRevealChanges()
  changeSequence = changes.length
}

/** 다른 어드민이 그 줄을 바꾼 것처럼 지금 값을 바꾼다. */
export function changeMockRevealRow(
  groupKey: string,
  nameKey: string,
  patch: Partial<RevealRow>,
) {
  const row = groups
    .find((group) => group.groupKey === groupKey)
    ?.rows.find((candidate) => candidate.nameKey === nameKey)
  if (row) Object.assign(row, patch)
}

/** 다음 잡이 그 줄을 지우거나 다른 묶음으로 옮긴 것처럼 줄을 뺀다. */
export function removeMockRevealRow(groupKey: string, nameKey: string) {
  const group = groups.find((candidate) => candidate.groupKey === groupKey)
  if (group) {
    group.rows = group.rows.filter((row) => row.nameKey !== nameKey)
  }
}

/** 다음 잡이 묶음에 새 줄을 붙인 것처럼 줄을 더한다. */
export function addMockRevealRow(groupKey: string, row: RevealRow) {
  groups.find((group) => group.groupKey === groupKey)?.rows.push(row)
}

const PAGE_SIZE = 20
const QUERY_MAX_LENGTH = 100
const REASON_MAX_LENGTH = 1_000
const MAX_ROWS = 100
const MAX_REVEAL_START = 9_999
const BASES = ['registry', 'link', 'subtitle', 'manual']
const EDITABLE_KINDS = ['person', 'ability', 'battle']
const ROLE_ORDER = ['registry', 'roster', 'alias', 'subtitle', 'manual']

function problem(
  status: number,
  slug: string,
  detail: string,
  extension: Record<string, unknown> = {},
) {
  return HttpResponse.json(
    { type: slug, title: slug, status, detail, ...extension },
    { status, headers: { 'Content-Type': 'application/problem+json' } },
  )
}

/** 묶음 참조 = 묶음 키의 UTF-8 base64url(패딩 없음). */
export function encodeGroupRef(groupKey: string) {
  const binary = Array.from(new TextEncoder().encode(groupKey), (byte) =>
    String.fromCharCode(byte),
  ).join('')
  return btoa(binary)
    .replaceAll('+', '-')
    .replaceAll('/', '_')
    .replace(/=+$/, '')
}

function decodeGroupRef(groupRef: string): string | null {
  if (groupRef === '' || !/^[A-Za-z0-9_-]+$/.test(groupRef)) return null
  try {
    const binary = atob(groupRef.replaceAll('-', '+').replaceAll('_', '/'))
    const bytes = Uint8Array.from(binary, (char) => char.charCodeAt(0))
    const groupKey = new TextDecoder('utf-8', { fatal: true }).decode(bytes)
    return groupKey === '' ? null : groupKey
  } catch {
    return null
  }
}

function compareBytes(left: string, right: string) {
  if (left === right) return 0
  return left < right ? -1 : 1
}

/** 상세의 줄 순서 — 역할 순 → 이름 키 바이트 순. 목록의 대표값도 이 첫 줄에서 온다. */
function orderedRows(group: MockRevealGroup) {
  return group.rows
    .filter(isTarget)
    .sort(
      (left, right) =>
        ROLE_ORDER.indexOf(left.role) - ROLE_ORDER.indexOf(right.role) ||
        compareBytes(left.nameKey, right.nameKey),
    )
}

const LATIN_START = /^[A-Za-z]/

function summarize(group: MockRevealGroup): RevealGroupSummary {
  const rows = orderedRows(group)
  const registryRow = rows.find((row) => row.role === 'registry')
  const rosterRow = rows.find((row) => row.role === 'roster')
  const first = rows[0]?.revealStart ?? null
  const values = new Set(rows.map((row) => row.revealStart))
  const surfaces = new Set(
    rows.flatMap((row) =>
      row.displayKo === null ? row.surfaces : [...row.surfaces, row.displayKo],
    ),
  )
  const humans = rows
    .filter((row) => row.pinned && row.lastHumanAt !== null)
    .sort((left, right) =>
      compareBytes(right.lastHumanAt ?? '', left.lastHumanAt ?? ''),
    )
  const recheckRow = [...rows]
    .filter((row) => row.recheck)
    .sort((left, right) => compareBytes(left.nameKey, right.nameKey))[0]
  const firstAppearance = group.firstAppearance

  return {
    groupRef: encodeGroupRef(group.groupKey),
    groupKey: group.groupKey,
    kind: group.kind,
    nameKo: registryRow?.displayKo ?? rosterRow?.surfaces[0] ?? null,
    nameEn:
      registryRow?.surfaces[0] ??
      rows.flatMap((row) => row.surfaces).find((s) => LATIN_START.test(s)) ??
      null,
    surfaceCount: surfaces.size,
    maskedCount: rows.reduce((sum, row) => sum + row.maskedCount, 0),
    firstAppearance,
    revealStart: first,
    revealUniform: values.size === 1,
    laterThanFirst:
      firstAppearance !== null &&
      rows.some(
        (row) => row.revealStart === null || row.revealStart > firstAppearance,
      ),
    pinned: rows.some((row) => row.pinned),
    lastHumanActor: humans[0]?.lastHumanActor ?? null,
    lastHumanAt: humans[0]?.lastHumanAt ?? null,
    recheck: recheckRow !== undefined,
    recheckNote: recheckRow
      ? {
          surfaces: recheckRow.recheckSurfaces,
          releasedRevealStart: recheckRow.recheckReleasedRevealStart,
        }
      : null,
    maskPending: rows.some((row) => row.maskPending),
  }
}

/** 대상 줄 — 인물·능력·전투. 단서·설정 줄은 목록·상세에 나오지 않고 고칠 수 없다. */
function isTarget(row: RevealRow) {
  return EDITABLE_KINDS.includes(row.kind ?? '')
}

function kindCategory(kind: string) {
  return kind === 'person' ? 'person' : 'ability-battle'
}

function matchesQuery(group: MockRevealGroup, q: string) {
  if (q === '') return true
  const needle = q.toLowerCase()
  return orderedRows(group).some(
    (row) =>
      row.displayKo?.toLowerCase().includes(needle) ||
      row.surfaces.some((surface) => surface.toLowerCase().includes(needle)),
  )
}

function bySortOrder(left: RevealGroupSummary, right: RevealGroupSummary) {
  const leftName = left.nameKo ?? left.nameEn ?? left.groupKey
  const rightName = right.nameKo ?? right.nameEn ?? right.groupKey
  return (
    Number(right.maskedCount > 0) - Number(left.maskedCount > 0) ||
    right.maskedCount - left.maskedCount ||
    Number(right.laterThanFirst) - Number(left.laterThanFirst) ||
    leftName.localeCompare(rightName, 'ko') ||
    compareBytes(left.groupKey, right.groupKey)
  )
}

function groupsOf(animeId: number) {
  return animeId === REVEAL_MOCK_ANIME_ID ? groups : []
}

function findGroup(animeId: number, groupKey: string) {
  return groupsOf(animeId).find((group) => group.groupKey === groupKey)
}

function positiveIntParam(value: string | null) {
  if (value === null) return 1
  const parsed = Number(value)
  return /^\d+$/.test(value) && Number.isSafeInteger(parsed) && parsed > 0
    ? parsed
    : null
}

/* ───────────────────────── 쓰기 본문 검사 ───────────────────────── */

interface CheckedRow {
  nameKey: string
  seenRevealStart: number | null
  seenBasis: string | null
  change: boolean
  revealStart: number | null
  revert: boolean
}

type WriteMode = 'preview' | 'save' | 'revert'

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function isRevealStart(value: unknown, max: number): value is number | null {
  return (
    value === null ||
    (typeof value === 'number' &&
      Number.isInteger(value) &&
      value >= 1 &&
      value <= max)
  )
}

/** 형식 위반이면 그 사유 문자열, 통과면 줄과 사유. */
function checkBody(
  body: unknown,
  mode: WriteMode,
): { rows: CheckedRow[]; reason: string } | string {
  if (!isRecord(body) || !Array.isArray(body.rows)) return 'rows required'
  if (body.rows.length < 1 || body.rows.length > MAX_ROWS) {
    return `rows must be 1..${MAX_ROWS}`
  }
  const rows: CheckedRow[] = []
  for (const raw of body.rows as unknown[]) {
    if (!isRecord(raw)) return 'row must be an object'
    const { nameKey, seenRevealStart, seenBasis } = raw
    if (typeof nameKey !== 'string' || nameKey.trim() === '') {
      return 'nameKey must not be blank'
    }
    if (rows.some((row) => row.nameKey === nameKey)) {
      return `duplicate nameKey: ${nameKey}`
    }
    if (!isRevealStart(seenRevealStart, Number.MAX_SAFE_INTEGER)) {
      return 'seenRevealStart must be null or a positive integer'
    }
    if (
      seenBasis !== null &&
      (typeof seenBasis !== 'string' || !BASES.includes(seenBasis))
    ) {
      return `unknown seenBasis: ${String(seenBasis)}`
    }
    const change = raw.change === true
    if (change && !isRevealStart(raw.revealStart, MAX_REVEAL_START)) {
      return `revealStart must be null or 1..${MAX_REVEAL_START}`
    }
    rows.push({
      nameKey,
      seenRevealStart,
      seenBasis,
      change,
      revealStart: change ? (raw.revealStart as number | null) : null,
      revert: raw.revert === true,
    })
  }
  if (mode !== 'revert' && !rows.some((row) => row.change)) {
    return 'at least one row must change'
  }
  if (mode === 'revert' && !rows.some((row) => row.revert)) {
    return 'at least one row must revert'
  }
  const reason = typeof body.reason === 'string' ? body.reason.trim() : ''
  if (
    mode !== 'preview' &&
    (reason.length < 1 || reason.length > REASON_MAX_LENGTH)
  ) {
    return `reason must be 1..${REASON_MAX_LENGTH} characters`
  }
  return { rows, reason }
}

/** 줄 집합과 각 줄의 `seen`이 지금 대상 줄과 같은가 — 하나라도 다르면 충돌이다. */
function sameAsSeen(targets: RevealRow[], rows: CheckedRow[]) {
  if (rows.length !== targets.length) return false
  return targets.every((current) => {
    const seen = rows.find((row) => row.nameKey === current.nameKey)
    return (
      seen !== undefined &&
      seen.seenRevealStart === current.revealStart &&
      seen.seenBasis === current.basis
    )
  })
}

/* ───────────────────────── 미리보기 계산 ───────────────────────── */

function boundariesBetween(from: number, to: number) {
  return Array.from({ length: to - from + 1 }, (_, index) => from + index)
}

/** 바뀌는 회차 구간과 방향. 끝까지 가림은 마지막 경계 다음 회차로 읽는다. */
function directionOf(before: number | null, after: number | null) {
  const end = REVEAL_MOCK_LAST_BOUNDARY + 1
  const from = before ?? end
  const to = after ?? end
  if (from === to) return { direction: 'none', range: null }
  return to < from
    ? { direction: 'unmask', range: [to, from - 1] as const }
    : { direction: 'mask', range: [from, to - 1] as const }
}

function computeResult(
  group: MockRevealGroup,
  rows: CheckedRow[],
  mode: WriteMode,
): RevealResult {
  const touched = new Set<number>()
  const masked = new Set<number>()
  const unmasked = new Set<number>()
  const resultRows = rows
    .filter((row) => (mode === 'revert' ? row.revert : row.change))
    .map((row) => {
      const before =
        group.rows.find((current) => current.nameKey === row.nameKey)
          ?.revealStart ?? null
      const after = mode === 'revert' ? before : row.revealStart
      const { direction, range } = directionOf(before, after)
      if (range) {
        for (const boundary of boundariesBetween(range[0], range[1])) {
          touched.add(boundary)
          ;(direction === 'mask' ? masked : unmasked).add(boundary)
        }
      }
      return {
        nameKey: row.nameKey,
        before,
        after,
        direction,
        rangeFrom: range?.[0] ?? null,
        rangeTo: range?.[1] ?? null,
      }
    })
  const count = touched.size
  return {
    rows: resultRows,
    views: {
      total: count * REVEAL_VIEWS_PER_BOUNDARY,
      approved: count * 2,
      published: count * 3,
      hidden: 0,
      other: count,
      adminEdited: REVEAL_ADMIN_EDITED_BOUNDARIES.filter((boundary) =>
        touched.has(boundary),
      ).length,
      mask: masked.size * REVEAL_VIEWS_PER_BOUNDARY,
      unmask: unmasked.size * REVEAL_VIEWS_PER_BOUNDARY,
    },
    changeIds: [],
  }
}

function recordChange(
  group: MockRevealGroup,
  row: RevealRow,
  seed: Pick<
    RevealActivityRow,
    'changeKind' | 'before' | 'after' | 'beforeBasis' | 'afterBasis' | 'reason'
  >,
) {
  changeSequence += 1
  changes.push({
    changeId: changeSequence,
    nameKey: row.nameKey,
    groupKey: group.groupKey,
    kind: group.kind,
    surface: row.surfaces[0] ?? null,
    addedSurfaces: [],
    actor: currentMockAccountId() ?? 'admin',
    jobId: null,
    createdAt: new Date().toISOString(),
    ...seed,
  })
  return changeSequence
}

function applySave(
  group: MockRevealGroup,
  rows: CheckedRow[],
  reason: string,
  result: RevealResult,
) {
  const now = new Date().toISOString()
  const changeIds = rows
    .filter((row) => row.change)
    .map((request) => {
      const row = group.rows.find(
        (current) => current.nameKey === request.nameKey,
      ) as RevealRow
      const before = row.revealStart
      const beforeBasis = row.basis
      Object.assign(row, {
        revealStart: request.revealStart,
        basis: 'manual',
        pinned: true,
        lastHumanActor: currentMockAccountId() ?? 'admin',
        lastHumanAt: now,
        recheck: false,
        recheckSurfaces: [],
        recheckReleasedRevealStart: null,
        maskPending: row.maskPending || before !== request.revealStart,
      })
      return recordChange(group, row, {
        changeKind: 'save',
        before,
        after: request.revealStart,
        beforeBasis,
        afterBasis: 'manual',
        reason,
      })
    })
  return { ...result, changeIds }
}

function applyRevert(
  group: MockRevealGroup,
  rows: CheckedRow[],
  reason: string,
  result: RevealResult,
) {
  const changeIds = rows
    .filter((row) => row.revert)
    .map((request) => {
      const row = group.rows.find(
        (current) => current.nameKey === request.nameKey,
      ) as RevealRow
      const beforeBasis = row.basis
      Object.assign(row, { basis: null, pinned: false })
      return recordChange(group, row, {
        changeKind: 'revert',
        before: row.revealStart,
        after: row.revealStart,
        beforeBasis,
        afterBasis: null,
        reason,
      })
    })
  const views = Object.fromEntries(
    Object.keys(result.views).map((key) => [key, 0]),
  ) as RevealResult['views']
  return { ...result, views, changeIds }
}

async function handleWrite(
  mode: WriteMode,
  params: Record<string, string | readonly string[] | undefined>,
  request: Request,
) {
  const groupKey = decodeGroupRef(String(params.groupRef))
  if (groupKey === null) {
    return problem(400, 'invalid-query', 'groupRef must be base64url')
  }
  const checked = checkBody(await request.json().catch(() => null), mode)
  if (typeof checked === 'string') {
    return problem(400, 'invalid-request', checked)
  }
  const group = findGroup(Number(params.animeId), groupKey)
  const targets = group ? orderedRows(group) : []
  const touchesNonTarget = checked.rows.some(
    (row) =>
      (row.change || row.revert) &&
      group?.rows.some(
        (current) => current.nameKey === row.nameKey && !isTarget(current),
      ),
  )
  if (touchesNonTarget) {
    return problem(400, 'reveal-not-editable', 'row is not a reveal target')
  }
  if (!group || !sameAsSeen(targets, checked.rows)) {
    // 서버는 거절 뒤 지금 줄을 다시 읽는다 — 하나도 없으면 묶음이 사라진 것이다.
    if (targets.length === 0) {
      return problem(404, 'not-found', `group ${groupKey} not found`)
    }
    return problem(409, 'reveal-conflict', 'rows changed since read', {
      rows: targets,
    })
  }
  if (
    mode === 'revert' &&
    checked.rows.some(
      (row) =>
        row.revert &&
        !group.rows.find((current) => current.nameKey === row.nameKey)?.pinned,
    )
  ) {
    return problem(409, 'reveal-not-pinned', 'row is not pinned')
  }

  const result = computeResult(group, checked.rows, mode)
  if (mode === 'save') {
    return HttpResponse.json(
      applySave(group, checked.rows, checked.reason, result),
    )
  }
  if (mode === 'revert') {
    return HttpResponse.json(
      applyRevert(group, checked.rows, checked.reason, result),
    )
  }
  return HttpResponse.json(result)
}

export const revealHandlers = [
  http.get('*/v1/anime/:animeId/name-reveals', ({ params, request }) => {
    const search = new URL(request.url).searchParams
    const kind = search.get('kind') ?? 'person'
    const q = (search.get('q') ?? '').trim()
    const page = positiveIntParam(search.get('page'))
    if (kind !== 'person' && kind !== 'ability-battle') {
      return problem(400, 'invalid-query', `unknown kind: ${kind}`)
    }
    if (q.length > QUERY_MAX_LENGTH) {
      return problem(400, 'invalid-query', `q must be 0..${QUERY_MAX_LENGTH}`)
    }
    if (page === null) {
      return problem(400, 'invalid-query', 'page must be a positive integer')
    }

    const matched = groupsOf(Number(params.animeId)).filter(
      (group) => orderedRows(group).length > 0 && matchesQuery(group, q),
    )
    const selected = matched
      .filter((group) => kindCategory(group.kind) === kind)
      .map(summarize)
      .sort(bySortOrder)
    const start = (page - 1) * PAGE_SIZE

    return HttpResponse.json({
      page: {
        items: selected.slice(start, start + PAGE_SIZE),
        page,
        size: PAGE_SIZE,
        totalCount: selected.length,
      },
      kindCounts: {
        person: matched.filter((group) => group.kind === 'person').length,
        abilityBattle: matched.filter((group) => group.kind !== 'person')
          .length,
      },
    })
  }),

  http.get('*/v1/anime/:animeId/name-reveals/:groupRef', ({ params }) => {
    const groupKey = decodeGroupRef(String(params.groupRef))
    if (groupKey === null) {
      return problem(400, 'invalid-query', 'groupRef must be base64url')
    }
    const group = findGroup(Number(params.animeId), groupKey)
    if (!group || orderedRows(group).length === 0) {
      return problem(404, 'not-found', `group ${groupKey} not found`)
    }
    const summary = summarize(group)
    return HttpResponse.json({
      groupRef: summary.groupRef,
      groupKey: group.groupKey,
      kind: group.kind,
      nameKo: summary.nameKo,
      nameEn: summary.nameEn,
      firstAppearance: group.firstAppearance,
      lastBoundary: REVEAL_MOCK_LAST_BOUNDARY,
      rows: orderedRows(group),
    })
  }),

  http.post(
    '*/v1/anime/:animeId/name-reveals/:groupRef/preview',
    ({ params, request }) => handleWrite('preview', params, request),
  ),

  http.put(
    '*/v1/anime/:animeId/name-reveals/:groupRef',
    ({ params, request }) => handleWrite('save', params, request),
  ),

  http.post(
    '*/v1/anime/:animeId/name-reveals/:groupRef/revert',
    ({ params, request }) => handleWrite('revert', params, request),
  ),

  http.get('*/v1/anime/:animeId/activities/reveals', ({ params, request }) => {
    const page = positiveIntParam(new URL(request.url).searchParams.get('page'))
    if (page === null) {
      return problem(400, 'invalid-request', 'page must be a positive integer')
    }
    const rows =
      Number(params.animeId) === REVEAL_MOCK_ANIME_ID
        ? [...changes].sort(
            (left, right) =>
              compareBytes(right.createdAt, left.createdAt) ||
              right.changeId - left.changeId,
          )
        : []
    const start = (page - 1) * PAGE_SIZE
    return HttpResponse.json({
      page: {
        items: rows.slice(start, start + PAGE_SIZE),
        page,
        size: PAGE_SIZE,
        totalCount: rows.length,
      },
    })
  }),
]
