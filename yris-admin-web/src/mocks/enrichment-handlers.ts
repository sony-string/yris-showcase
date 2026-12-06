import { HttpResponse, http } from 'msw'
import type { RequestHandler } from 'msw'
import type { EnrichmentCandidate } from '@/schemas/enrichment'

/**
 * 보강 후보 목 (SPEC-FDH-143-web §6 · 계약 정본은 ARCH-FDH-143 §5 · 칸 18종은 SPEC-FDH-143-api §3).
 *
 * **목이 곧 계약 예시다** — 응답 칸 18종을 모두 채우고, 빈 값 여덟 갈래·판정 축 세 값·미지 열거값·
 * 지적 다건이 한 말뭉치에 다 들어 있는 것은 그 값마다 화면이 달라야 하기 때문이다. 여기서 형태가
 * 어긋나면 실서버에 붙이는 시점에 처음 드러난다(`mocks/glossary-handlers.ts` 선례).
 *
 * **좁히기·정렬·쪽 나누기도 서버 규칙 그대로 흉내 낸다**(ARCH §6 D-1) — 회차 오름차순에 동률은
 * `candidateId` 오름차순, 쪽 크기 기본 20·상한 50(초과는 거부가 아니라 접기)이다.
 *
 * **쓰기는 목 안의 값을 실제로 고친다** — 재조회가 낙관적 업데이트를 대신하는 구조라, 목이 값을
 * 안 고치면 dev에서 그 구조가 검증되지 않는다.
 */

function problem(status: number, type: string, detail: string) {
  // `detail`은 진단용 영문이다 — 화면은 슬러그로만 분기한다(SPEC §3).
  return HttpResponse.json({ type, title: type, status, detail }, { status })
}

/** 말뭉치가 있는 작품 — 대기 후보 121건(케이스 38의 쪽 나누기가 이 수에 기댄다). */
export const ENRICHMENT_ANIME_ID = 21
/** 등록은 됐고 대기 후보가 한 건도 없는 작품 — 「대기 후보가 없습니다」의 예시다. */
export const EMPTY_ENRICHMENT_ANIME_ID = 22

/** 서버 기본 쪽 크기. 화면은 이 값을 요청에 싣지 않고 응답으로 돌려받는다. */
export const ENRICHMENT_PAGE_SIZE = 20
/** 쪽 크기 상한 — 넘으면 거부가 아니라 이 값으로 접는다(ARCH §5). */
const ENRICHMENT_MAX_PAGE_SIZE = 50

const FAILED_CONDITION_COLUMNS: Record<string, keyof EnrichmentCandidate> = {
  'line-cite': 'conditionLineCite',
  confidence: 'conditionConfidence',
  'no-forward-bleed': 'conditionNoForwardBleed',
  harness: 'conditionHarness',
  'no-new-entity': 'conditionNoNewEntity',
}

function candidateId(sequence: number) {
  return `e0000000-0000-4000-8000-${String(sequence).padStart(12, '0')}`
}

/**
 * 계약이 거부할 후보 — 적재·회수 둘 다 409 `contract-rejected`로 끝난다.
 * 화면이 「재시도해도 같습니다」로 갈라 그리는 자리를 dev에서 눌러 볼 수 있게 둔다.
 */
export const CONTRACT_REJECTED_CANDIDATE_ID = candidateId(8)
/** 계약 접근이 장애인 후보 — 적재·회수 둘 다 503 `upstream-unavailable`이다(재시도가 곧 복구). */
export const UPSTREAM_UNAVAILABLE_CANDIDATE_ID = candidateId(9)
/** 이미 소화된 판정이 걸린 후보 — 회수가 409 `command-consumed`로 끝난다. */
export const CONSUMED_CANDIDATE_ID = candidateId(7)

interface MockCandidate extends EnrichmentCandidate {
  /** 그 후보의 마지막 판정 명령이 소화분인가 — 회수의 세 갈래를 가르는 값이다(ARCH §6 D-4). */
  isConsumed: boolean
}

type CandidateSeed = Partial<MockCandidate> & { episodeN: number }

let sequence = 0

/** 모든 칸이 찬 기본 행 — 갈래마다 필요한 칸만 덮어쓴다. */
function candidate(seed: CandidateSeed): MockCandidate {
  sequence += 1
  const id = candidateId(sequence)
  const defaults: MockCandidate = {
    candidateId: id,
    episodeN: seed.episodeN,
    targetLabel: `${seed.episodeN}화 · 별을 줍는 아이`,
    blockType: 'ability-table',
    confidenceScore: 0.912,
    thresholdT: 0.85,
    candidateContent: '루카의 별빛 감응은 달빛 아래에서만 배율이 두 배가 된다.',
    candidatePayload: {
      content: '루카의 별빛 감응은 달빛 아래에서만 배율이 두 배가 된다.',
      block_type: 'ability-table',
      reveal_max_episode: seed.episodeN,
      provenance: 'enriched-manual',
      citation_lines: [12, 48],
    },
    citationLines: [12, 48],
    entityRefs: [`${ENRICHMENT_ANIME_ID}:character:luca`],
    conditionLineCite: true,
    conditionConfidence: true,
    conditionNoForwardBleed: true,
    conditionHarness: true,
    conditionNoNewEntity: true,
    harnessStopReason: 'pass',
    harnessFindings: [],
    decision: 'none',
    isConsumed: false,
  }
  // 씨앗이 id를 덮지 못하게 한다 — 순번이 곧 동률 정렬 키다.
  return { ...defaults, ...seed, candidateId: id }
}

/** 눈에 띄는 9건 — 화면이 갈라지는 값마다 한 건씩. 회차 1~3이라 첫 쪽에 함께 선다. */
function createNotableCandidates(): MockCandidate[] {
  return [
    // 재료 12종이 모두 찬 행 + 조건 ④만 × + 지적 2건(근거 줄 없는 건 포함) — 케이스 2·3·7·8·10.
    candidate({
      episodeN: 1,
      conditionHarness: false,
      harnessStopReason: 'k_reached',
      entityRefs: [
        `${ENRICHMENT_ANIME_ID}:character:luca`,
        `${ENRICHMENT_ANIME_ID}:term:starlight-resonance`,
      ],
      harnessFindings: [
        {
          criterion: 'naming-consistency',
          target: '본문 2문장',
          reason: "'쇠금봉'은 '금쇄봉'의 오기로 보인다",
          evidence_line: 48,
        },
        {
          criterion: 'citation-scope',
          target: '본문 전체',
          reason: '근거 줄이 지목되지 않은 서술이 섞여 있다',
          evidence_line: null,
        },
      ],
    }),
    // 빈 값 여덟 갈래가 **한 행에** — 케이스 4·5. 하나로 뭉치면 화면이 없는 사실을 만든다(SD-7).
    candidate({
      episodeN: 1,
      targetLabel: null,
      confidenceScore: null,
      thresholdT: null,
      candidateContent: '',
      candidatePayload: { block_type: 'clue-board' },
      blockType: 'clue-board',
      citationLines: [],
      entityRefs: [],
      conditionLineCite: false,
      conditionConfidence: false,
      harnessStopReason: null,
      harnessFindings: [],
    }),
    // 계약이 값을 하나 늘린 행 — 미지 `blockType`·미지 `harnessStopReason`(케이스 6).
    candidate({
      episodeN: 1,
      blockType: 'future-block',
      harnessStopReason: 'future_stop',
      conditionHarness: false,
      candidatePayload: {
        content: '미지 블록 종류의 후보',
        block_type: 'future-block',
      },
    }),
    // 판정 축 두 값 — 「승격 요청함 · 반영 대기」와 「반려 요청함 · 반영 대기」(케이스 12).
    candidate({
      episodeN: 2,
      blockType: 'battle-record',
      decision: 'promote',
      conditionConfidence: false,
    }),
    candidate({
      episodeN: 2,
      blockType: 'world-memo',
      decision: 'reject',
      conditionNoForwardBleed: false,
    }),
    // 지적 4건 — 접힘에서 첫 건만 보이고 여닫이 이름에 남은 3건이 드러난다(케이스 9).
    candidate({
      episodeN: 2,
      blockType: 'deduction-board',
      conditionHarness: false,
      harnessStopReason: 'no_progress',
      harnessFindings: Array.from({ length: 4 }, (_, index) => ({
        criterion: `criterion-${index + 1}`,
        target: `본문 ${index + 1}문장`,
        reason: `${index + 1}번째 지적 사유`,
        evidence_line: index === 3 ? null : 10 + index,
      })),
    }),
    // 소화된 판정이 걸린 후보 — 회수가 409 `command-consumed`로 끝난다.
    candidate({
      episodeN: 3,
      blockType: 'episode-summary',
      decision: 'promote',
      isConsumed: true,
    }),
    // 계약 거부 대역 — 적재·회수 둘 다 409 `contract-rejected`.
    candidate({
      episodeN: 3,
      blockType: 'character-graph',
      conditionNoNewEntity: false,
    }),
    // 계약 장애 대역 — 적재·회수 둘 다 503 `upstream-unavailable`.
    candidate({
      episodeN: 3,
      blockType: 'season-summary',
      conditionLineCite: false,
    }),
  ]
}

const FILLER_BLOCK_TYPES = [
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

/** 나머지 112건 — 회차 4~100에 흩고 조건 5종이 돌아가며 하나씩 ×가 된다. */
function createFillerCandidates(): MockCandidate[] {
  return Array.from({ length: 112 }, (_, index) => {
    const failed = index % 5
    return candidate({
      episodeN: 4 + (index % 97),
      blockType: FILLER_BLOCK_TYPES[index % FILLER_BLOCK_TYPES.length],
      confidenceScore: failed === 1 ? 0.412 : 0.933,
      conditionLineCite: failed !== 0,
      conditionConfidence: failed !== 1,
      conditionNoForwardBleed: failed !== 2,
      conditionHarness: failed !== 3,
      conditionNoNewEntity: failed !== 4,
      harnessStopReason: failed === 3 ? 'rejected_unsafe' : 'pass',
      harnessFindings:
        failed === 3
          ? [
              {
                criterion: 'safety',
                target: '본문 1문장',
                reason: '다음 회차 전개가 섞여 있다',
                evidence_line: 21,
              },
            ]
          : [],
    })
  })
}

/** 순번이 곧 동률 정렬 키라 말뭉치를 만들 때마다 0에서 다시 센다 — 대역 후보 id가 고정된다. */
function createCandidates(): MockCandidate[] {
  sequence = 0
  return [...createNotableCandidates(), ...createFillerCandidates()]
}

const states = new Map<number, MockCandidate[]>()

function stateOf(animeId: number): MockCandidate[] {
  const found = states.get(animeId)
  if (found) return found
  const created = animeId === ENRICHMENT_ANIME_ID ? createCandidates() : []
  states.set(animeId, created)
  return created
}

/** 테스트 간 격리 — 쓰기가 목 상태를 실제로 고치므로 파일마다 초기 상태에서 시작해야 한다. */
export function resetEnrichmentMocks(): void {
  states.clear()
}

interface ListQuery {
  episodeFrom: number | null
  episodeTo: number | null
  blockType: string | null
  failedCondition: string | null
  page: number
  size: number
}

/** 생략은 `null`, 형식 위반은 `undefined` — 정수 1 이상만 통과한다. */
function parsePositiveInt(value: string | null): number | null | undefined {
  if (value === null) return null
  if (!/^\d+$/.test(value)) return undefined
  const parsed = Number(value)
  return parsed >= 1 ? parsed : undefined
}

function parseListQuery(request: Request): ListQuery | Response {
  const search = new URL(request.url).searchParams
  const episodeFrom = parsePositiveInt(search.get('episodeFrom'))
  const episodeTo = parsePositiveInt(search.get('episodeTo'))
  const page = parsePositiveInt(search.get('page'))
  const size = parsePositiveInt(search.get('size'))
  const blockType = search.get('blockType')?.trim() ?? null
  const failedCondition = search.get('failedCondition')

  if (episodeFrom === undefined || episodeTo === undefined) {
    return problem(400, 'invalid-query', 'episode bounds must be positive')
  }
  if (episodeFrom !== null && episodeTo !== null && episodeFrom > episodeTo) {
    return problem(
      400,
      'invalid-query',
      'episodeFrom must not exceed episodeTo',
    )
  }
  if (page === undefined || size === undefined) {
    return problem(400, 'invalid-query', 'page and size must be positive')
  }
  if (
    failedCondition !== null &&
    !(failedCondition in FAILED_CONDITION_COLUMNS)
  ) {
    return problem(
      400,
      'invalid-query',
      `unknown condition: ${failedCondition}`,
    )
  }
  return {
    episodeFrom,
    episodeTo,
    blockType: blockType === '' ? null : blockType,
    failedCondition,
    page: page ?? 1,
    // 상한 초과는 거부가 아니라 접기다 — 접힌 실효값이 응답의 쪽 크기로 나간다.
    size: Math.min(size ?? ENRICHMENT_PAGE_SIZE, ENRICHMENT_MAX_PAGE_SIZE),
  }
}

/** 서버 정렬의 미러 — 회차 오름차순, 동률은 `candidateId` 오름차순(ARCH §5). */
function byEpisode(left: MockCandidate, right: MockCandidate) {
  if (left.episodeN !== right.episodeN) return left.episodeN - right.episodeN
  return left.candidateId < right.candidateId ? -1 : 1
}

function narrow(rows: MockCandidate[], query: ListQuery) {
  const column =
    query.failedCondition === null
      ? null
      : FAILED_CONDITION_COLUMNS[query.failedCondition]
  return rows
    .filter(
      (row) => query.episodeFrom === null || row.episodeN >= query.episodeFrom,
    )
    .filter(
      (row) => query.episodeTo === null || row.episodeN <= query.episodeTo,
    )
    .filter(
      (row) => query.blockType === null || row.blockType === query.blockType,
    )
    .filter((row) => column === null || row[column] === false)
    .sort(byEpisode)
}

/** 목 전용 칸은 응답에서 뺀다 — 계약에 없는 칸이 화면에 새면 목이 계약 예시 노릇을 못 한다. */
function toWire({ isConsumed, ...row }: MockCandidate): EnrichmentCandidate {
  void isConsumed
  return row
}

function findCandidate(animeId: number, id: string) {
  return stateOf(animeId).find((row) => row.candidateId === id)
}

/** 대역용 후보 두 건은 계약 호출 자체가 실패한다 — 적재·회수가 같은 갈래로 끝난다. */
function contractFailure(id: string) {
  if (id === CONTRACT_REJECTED_CANDIDATE_ID) {
    return problem(409, 'contract-rejected', 'contract rejected the command')
  }
  if (id === UPSTREAM_UNAVAILABLE_CANDIDATE_ID) {
    return problem(503, 'upstream-unavailable', 'contract is unreachable')
  }
  return null
}

export const enrichmentHandlers: RequestHandler[] = [
  http.get(
    '*/v1/anime/:animeId/enrichment-candidates',
    ({ params, request }) => {
      const query = parseListQuery(request)
      if (query instanceof Response) return query

      const rows = narrow(stateOf(Number(params.animeId)), query)
      const start = (query.page - 1) * query.size
      return HttpResponse.json({
        items: rows.slice(start, start + query.size).map(toWire),
        page: query.page,
        size: query.size,
        totalCount: rows.length,
      })
    },
  ),

  http.post(
    '*/v1/anime/:animeId/enrichment-candidates/:candidateId/decisions',
    async ({ params, request }) => {
      const id = String(params.candidateId)
      const body = (await request.json().catch(() => null)) as {
        decision?: unknown
        reason?: unknown
      } | null
      const decision = body?.decision
      if (decision !== 'promote' && decision !== 'reject') {
        return problem(
          400,
          'invalid-request',
          'decision must be promote|reject',
        )
      }
      const reason = typeof body?.reason === 'string' ? body.reason.trim() : ''
      // 반려만 관문이다 — 승격은 비어도 막지 않는다(SD-3·SD-8).
      if (decision === 'reject' && reason === '') {
        return problem(400, 'invalid-request', 'reason is required to reject')
      }

      const target = findCandidate(Number(params.animeId), id)
      if (!target) {
        return problem(
          404,
          'not-found',
          'candidate is not in the waiting queue',
        )
      }
      const failure = contractFailure(id)
      if (failure) return failure
      if (target.decision !== 'none') {
        return problem(
          409,
          'decision-pending',
          'an open decision already exists',
        )
      }

      target.decision = decision
      return new HttpResponse(null, { status: 200 })
    },
  ),

  http.delete(
    '*/v1/anime/:animeId/enrichment-candidates/:candidateId/decision',
    ({ params }) => {
      const id = String(params.candidateId)
      const target = findCandidate(Number(params.animeId), id)
      // 실존 검사를 두지 않는다 — 잡히는 명령이 없으면 멱등 갈래로 200이다(ARCH §5 · §6 D-4).
      if (!target) return new HttpResponse(null, { status: 200 })

      const failure = contractFailure(id)
      if (failure) return failure
      if (target.isConsumed) {
        return problem(
          409,
          'command-consumed',
          'the command was already consumed',
        )
      }

      target.decision = 'none'
      return new HttpResponse(null, { status: 200 })
    },
  ),
]
