import { http, HttpResponse } from 'msw'
import { containsHangul } from '@/lib/source-value'
import {
  rangesOverlap,
  type FactCommandRange,
} from '@/routes/-fact-list/fact-command-overlap'
import {
  indexFieldRules,
  ruleKeyOf,
  schemaPathOf,
} from '@/routes/-fact-list/field-rows'
import {
  factCorrectionRequestSchema,
  factRemovalRequestSchema,
  type FactCorrectionRequest,
  type FactRemovalRequest,
} from '@/schemas/fact-list'
import {
  ENTITY_NAMES,
  FACT_FIELD_RULES,
  MOCK_REBUILD_PENDING,
  FACT_MOCK_ANIME_ID,
  REQUIRED_FACT_BLOCKS,
  createMockFactCommands,
  createMockFacts,
  type MockFact,
  type MockFactCommand,
} from './fact-fixtures'
import { currentMockAccountId } from './session-state'

/**
 * 원천 사실 목록 API의 목 핸들러.
 *
 * 쓰기가 상태를 실제로 바꾸고(대기 명령 적재·취소), 검사 순서는 서버의 사본이다 — 서버가 거절하는
 * 요청은 목도 같은 단계에서 같은 슬러그로 거절한다. 한 항목이라도 거절이면 상태는 그대로다.
 * 테스트는 `resetFactMocks()`로 초기 상태를 되돌린다.
 */

let facts = createMockFacts()
let commands = createMockFactCommands()
let commandSequence = 0

export function resetFactMocks() {
  facts = createMockFacts()
  commands = createMockFactCommands()
  commandSequence = 0
}

const DEFAULT_PAGE_SIZE = 30
const MAX_PAGE_SIZE = 50
const MAX_SUBJECTS = 50
const REASON_MAX_LENGTH = 1_000
const RISK_FILTERS = [
  'flagged',
  'forward_bleed',
  'hallucination',
  'scoring_incomplete',
  'not_scored',
  'unknown',
]
const BLOCK_ORDER = [
  'episode-summary',
  'character-graph',
  'season-summary',
  'clue-board',
  'timeline',
  'music-releases',
  'world-memo',
  'battle-record',
  'deduction-board',
  'ability-table',
]

const ruleIndex = indexFieldRules(FACT_FIELD_RULES)

function problem(status: number, slug: string, detail: string) {
  return HttpResponse.json(
    { type: slug, title: slug, status, detail },
    { status, headers: { 'Content-Type': 'application/problem+json' } },
  )
}

function factsOf(animeId: number) {
  return facts.get(animeId) ?? []
}

function commandsOf(animeId: number) {
  return commands.get(animeId) ?? []
}

/** 작품의 열린 원천 사실 명령 수 — 「사실만 반영」 발주 목이 이 값으로 409를 가른다. */
export function countOpenSourceFactCommands(animeId: number) {
  return commandsOf(animeId).length
}

/** 값의 64자 16진 지문 — 내용이 같으면 같다. 서버 지문과 같은 값일 필요는 없다(불투명 값). */
function digestOf(value: unknown) {
  const text = JSON.stringify(value) ?? ''
  let hex = ''
  for (let round = 0; round < 8; round += 1) {
    let hash = 0x811c9dc5 ^ round
    for (let index = 0; index < text.length; index += 1) {
      hash ^= text.charCodeAt(index)
      hash = Math.imul(hash, 0x01000193)
    }
    hex += (hash >>> 0).toString(16).padStart(8, '0')
  }
  return hex
}

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

/** 항목 경로 → 지문 — 객체 원소를 가진 배열의 원소마다. 루트는 싣지 않는다. */
function itemDigestsOf(payload: unknown, path = ''): Record<string, string> {
  if (Array.isArray(payload)) {
    return Object.assign(
      {},
      ...payload.map((element, index) => {
        if (!isPlainObject(element)) return {}
        const itemPath = path === '' ? String(index) : `${path}.${index}`
        return {
          [itemPath]: digestOf(element),
          ...itemDigestsOf(element, itemPath),
        }
      }),
    )
  }
  if (!isPlainObject(payload)) return {}
  return Object.assign(
    {},
    ...Object.entries(payload).map(([key, value]) =>
      itemDigestsOf(value, path === '' ? key : `${path}.${key}`),
    ),
  )
}

function valueAt(payload: unknown, path: string): unknown {
  if (path === '') return payload
  return path.split('.').reduce<unknown>((current, segment) => {
    if (Array.isArray(current)) return current[Number(segment)]
    return isPlainObject(current) ? current[segment] : undefined
  }, payload)
}

function subjectKeyOf(fact: MockFact) {
  return `${fact.block}|${fact.canonicalFoldKey}`
}

function sameKeyCountOf(fact: MockFact, all: readonly MockFact[]) {
  return all.filter(
    (other) =>
      other.episode === fact.episode &&
      other.block === fact.block &&
      other.foldKey === fact.foldKey,
  ).length
}

function groupOf(fact: MockFact, all: readonly MockFact[]) {
  return all.filter((other) => subjectKeyOf(other) === subjectKeyOf(fact))
}

function scopeOf(command: MockFactCommand) {
  if (command.episode === null) return 'subject'
  return command.action === 'remove' && command.factPath === null
    ? 'fact'
    : 'item'
}

function rangeOfCommand(command: MockFactCommand): FactCommandRange {
  return {
    scope: scopeOf(command),
    action: command.action,
    episode: command.episode,
    foldKey: command.foldKey,
    path: command.factPath ?? '',
  }
}

/**
 * 사실에 붙는 열린 명령 — 회차 있는 명령은 그 사실(회차·저장 키)에, 대상 전체 명령은 같은 대표
 * 묶음의 경계 이하 회차 사실 전부에 붙는다.
 */
function commandsOn(
  fact: MockFact,
  all: readonly MockFact[],
  open: readonly MockFactCommand[],
) {
  const groupKeys = new Set(groupOf(fact, all).map((other) => other.foldKey))
  return open.filter((command) => {
    if (command.block !== fact.block) return false
    if (command.episode === null) {
      return groupKeys.has(command.foldKey) && fact.episode <= command.boundary
    }
    return command.foldKey === fact.foldKey && command.episode === fact.episode
  })
}

/** 항목 배열 원소의 부모 배열 규칙 — 하한 검사는 `item_array` ∧ `minItems ≥ 1`만 본다. */
function arrayBoundOf(block: string, itemPath: string) {
  const segments = itemPath.split('.')
  if (segments.length < 2) return null
  const field = segments[segments.length - 2]
  const parent = segments.slice(0, -2).join('.')
  const rule = ruleIndex.get(ruleKeyOf(block, schemaPathOf(parent), field))
  if (rule?.valueKind !== 'item_array' || (rule.minItems ?? 0) < 1) return null
  return {
    arrayPath: segments.slice(0, -1).join('.'),
    minItems: rule.minItems ?? 0,
  }
}

/**
 * 원소를 하나 더 지우면 하한 밑이 되는가 — 실효 원소 수 = 지금 원소 수 − 같은 배열에 열린
 * 항목 삭제 명령 수(이번 요청이 거두는 명령은 빼고 센다).
 */
function isBelowBound(
  fact: MockFact,
  itemPath: string,
  open: readonly MockFactCommand[],
  replacedIds: ReadonlySet<string> = new Set(),
) {
  const bound = arrayBoundOf(fact.block, itemPath)
  if (!bound) return false
  const elements = valueAt(fact.payload, bound.arrayPath)
  const count = Array.isArray(elements) ? elements.length : 0
  const pendingSiblings = open.filter(
    (command) =>
      !replacedIds.has(command.commandId) &&
      command.action === 'remove' &&
      command.foldKey === fact.foldKey &&
      command.episode === fact.episode &&
      command.factPath !== null &&
      command.factPath.startsWith(`${bound.arrayPath}.`) &&
      command.factPath.split('.').length === itemPath.split('.').length,
  ).length
  return count - pendingSiblings - 1 < bound.minItems
}

function serializeFact(
  fact: MockFact,
  all: readonly MockFact[],
  open: readonly MockFactCommand[],
) {
  const sameKeyCount = sameKeyCountOf(fact, all)
  const isRematch = fact.foldKey.includes('#')
  const isSingle = sameKeyCount === 1 && !isRematch
  const itemDigests = itemDigestsOf(fact.payload)
  const boundaries = fact.usage.items.map((item) => item.boundary)
  return {
    episode: fact.episode,
    foldKey: fact.foldKey,
    ordinal: fact.ordinal,
    sameKeyCount,
    kind: fact.kind,
    lane: fact.lane,
    fillerArcId: fact.fillerArcId,
    payload: fact.payload,
    itemDigests,
    origin: fact.origin,
    risk: fact.risk,
    editable: isSingle,
    removable: { item: isSingle, fact: isSingle, subject: !isRematch },
    nonRemovableItemPaths: Object.keys(itemDigests).filter((path) =>
      isBelowBound(fact, path, open),
    ),
    usage: {
      viewCount: new Set(
        fact.usage.items.map((item) => `${item.boundary}:${item.lang}`),
      ).size,
      firstBoundary: boundaries.length > 0 ? Math.min(...boundaries) : null,
      useKinds: [...new Set(fact.usage.items.flatMap((item) => item.useKinds))],
      unknownViewCount: fact.usage.unknownViews.length,
    },
    pendingCommands: commandsOn(fact, all, open).map((command) => ({
      commandId: command.commandId,
      scope: scopeOf(command),
      action: command.action,
      factPath: command.factPath,
      correctedFields: command.correctedFields,
      actorName: command.actorName,
      createdAt: command.createdAt,
      digestFailure: command.digestFailure,
    })),
  }
}

function matchesRisk(fact: MockFact, risk: string | null) {
  switch (risk) {
    case null:
      return true
    case 'flagged':
      return (
        fact.risk.forwardBleed ||
        fact.risk.hallucination ||
        fact.risk.state === 'scoring_incomplete'
      )
    case 'forward_bleed':
      return fact.risk.forwardBleed
    case 'hallucination':
      return fact.risk.hallucination
    default:
      return fact.risk.state === risk
  }
}

function isRisky(fact: MockFact) {
  return matchesRisk(fact, 'flagged')
}

function blockRank(block: string) {
  const rank = BLOCK_ORDER.indexOf(block)
  return rank === -1 ? BLOCK_ORDER.length : rank
}

/** 커서는 불투명 값이다 — 목은 다음 대상 순번의 base64url. */
function encodeCursor(index: number) {
  return btoa(JSON.stringify({ i: index }))
    .replaceAll('+', '-')
    .replaceAll('/', '_')
    .replace(/=+$/, '')
}

function decodeCursor(raw: string) {
  try {
    const parsed: unknown = JSON.parse(
      atob(raw.replaceAll('-', '+').replaceAll('_', '/')),
    )
    if (!isPlainObject(parsed)) return null
    const index = parsed.i
    return typeof index === 'number' && Number.isInteger(index) && index >= 0
      ? index
      : null
  } catch {
    return null
  }
}

interface ListQuery {
  episode: number | null
  block: string | null
  subject: string[]
  risk: string | null
  cursor: number
  size: number
}

/** 조회 파라미터 형식 — 어긋나면 400 `invalid-query` 사유 문장, 통과면 해석한 값. */
function parseListQuery(search: URLSearchParams): ListQuery | string {
  const rawEpisode = search.get('episode')
  const episode = rawEpisode === null ? null : Number(rawEpisode)
  if (episode !== null && (!Number.isInteger(episode) || episode < 1)) {
    return 'episode must be a positive integer'
  }
  const block = search.get('block')
  if (block !== null && block.trim() === '') return 'block must not be blank'
  const subject = search.getAll('subject')
  if (subject.length > MAX_SUBJECTS) return 'subject accepts at most 50 keys'
  if (subject.some((key) => key.trim() === ''))
    return 'subject must not be blank'
  const risk = search.get('risk')
  if (risk !== null && !RISK_FILTERS.includes(risk)) return 'unknown risk'
  const rawSize = search.get('size')
  const size = rawSize === null ? DEFAULT_PAGE_SIZE : Number(rawSize)
  if (!Number.isInteger(size) || size < 1 || size > MAX_PAGE_SIZE) {
    return 'size must be 1..50'
  }
  const rawCursor = search.get('cursor')
  const cursor = rawCursor === null ? 0 : decodeCursor(rawCursor)
  if (cursor === null) return 'cursor cannot be decoded'
  return { episode, block, subject, risk, cursor, size }
}

function listFacts(animeId: number, query: ListQuery) {
  const all = factsOf(animeId)
  const open = commandsOf(animeId)
  const filtered = all.filter(
    (fact) =>
      (query.episode === null || fact.episode === query.episode) &&
      (query.block === null || fact.block === query.block) &&
      matchesRisk(fact, query.risk),
  )
  const groups = new Map<string, MockFact[]>()
  for (const fact of filtered) {
    groups.set(subjectKeyOf(fact), [
      ...(groups.get(subjectKeyOf(fact)) ?? []),
      fact,
    ])
  }
  const isPicked = (group: MockFact[]) =>
    query.subject.length === 0 ||
    group.some(
      (fact) =>
        query.subject.includes(fact.foldKey) ||
        query.subject.includes(fact.canonicalFoldKey),
    )
  const picked = [...groups.values()].filter(isPicked)
  const readOnlyHiddenCount = picked
    .flat()
    .filter((fact) => fact.readOnly).length

  const subjects = picked
    .map((group) => group.filter((fact) => !fact.readOnly))
    .filter((group) => group.length > 0)
    .map((group) => {
      const sorted = [...group].sort(
        (a, b) =>
          a.episode - b.episode ||
          a.foldKey.localeCompare(b.foldKey) ||
          a.ordinal - b.ordinal,
      )
      return {
        block: sorted[0].block,
        subjectKey: sorted[0].canonicalFoldKey,
        labelEn: sorted[0].labelEn,
        labelKo: sorted[0].labelKo,
        foldKeys: [...new Set(sorted.map((fact) => fact.foldKey))],
        hasRisk: sorted.some(isRisky),
        firstEpisode: sorted[0].episode,
        facts: sorted,
      }
    })
    .sort(
      (a, b) =>
        Number(b.hasRisk) - Number(a.hasRisk) ||
        a.firstEpisode - b.firstEpisode ||
        blockRank(a.block) - blockRank(b.block) ||
        a.block.localeCompare(b.block) ||
        a.subjectKey.localeCompare(b.subjectKey),
    )

  const page = subjects.slice(query.cursor, query.cursor + query.size)
  const nextIndex = query.cursor + query.size
  const pageFacts = page.flatMap((subject) => subject.facts)

  return {
    subjects: page.map(({ facts: subjectFacts, ...subject }) => ({
      ...subject,
      facts: subjectFacts.map((fact) => serializeFact(fact, all, open)),
    })),
    entityNames: entityNamesOf(
      page.map((subject) => subject.subjectKey),
      pageFacts,
    ),
    requiredBlockFacts: requiredBlockFactsOf(pageFacts, all, open),
    summary: {
      pendingSourceCommandCount: open.length,
      failedSourceCommandCount: open.filter((command) => command.digestFailure)
        .length,
      readOnlyHiddenCount,
    },
    nextCursor: nextIndex < subjects.length ? encodeCursor(nextIndex) : null,
  }
}

function referencedIds(value: unknown): string[] {
  if (Array.isArray(value)) return value.flatMap(referencedIds)
  if (!isPlainObject(value)) return []
  return Object.entries(value).flatMap(([key, child]) => {
    if (key.endsWith('EntityId')) {
      return Array.isArray(child) ? child.map(String) : [String(child)]
    }
    return referencedIds(child)
  })
}

function entityNamesOf(subjectKeys: string[], pageFacts: MockFact[]) {
  const ids = new Set([
    ...subjectKeys,
    ...pageFacts.flatMap((fact) => referencedIds(fact.payload)),
  ])
  return Object.fromEntries(
    [...ids]
      .filter((id) => id in ENTITY_NAMES)
      .map((id) => [id, ENTITY_NAMES[id]]),
  )
}

function requiredBlockFactsOf(
  pageFacts: MockFact[],
  all: readonly MockFact[],
  open: readonly MockFactCommand[],
) {
  const episodes = new Set(pageFacts.map((fact) => fact.episode))
  const entries = REQUIRED_FACT_BLOCKS.flatMap((block) =>
    [...episodes].flatMap((episode) => {
      const active = all.filter(
        (fact) =>
          fact.block === block && fact.episode === episode && !fact.readOnly,
      )
      if (active.length === 0) return []
      const pendingRemoval = active.filter((fact) =>
        commandsOn(fact, all, open).some(
          (command) =>
            command.action === 'remove' && scopeOf(command) !== 'item',
        ),
      ).length
      return [
        [`${episode}:${block}`, { active: active.length, pendingRemoval }],
      ]
    }),
  )
  return Object.fromEntries(entries)
}

/** 좌표 4값으로 사실 하나를 찾는다. 회차·순번은 양의 정수 문자열이어야 한다. */
function findFact(animeId: number, coordinate: FactCorrectionRequest['fact']) {
  return (
    factsOf(animeId).find(
      (fact) =>
        fact.episode === coordinate.episode &&
        fact.block === coordinate.block &&
        fact.foldKey === coordinate.foldKey &&
        fact.ordinal === coordinate.ordinal,
    ) ?? null
  )
}

function positiveInteger(raw: string | null) {
  if (raw === null) return null
  const value = Number(raw)
  return Number.isInteger(value) && value > 0 ? value : null
}

function coordinateOf(search: URLSearchParams) {
  const episode = positiveInteger(search.get('episode'))
  const block = search.get('block')?.trim() ?? ''
  const foldKey = search.get('foldKey')?.trim() ?? ''
  if (episode === null || block === '' || foldKey === '') return null
  return { episode, block, foldKey }
}

/** 필드 하나의 규칙 검사 — 거절 슬러그, 통과면 null. */
function fieldProblem(
  block: string,
  path: string,
  field: string,
  value: unknown,
) {
  const rule = ruleIndex.get(ruleKeyOf(block, schemaPathOf(path), field))
  if (!rule || !rule.editable) return 'field-not-editable'
  const allowed = rule.allowedValues.map((option) => option.value)
  const withinCount = (list: unknown[]) =>
    list.length >= (rule.minItems ?? 0) &&
    (rule.maxItems === null || list.length <= rule.maxItems)
  switch (rule.valueKind) {
    case 'text':
      if (typeof value !== 'string') return 'invalid-request'
      return value.trim() === '' && !rule.allowEmpty ? 'invalid-request' : null
    case 'text_list':
      return Array.isArray(value) &&
        value.every((item) => typeof item === 'string') &&
        withinCount(value)
        ? null
        : 'invalid-request'
    case 'closed_one':
      return typeof value === 'string' && allowed.includes(value)
        ? null
        : 'field-not-editable'
    case 'closed_many':
      if (!Array.isArray(value) || new Set(value).size !== value.length) {
        return 'invalid-request'
      }
      if (!value.every((item) => allowed.includes(item))) {
        return 'field-not-editable'
      }
      return withinCount(value) ? null : 'invalid-request'
    case 'flag':
      return typeof value === 'boolean' ? null : 'invalid-request'
    default:
      return 'field-not-editable'
  }
}

/** 겹치는 열린 명령 — 적재 순으로, 명령 번호로 한 번씩. */
function overlapping(
  candidates: readonly MockFactCommand[],
  requests: readonly FactCommandRange[],
) {
  return candidates
    .filter((command) =>
      requests.some((request) =>
        rangesOverlap(request, rangeOfCommand(command)),
      ),
    )
    .sort(
      (a, b) =>
        a.createdAt.localeCompare(b.createdAt) ||
        a.commandId.localeCompare(b.commandId),
    )
}

const SCOPE_LABELS: Record<string, string> = {
  item: '원천 사실 고치기',
  fact: '회차 사실 삭제',
  subject: '카드 삭제',
}

function labelOf(command: MockFactCommand) {
  const tail =
    command.action === 'remove' && scopeOf(command) === 'item'
      ? '항목 삭제'
      : SCOPE_LABELS[scopeOf(command)]
  return `${command.boundary}화 · EN · ${command.block} · ${command.foldKey} · ${tail}`
}

/** 거둔 명령을 상태에서 빼고 응답의 `replaced`로 옮긴다. */
function replace(animeId: number, replaced: readonly MockFactCommand[]) {
  const ids = new Set(replaced.map((command) => command.commandId))
  commands.set(
    animeId,
    commandsOf(animeId).filter((command) => !ids.has(command.commandId)),
  )
  const me = currentMockAccountId()
  return replaced.map((command) => ({
    commandId: command.commandId,
    actorName: command.actorName,
    createdAt: command.createdAt,
    mine: command.actorName === me,
    label: labelOf(command),
  }))
}

function enqueue(
  animeId: number,
  seed: Omit<
    MockFactCommand,
    'commandId' | 'actorName' | 'createdAt' | 'digestFailure'
  >,
) {
  commandSequence += 1
  const command: MockFactCommand = {
    ...seed,
    commandId: `fact-cmd-new-${commandSequence}`,
    actorName: currentMockAccountId() ?? 'unknown',
    createdAt: new Date(
      Date.UTC(2026, 9, 20, 6, 0, commandSequence),
    ).toISOString(),
    digestFailure: null,
  }
  commands.set(animeId, [...commandsOf(animeId), command])
  return command.commandId
}

function correct(animeId: number, request: FactCorrectionRequest) {
  const target = findFact(animeId, request.fact)
  if (!target) return problem(404, 'fact-not-found', 'fact not found')
  if (target.readOnly) {
    return problem(400, 'field-not-editable', 'read-only fact')
  }
  const all = factsOf(animeId)
  if (sameKeyCountOf(target, all) > 1) {
    return problem(409, 'fact-ambiguous', 'same key appears twice')
  }
  const digests = itemDigestsOf(target.payload)
  for (const item of request.items) {
    if (item.path !== '' && digests[item.path] !== item.digest) {
      return problem(404, 'fact-not-found', `stale item ${item.path}`)
    }
  }
  // 지금 값과 같은 필드는 뺀다 — 남은 필드가 없는 항목은 되돌림이다.
  const remaining = request.items.map((item) => {
    const element = valueAt(target.payload, item.path)
    const current = isPlainObject(element) ? element : {}
    return {
      path: item.path,
      digest: item.digest ?? null,
      fields: Object.fromEntries(
        Object.entries(item.fields).filter(
          ([field, value]) =>
            JSON.stringify(current[field]) !== JSON.stringify(value),
        ),
      ),
    }
  })
  for (const item of remaining) {
    for (const [field, value] of Object.entries(item.fields)) {
      const slug = fieldProblem(target.block, item.path, field, value)
      if (slug !== null) return problem(400, slug, `${item.path}.${field}`)
    }
  }
  if (remaining.some((item) => containsHangul(item.fields))) {
    return problem(400, 'invalid-request', 'source values must be English')
  }

  const open = commandsOf(animeId)
  const replaced = overlapping(
    commandsOn(target, all, open),
    request.items.map((item) => ({
      scope: 'item',
      action: 'correct',
      episode: target.episode,
      foldKey: target.foldKey,
      path: item.path,
    })),
  )
  const replacedRows = replace(animeId, replaced)
  const commandIds = remaining
    .filter((item) => Object.keys(item.fields).length > 0)
    .map((item) =>
      enqueue(animeId, {
        block: target.block,
        foldKey: target.foldKey,
        episode: target.episode,
        factPath: item.path === '' ? null : item.path,
        action: 'correct',
        correctedFields: item.fields,
        itemDigest: item.digest,
        boundary: target.episode,
      }),
    )
  return HttpResponse.json({ commandIds, replaced: replacedRows })
}

function remove(animeId: number, request: FactRemovalRequest) {
  const target = findFact(animeId, request.fact)
  if (!target) return problem(404, 'fact-not-found', 'fact not found')
  const all = factsOf(animeId)
  const group = groupOf(target, all)
  const covered = request.unit === 'subject' ? group : [target]
  if (covered.some((fact) => fact.readOnly)) {
    return problem(400, 'field-not-editable', 'subject has read-only facts')
  }
  if (request.unit !== 'subject' && sameKeyCountOf(target, all) > 1) {
    return problem(409, 'fact-ambiguous', 'same key appears twice')
  }
  if (request.unit === 'item') {
    const digests = itemDigestsOf(target.payload)
    if (digests[request.itemPath ?? ''] !== request.itemDigest) {
      return problem(404, 'fact-not-found', `stale item ${request.itemPath}`)
    }
  }

  const open = commandsOf(animeId)
  const range: FactCommandRange = {
    scope: request.unit,
    action: 'remove',
    episode: request.unit === 'subject' ? null : target.episode,
    foldKey: target.foldKey,
    path: request.itemPath ?? '',
  }
  const candidates =
    request.unit === 'subject'
      ? open.filter(
          (command) =>
            command.block === target.block &&
            group.some((fact) => fact.foldKey === command.foldKey),
        )
      : commandsOn(target, all, open)
  const replaced = overlapping(candidates, [range])
  if (
    request.unit === 'item' &&
    isBelowBound(
      target,
      request.itemPath ?? '',
      open,
      new Set(replaced.map((command) => command.commandId)),
    )
  ) {
    return problem(409, 'item-removal-below-bound', 'last item of the array')
  }

  const replacedRows = replace(animeId, replaced)
  const commandId = enqueue(animeId, {
    block: target.block,
    foldKey: target.foldKey,
    episode: request.unit === 'subject' ? null : target.episode,
    factPath: request.unit === 'item' ? (request.itemPath ?? null) : null,
    action: 'remove',
    correctedFields: null,
    itemDigest: request.unit === 'item' ? (request.itemDigest ?? null) : null,
    boundary: Math.max(...group.map((fact) => fact.episode)),
  })
  return HttpResponse.json({ commandIds: [commandId], replaced: replacedRows })
}

export const factHandlers = [
  http.get('*/v1/fact-field-rules', () => HttpResponse.json(FACT_FIELD_RULES)),

  http.get('*/v1/anime/:animeId/rebuild-pending', ({ params }) =>
    HttpResponse.json(
      Number(params.animeId) === FACT_MOCK_ANIME_ID
        ? MOCK_REBUILD_PENDING
        : {
            total: 0,
            approved: 0,
            published: 0,
            hidden: 0,
            other: 0,
            adminEdited: 0,
            latestRecordedAt: null,
          },
    ),
  ),

  http.get('*/v1/anime/:animeId/facts/usage', ({ params, request }) => {
    const coordinate = coordinateOf(new URL(request.url).searchParams)
    if (!coordinate) {
      return problem(
        400,
        'invalid-query',
        'episode, block and foldKey are required',
      )
    }
    const target = factsOf(Number(params.animeId)).find(
      (fact) =>
        fact.episode === coordinate.episode &&
        fact.block === coordinate.block &&
        fact.foldKey === coordinate.foldKey,
    )
    // 사실이 없으면 빈 목록이다(오류가 아니다).
    return HttpResponse.json(target?.usage ?? { items: [], unknownViews: [] })
  }),

  http.get('*/v1/anime/:animeId/facts/evidence', ({ params, request }) => {
    const search = new URL(request.url).searchParams
    const coordinate = coordinateOf(search)
    const ordinal = positiveInteger(search.get('ordinal'))
    if (!coordinate || ordinal === null) {
      return problem(
        400,
        'invalid-query',
        'episode, block, foldKey and ordinal are required',
      )
    }
    const target = findFact(Number(params.animeId), { ...coordinate, ordinal })
    if (!target) return problem(404, 'fact-not-found', 'fact not found')
    const isHidden =
      target.evidence.state === 'source_changed' ||
      target.evidence.state === 'unrecorded_untrusted'
    return HttpResponse.json({
      ...coordinate,
      ordinal,
      ...target.evidence,
      // 서버는 이 두 상태에서 문장을 비운다 — 목은 화면이 스스로 숨기는지 보려고 일부러 싣는다.
      lines:
        isHidden && target.evidence.lines === null
          ? [{ line: 1, text: 'Stale sentence the screen must not draw.' }]
          : target.evidence.lines,
    })
  }),

  http.get('*/v1/anime/:animeId/facts', ({ params, request }) => {
    const query = parseListQuery(new URL(request.url).searchParams)
    if (typeof query === 'string') {
      return problem(400, 'invalid-query', query)
    }
    return HttpResponse.json(listFacts(Number(params.animeId), query))
  }),

  http.post(
    '*/v1/anime/:animeId/facts/corrections',
    async ({ params, request }) => {
      const body = factCorrectionRequestSchema.safeParse(
        await request.json().catch(() => null),
      )
      if (!body.success) {
        return problem(400, 'invalid-request', 'invalid correction body')
      }
      return correct(Number(params.animeId), body.data)
    },
  ),

  http.post(
    '*/v1/anime/:animeId/facts/removals',
    async ({ params, request }) => {
      const body = factRemovalRequestSchema.safeParse(
        await request.json().catch(() => null),
      )
      if (!body.success) {
        return problem(400, 'invalid-request', 'invalid removal body')
      }
      return remove(Number(params.animeId), body.data)
    },
  ),

  // 사실 목록의 대기 명령만 받는다 — 모르는 번호는 돌려보내 뒤의 블록 뷰·개요 목이 처리한다.
  http.post('*/v1/commands/:commandId/cancel', async ({ params, request }) => {
    const commandId = String(params.commandId)
    const owner = [...commands.entries()].find(([, list]) =>
      list.some((command) => command.commandId === commandId),
    )
    if (!owner) return undefined
    const body: unknown = await request.json().catch(() => null)
    const reason =
      isPlainObject(body) && typeof body.reason === 'string'
        ? body.reason.trim()
        : ''
    if (reason.length === 0 || reason.length > REASON_MAX_LENGTH) {
      return problem(400, 'invalid-request', 'reason is required')
    }
    const [animeId, list] = owner
    commands.set(
      animeId,
      list.filter((command) => command.commandId !== commandId),
    )
    return new HttpResponse(null, { status: 200 })
  }),
]
