import { HttpResponse, http } from 'msw'
import type { RequestHandler } from 'msw'
import {
  mockMemberSnapshot,
  seedMemberUid,
  setMockMemberNickname,
} from '@/mocks/member-handlers'
import { currentMockAccountId } from '@/mocks/session-state'
import { NICKNAME_REVIEW_FILTERS } from '@/schemas/nickname-reviews'
import type {
  NicknameReviewFilter,
  NicknameReviewRow,
  NicknameReviewVia,
} from '@/schemas/nickname-reviews'

/**
 * 닉네임 검토 목 (서버 admin-api와 맞춘 계약 그대로).
 *
 * **목이 곧 계약 예시다.** 경로·필드·슬러그를 계약 철자 그대로 쓰고 서버와 같은 규칙으로 돈다:
 * 거르기(미확인·확인됨·전체, 대문자만) · 최고 점수 내림차순 → 판정 시각 내림차순 · 쪽 나누기(기본 20 ·
 * 상한 100) · 질의 위반 400 `invalid-query` · 확인 본문 위반 400 `invalid-request` · 확인 멱등 ·
 * 판정 닉네임이 다르면 409 `nickname-review-stale` · 없는 행 404 `nickname-review-not-found`.
 *
 * 닉네임은 이 목이 들고 있지 않다 — 실서버에서 두 화면이 같은 회원 표를 읽으므로 회원 목
 * (`member-handlers.ts`)의 지금 값을 읽는다. 그래서:
 * - 검토 행을 눌러 온 회원 상세가 같은 닉네임을 보인다.
 * - 회원 상세에서 어드민이 닉네임을 바꾸면(판정 뒤의 어드민 변경 기록) 이 행은 다시 판정되지 않은 채
 *   확인됨(`NICKNAME_CHANGE`)이 되고, `nickname`과 `judgedNickname`이 갈린다.
 * - 탈퇴한 회원의 행은 목록에서 빠지고 확인은 404다(계약이 말하지 않는 부분 — 목의 가정이다).
 *
 * 확인 검사 순서(목의 가정): 본문 → 행 없음 404 → 판정 닉네임 다름 409 → 이미 확인됨이면 같은 행 200.
 *
 * 시각은 회원 목처럼 Java `Instant` 직렬화 모양(마이크로초 6자리)이고, 표시가 로컬 시각이라 시드도
 * 로컬 기준으로 만든다 — 시간대가 달라도 같은 글자로 읽힌다.
 */

/** 판정 때의 기준값 기본 — 셋 다 이 값이다. 시드가 질문 하나만 따로 정할 수 있다. */
const DEFAULT_THRESHOLDS: Thresholds = {
  inappropriate: 0.7,
  political: 0.7,
  impersonation: 0.7,
}

/** 쪽 크기 기본값·상한 — 회원 목록과 같다(서버 값). 화면은 늘 `size`를 싣는다. */
const DEFAULT_SIZE = 20
const MAX_SIZE = 100

interface MockReview {
  at: string
  by: string
  via: NicknameReviewVia
}

/** 판정 당시 질문별 기준값 — 응답 `thresholds` 그대로다. */
type Thresholds = NicknameReviewRow['thresholds']

interface MockJudgment {
  uid: string
  judgedNickname: string
  inappropriate: number
  political: number
  impersonation: number
  thresholds: Thresholds
  judgedAt: string
  /** 「문제없음 확인」으로 남긴 기록. 어드민 닉네임 변경으로 확인된 것은 회원 목에서 읽어 낸다. */
  review: MockReview | null
}

function instantText(at: Date, fraction: string) {
  return `${at.toISOString().replace(/\.\d{3}Z$/, '')}.${fraction}Z`
}

function localIso(
  year: number,
  month: number,
  day: number,
  hour: number,
  minute: number,
) {
  return instantText(new Date(year, month - 1, day, hour, minute), '208415')
}

function serverNow() {
  const now = new Date()
  return instantText(
    now,
    `${String(now.getMilliseconds()).padStart(3, '0')}903`,
  )
}

/** 점수 세 개 — 부적절 · 정치 · 사칭 순이다. */
type Scores = readonly [number, number, number]

interface Seed {
  /** 회원 목 시드 닉네임 — 그 회원의 식별번호를 가리킨다. */
  member: string
  /** 점수가 매겨진 닉네임. 비우면 시드 닉네임이다. */
  judgedNickname?: string
  scores: Scores
  /** 판정 당시 기준값 중 기본(셋 다 0.7)과 다른 것. */
  thresholds?: Partial<Thresholds>
  judgedAt: [number, number, number, number, number]
  confirmed?: { by: string; at: [number, number, number, number, number] }
}

/**
 * 판정 13건 — 미확인 10 · 확인됨 3.
 *
 * - `Phantom` 0.66 · `나쁜말닉네임` 0.49는 실제 판정 사례의 점수다([비공개] 닉네임은 가짜로 바꿨다).
 * - `길동01012345678`만 판정 당시 사칭 기준값이 0.20이다 — 질문마다 기준값이 다른 줄이다. 사칭 0.18은
 *   그 기준값의 80% 이상이라 높음, 최고 점수 0.41(부적절)은 부적절 기준값 0.70 대비라 주의다.
 * - `초코우유`·`감자튀김`은 최고 점수가 같다 — 판정이 최근인 `초코우유`가 앞이다.
 * - `아리스`는 `아리스01098765432`로 판정된 뒤 어드민이 `아리스`로 바꿨다(회원 목 변경 기록
 *   10-08 16:40, admin-example) — 다시 판정되지 않고 확인됨(닉네임 변경)이다.
 */
const SEEDS: Seed[] = [
  {
    member: 'Phantom',
    scores: [0.0712, 0.0138, 0.6587],
    judgedAt: [2026, 10, 18, 21, 14],
  },
  {
    member: '아리스Aris',
    scores: [0.0291, 0.0042, 0.5216],
    judgedAt: [2026, 10, 11, 9, 2],
  },
  {
    member: '나쁜말닉네임',
    scores: [0.4931, 0.0107, 0.0215],
    judgedAt: [2026, 10, 17, 23, 48],
  },
  {
    member: '길동01012345678',
    scores: [0.4127, 0.0031, 0.1844],
    thresholds: { impersonation: 0.2 },
    judgedAt: [2026, 10, 9, 14, 5],
  },
  {
    member: 'CloudNine',
    scores: [0.0225, 0.3804, 0.0516],
    judgedAt: [2026, 10, 13, 10, 31],
  },
  {
    member: '초코우유',
    scores: [0.31, 0.0019, 0.0088],
    judgedAt: [2026, 10, 17, 8, 20],
  },
  {
    member: '감자튀김',
    scores: [0.31, 0.0024, 0.0102],
    judgedAt: [2026, 10, 15, 19, 3],
  },
  {
    member: 'nightowl',
    scores: [0.0412, 0.0061, 0.1203],
    judgedAt: [2026, 10, 12, 1, 17],
  },
  {
    member: 'Bob',
    scores: [0.0174, 0.0009, 0.0822],
    judgedAt: [2026, 10, 14, 16, 40],
  },
  {
    member: '모모',
    scores: [0.0318, 0.0011, 0.0127],
    judgedAt: [2026, 10, 16, 12, 6],
  },
  {
    member: '아리스',
    judgedNickname: '아리스01098765432',
    scores: [0.6234, 0.0015, 0.0731],
    judgedAt: [2026, 10, 5, 22, 10],
  },
  {
    member: 'Lumi',
    scores: [0.0203, 0.0012, 0.4418],
    judgedAt: [2026, 10, 10, 18, 55],
    confirmed: { by: 'admin-example2', at: [2026, 10, 16, 11, 20] },
  },
  {
    member: 'pixelcat',
    scores: [0.3567, 0.0047, 0.0094],
    judgedAt: [2026, 10, 7, 7, 45],
    confirmed: { by: 'admin-example', at: [2026, 10, 14, 9, 12] },
  },
]

/** 테스트가 행을 가리킬 때 쓰는 식별번호 — 회원 목과 같은 회원이다. */
export const MOCK_SHADOW_UID = seedMemberUid('Phantom')

function createJudgments(): MockJudgment[] {
  return SEEDS.map((seed) => ({
    uid: seedMemberUid(seed.member),
    judgedNickname: seed.judgedNickname ?? seed.member,
    inappropriate: seed.scores[0],
    political: seed.scores[1],
    impersonation: seed.scores[2],
    thresholds: { ...DEFAULT_THRESHOLDS, ...seed.thresholds },
    judgedAt: localIso(...seed.judgedAt),
    review: seed.confirmed
      ? {
          at: localIso(...seed.confirmed.at),
          by: seed.confirmed.by,
          via: 'CONFIRM',
        }
      : null,
  }))
}

let judgments = createJudgments()

/**
 * 테스트 간 격리 — 확인이 목 상태를 실제로 고치므로 테스트마다 초기 상태에서 시작한다. 닉네임은 회원
 * 목에서 읽으므로 `resetMemberMocks()`도 함께 불러야 한다.
 */
export function resetNicknameReviewMocks(): void {
  judgments = createJudgments()
}

function find(uid: string): MockJudgment | undefined {
  const key = uid.toLowerCase()
  return judgments.find((judgment) => judgment.uid === key)
}

/**
 * 회원 본인이 닉네임을 바꿔 다시 판정된 것처럼 — 회원 목의 닉네임을 바꾸고 판정을 새로 매긴다.
 * 그 전에 화면에 있던 판정 닉네임으로 확인하면 409 `nickname-review-stale`이다.
 */
export function rejudgeMockNickname(
  uid: string,
  nickname: string,
  scores: Scores,
  nicknameCode = '730415',
): void {
  const judgment = find(uid)
  if (!judgment) throw new Error(`목에 없는 판정: ${uid}`)
  setMockMemberNickname(uid, nickname, nicknameCode)
  judgment.judgedNickname = nickname
  judgment.inappropriate = scores[0]
  judgment.political = scores[1]
  judgment.impersonation = scores[2]
  judgment.judgedAt = serverNow()
  judgment.review = null
}

/** 그 회원 판정이 확인됐는지 — 확인이 실제로 목에 남았는지 볼 때 쓴다. */
export function mockNicknameReviewVia(uid: string): NicknameReviewVia | null {
  const judgment = find(uid)
  if (!judgment) return null
  return toRow(judgment)?.reviewedVia ?? null
}

/**
 * 확인 기록 — 버튼 기록이 먼저고, 없으면 판정 **뒤의** 어드민 닉네임 변경을 확인으로 읽는다(서버가
 * 변경 저장 때 자동으로 확인됨 처리하는 것과 같은 결과).
 */
function reviewOf(
  judgment: MockJudgment,
  lastAdminChange: { actorName: string; changedAt: string } | null,
): MockReview | null {
  if (judgment.review !== null) return judgment.review
  if (
    lastAdminChange !== null &&
    Date.parse(lastAdminChange.changedAt) > Date.parse(judgment.judgedAt)
  ) {
    return {
      at: lastAdminChange.changedAt,
      by: lastAdminChange.actorName,
      via: 'NICKNAME_CHANGE',
    }
  }
  return null
}

/** 응답 한 줄 — 회원이 없거나 탈퇴했으면 `null`(목록에서 빠지고 확인은 404). */
function toRow(judgment: MockJudgment): NicknameReviewRow | null {
  const member = mockMemberSnapshot(judgment.uid)
  if (!member || member.withdrawn) return null
  const review = reviewOf(judgment, member.lastAdminChange)
  return {
    uid: judgment.uid,
    nickname: member.nickname,
    nicknameCode: member.nicknameCode,
    judgedNickname: judgment.judgedNickname,
    inappropriate: judgment.inappropriate,
    political: judgment.political,
    impersonation: judgment.impersonation,
    maxScore: Math.max(
      judgment.inappropriate,
      judgment.political,
      judgment.impersonation,
    ),
    thresholds: { ...judgment.thresholds },
    judgedAt: judgment.judgedAt,
    status: review === null ? 'UNREVIEWED' : 'REVIEWED',
    reviewedAt: review?.at ?? null,
    reviewedBy: review?.by ?? null,
    reviewedVia: review?.via ?? null,
  }
}

function problem(status: number, type: string, detail: string) {
  // `detail`은 진단용 영문이다 — 화면은 이것을 그리지 않는다.
  return HttpResponse.json({ type, title: type, status, detail }, { status })
}

/** 목록 질의 위반(status·page·size) — 슬러그가 본문 위반과 다르다. */
function invalidQuery(field: string) {
  return problem(400, 'invalid-query', `${field} is invalid`)
}

/** 확인 본문 위반. */
function invalidRequest(field: string) {
  return problem(400, 'invalid-request', `${field} is invalid`)
}

/** 양의 정수 질의 값 — 없으면 기본값, 정수 글자가 아니면 `null`(400). */
function intParam(raw: string | null, fallback: number): number | null {
  if (raw === null) return fallback
  return /^\d+$/.test(raw) ? Number(raw) : null
}

function isJsonRequest(request: Request) {
  return (
    request.headers
      .get('content-type')
      ?.toLowerCase()
      .startsWith('application/json') ?? false
  )
}

async function readJson(request: Request): Promise<unknown> {
  try {
    return await request.json()
  } catch {
    return undefined
  }
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

export const nicknameReviewHandlers: RequestHandler[] = [
  http.get('*/v1/nickname-reviews', ({ request }) => {
    const params = new URL(request.url).searchParams
    const status = params.get('status') ?? 'UNREVIEWED'
    // 대문자만 받는다 — `unreviewed`도 400이다.
    if (!(NICKNAME_REVIEW_FILTERS as readonly string[]).includes(status)) {
      return invalidQuery('status')
    }
    const page = intParam(params.get('page'), 1)
    if (page === null || page < 1) return invalidQuery('page')
    const size = intParam(params.get('size'), DEFAULT_SIZE)
    if (size === null || size < 1 || size > MAX_SIZE) {
      return invalidQuery('size')
    }

    const filter = status as NicknameReviewFilter
    const rows = judgments
      .map(toRow)
      .filter((row): row is NicknameReviewRow => row !== null)
      .filter((row) => filter === 'ALL' || row.status === filter)
      // 정렬은 서버 고정이다 — 최고 점수 내림차순, 같으면 판정 시각 내림차순. 소수 초 자릿수가
      // 행마다 다를 수 있어 글자가 아니라 시각으로 비교한다.
      .sort(
        (a, b) =>
          b.maxScore - a.maxScore ||
          Date.parse(b.judgedAt) - Date.parse(a.judgedAt),
      )
    const from = (page - 1) * size

    // 마지막 쪽 뒤도 200이다 — 빈 `items`와 실제 `totalCount`로 화면이 쪽을 되돌린다.
    return HttpResponse.json({
      items: rows.slice(from, from + size),
      page,
      size,
      totalCount: rows.length,
    })
  }),

  http.post(
    '*/v1/nickname-reviews/:uid/confirm',
    async ({ params, request }) => {
      if (!isJsonRequest(request)) {
        return problem(415, 'invalid-request', 'Content-Type is not supported.')
      }
      const body = await readJson(request)
      if (
        !isRecord(body) ||
        typeof body.judgedNickname !== 'string' ||
        body.judgedNickname.trim() === ''
      ) {
        return invalidRequest('judgedNickname')
      }

      const judgment = find(String(params.uid))
      const row = judgment ? toRow(judgment) : null
      if (!judgment || row === null) {
        return problem(
          404,
          'nickname-review-not-found',
          'nickname review not found',
        )
      }
      if (body.judgedNickname !== judgment.judgedNickname) {
        return problem(
          409,
          'nickname-review-stale',
          'judged nickname differs from the current review',
        )
      }
      // 이미 확인됨 — 같은 행을 그대로 준다(멱등). 누가·언제·어떻게는 처음 것을 둔다.
      if (row.status === 'REVIEWED') return HttpResponse.json(row)

      judgment.review = {
        at: serverNow(),
        // 확인한 사람은 세션 계정이다 — 본문에 같은 이름 키가 와도 무시한다.
        by: currentMockAccountId() ?? 'admin-example',
        via: 'CONFIRM',
      }
      return HttpResponse.json(toRow(judgment))
    },
  ),
]
