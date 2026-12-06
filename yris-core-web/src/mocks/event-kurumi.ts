import { http, HttpResponse } from 'msw'
import {
  COMMENT_CONTENT_MAX_LENGTH,
  GUEST_NAME_MAX_LENGTH,
  GUEST_NAME_MIN_LENGTH,
  type EventComment,
  type KurumiMarket,
} from '@/schemas/event-kurumi'
import { resolveMockVisitorId, visitorIdHeader } from '@/mocks/visitor'

/**
 * 쿠루미 이벤트 훈수 댓글 목 — 계약(`temp/urgent-1028/s6/contract.md`)을 메모리 상태로 흉내 낸다.
 *
 * Bearer 토큰이 있으면 목 회원 한 명(`meowing#184233` — 목 프로필 기본값)이고, 없으면 방문자 번호로
 * 가른 비회원이다(번호가 없으면 새로 정해 응답 헤더로 싣는다 — 번호 없음 400은 없다).
 *
 * 처음 상태는 댓글 25개다. 10번은 탈퇴한 회원의 댓글이라 목록에서 빠진다 — core-api처럼 `limit`개를 고른
 * 뒤 빼므로 첫 쪽은 19개인데도 다음 쪽(`nextCursor`)이 있다. 24번 댓글은 이미 다른 두 사람이 신고해
 * 두었다. 게임 결과는 FX 게임 · 성향 테스트 · 없음이 번호 순으로 돌아가며 붙는다
 * (25번 FX 게임 개부자, 24번 성향 테스트, 23번 목 회원 본인 댓글은 결과 없음).
 *
 * 같은 사람 30초 1개(429 `rate-limited`)는 검증을 통과한 쓰기에만 센다. 테스트는 같은 사람이 두 번 쓰면
 * 그 제한을 그대로 만난다. 시각은 core-api처럼 소수 초 없이 싣는다.
 */

const RATE_LIMIT_MS = 30_000
const HIDE_THRESHOLD = 0 // [비공개] 운영 값은 공개 저장소에서 제외
const DEFAULT_LIMIT = 20
const MAX_LIMIT = 50

/** 목 회원 — 토큰이 있으면 늘 이 사람이다. */
const MOCK_MEMBER = { key: 'member:me', name: 'meowing', code: '184233' }

interface MockAuthor {
  /** 쓴 사람 열쇠 — 회원 `member:<id>`, 비회원 `visitor:<번호>`. */
  key: string
  type: 'MEMBER' | 'GUEST'
  name: string
  code: string | null
}

interface MockComment {
  id: number
  author: MockAuthor
  content: string
  result: EventComment['result']
  createdAt: string
  reporters: Set<string>
  hidden: boolean
  /** 쓴 회원이 탈퇴했다 — 목록에서 빠진다. */
  isAuthorWithdrawn: boolean
}

interface MockEventKurumiState {
  comments: MockComment[]
  nextId: number
  lastPostAt: Map<string, number>
}

/** core-api 시각 형식 — UTC, 소수 초 없음. */
function toServerTime(epochMs: number): string {
  return new Date(epochMs).toISOString().replace(/\.\d{3}Z$/, 'Z')
}

const SEED_AUTHORS: MockAuthor[] = [
  { key: 'member:11', type: 'MEMBER', name: '개미왕', code: '031207' },
  { key: 'visitor:a', type: 'GUEST', name: '지나가던개미', code: null },
  { key: 'member:12', type: 'MEMBER', name: '존버의신', code: '552910' },
  { key: 'visitor:b', type: 'GUEST', name: '주린이', code: null },
  { key: 'member:13', type: 'MEMBER', name: '차트장인', code: '108844' },
]

const SEED_CONTENTS = [
  '손절은 빠를수록 좋아요',
  '쿠루미는 장기 보유가 답입니다',
  '오늘도 떡상 기원합니다',
  '분할 매수 잊지 마세요!',
  '물타기 하다가 바다 됐어요\n그래도 존버합니다',
  '목표가 너무 낮은 거 아닌가요',
  '이번 분기 실적 기대해 봅니다',
  '단타는 정신 건강에 해로워요',
  '쿠루미 굿즈 풀매수 완료',
  '차트 보니까 바닥 찍은 듯',
]

/** 25번이 맨 앞(`index % 3 === 0`)이다 — 최신 댓글이 FX 게임 결과를 단다. */
const SEED_RESULTS: EventComment['result'][] = [
  { game: 'TRADE', code: 'r.1000.172.21040000.nfpGod' },
  { game: 'QUIZ', code: 'mochiko' },
  null,
]

/** 서버와 같은 결과 형식 검사 — 게임은 둘 중 하나, 코드는 영문·숫자·점 1~64자. 뜻은 읽지 않는다. */
const RESULT_CODE_PATTERN = /^[A-Za-z0-9.]{1,64}$/

/** 쓰기 본문의 결과 — 없으면 null, 형식이 어긋나면 undefined(400). */
function readResult(value: unknown): EventComment['result'] | undefined {
  if (value === undefined || value === null) return null
  if (typeof value !== 'object') return undefined
  const { game, code } = value as Record<string, unknown>
  const isValid =
    (game === 'TRADE' || game === 'QUIZ') &&
    typeof code === 'string' &&
    RESULT_CODE_PATTERN.test(code)
  return isValid ? { game, code } : undefined
}

let state: MockEventKurumiState = createState()

function createState(): MockEventKurumiState {
  const now = Date.now()
  const comments: MockComment[] = Array.from({ length: 25 }, (_, index) => {
    const id = index + 1
    // 23번은 목 회원 본인의 댓글이다 — 로그인하면 바로 지울 수 있다.
    const author =
      id === 23
        ? { ...MOCK_MEMBER, type: 'MEMBER' as const }
        : SEED_AUTHORS[index % SEED_AUTHORS.length]
    return {
      id,
      author,
      content: SEED_CONTENTS[index % SEED_CONTENTS.length],
      result: SEED_RESULTS[(25 - id) % SEED_RESULTS.length],
      createdAt: toServerTime(now - (26 - id) * 47 * 60_000),
      reporters: new Set(id === 24 ? ['member:91', 'visitor:z'] : []),
      hidden: false,
      isAuthorWithdrawn: id === 10,
    }
  })
  return { comments, nextId: 26, lastPostAt: new Map() }
}

export function resetMockEventKurumi(): void {
  state = createState()
}

function problem(status: number, type: string) {
  return HttpResponse.json(
    { type, title: type, status, detail: `mock: ${type}`, instance: '/mock' },
    { status, headers: { 'Content-Type': 'application/problem+json' } },
  )
}

function isAuthenticated(request: Request): boolean {
  return request.headers.get('Authorization')?.startsWith('Bearer ') === true
}

function toItem(comment: MockComment, viewerKey: string | null): EventComment {
  return {
    id: comment.id,
    authorType: comment.author.type,
    authorName: comment.author.name,
    authorCode: comment.author.code,
    content: comment.content,
    createdAt: comment.createdAt,
    mine: comment.author.type === 'MEMBER' && comment.author.key === viewerKey,
    result: comment.result,
  }
}

/** 지금 있는 댓글 — 탈퇴 회원 댓글은 없는 것과 같다. 가린 댓글은 있다(신고는 받고, 지우기는 404). */
function findComment(id: number): MockComment | undefined {
  return state.comments.find(
    (comment) => comment.id === id && !comment.isAuthorWithdrawn,
  )
}

/** `cursor`·`limit` 읽기 — 빈 `cursor`는 첫 쪽이고, 숫자가 아니거나 범위 밖이면 null(400). */
function readPage(url: URL): { cursor: number; limit: number } | null {
  const rawCursor = url.searchParams.get('cursor') ?? ''
  const rawLimit = url.searchParams.get('limit')
  const cursor = rawCursor === '' ? Infinity : Number(rawCursor)
  const limit = rawLimit === null ? DEFAULT_LIMIT : Number(rawLimit)
  const isCursorValid =
    cursor === Infinity || (Number.isInteger(cursor) && cursor > 0)
  const isLimitValid =
    Number.isInteger(limit) && limit >= 1 && limit <= MAX_LIMIT
  return isCursorValid && isLimitValid ? { cursor, limit } : null
}

/** 요청한 사람 — 회원이면 목 회원, 아니면 방문자 번호(없으면 새로 정해 응답 헤더로 싣는다). */
function requester(request: Request): {
  key: string
  isMember: boolean
  headers?: Record<string, string>
} {
  if (isAuthenticated(request)) return { key: MOCK_MEMBER.key, isMember: true }
  const visitorId = resolveMockVisitorId(request)
  return {
    key: `visitor:${visitorId}`,
    isMember: false,
    headers: visitorIdHeader(visitorId),
  }
}

async function readJson(request: Request): Promise<Record<string, unknown>> {
  try {
    const body: unknown = await request.json()
    return typeof body === 'object' && body !== null
      ? (body as Record<string, unknown>)
      : {}
  } catch {
    return {}
  }
}

/**
 * 「오늘의 시장」 목 — 계약 예시 값 그대로다(코스피 크게 하락 · 코스닥 소폭 상승 · 장중 · 한국 시각 14:20).
 * 오르는 장·실패는 테스트가 `server.use()`로 덮는다.
 */
export const MOCK_KURUMI_MARKET: KurumiMarket = {
  indices: [
    { code: 'KOSPI', value: 2580.12, change: -47.3, changeRate: -1.8 },
    { code: 'KOSDAQ', value: 742.55, change: 3.1, changeRate: 0.42 },
  ],
  marketStatus: 'OPEN',
  asOf: '2026-10-29T05:20:00Z',
}

export const eventKurumiHandlers = [
  http.get('*/v1/events/kurumi/market', () =>
    HttpResponse.json(MOCK_KURUMI_MARKET),
  ),
  http.get('*/v1/events/kurumi/comments', ({ request }) => {
    const page = readPage(new URL(request.url))
    if (page === null) return problem(400, 'invalid-request')
    const viewerKey = isAuthenticated(request) ? MOCK_MEMBER.key : null
    const newestFirst = state.comments
      .filter((comment) => !comment.hidden && comment.id < page.cursor)
      .sort((a, b) => b.id - a.id)
    // `limit`개를 고른 뒤 탈퇴 회원 댓글을 뺀다 — 쪽이 짧아도 다음 쪽이 있을 수 있다.
    const picked = newestFirst.slice(0, page.limit)
    const hasMore = newestFirst.length > page.limit
    return HttpResponse.json({
      items: picked
        .filter((comment) => !comment.isAuthorWithdrawn)
        .map((comment) => toItem(comment, viewerKey)),
      nextCursor: hasMore ? String(picked[picked.length - 1].id) : null,
    })
  }),

  http.post('*/v1/events/kurumi/comments', async ({ request }) => {
    const body = await readJson(request)
    const who = requester(request)
    const content = typeof body.content === 'string' ? body.content.trim() : ''
    const guestName =
      typeof body.guestName === 'string' ? body.guestName.trim() : ''
    const isContentValid =
      content.length >= 1 && content.length <= COMMENT_CONTENT_MAX_LENGTH
    const isGuestNameValid =
      who.isMember ||
      (guestName.length >= GUEST_NAME_MIN_LENGTH &&
        guestName.length <= GUEST_NAME_MAX_LENGTH)
    const result = readResult(body.result)
    if (!isContentValid || !isGuestNameValid || result === undefined) {
      return problem(400, 'invalid-request')
    }
    const now = Date.now()
    const last = state.lastPostAt.get(who.key)
    if (last !== undefined && now - last < RATE_LIMIT_MS) {
      return problem(429, 'rate-limited')
    }
    state.lastPostAt.set(who.key, now)
    const comment: MockComment = {
      id: state.nextId,
      author: who.isMember
        ? { ...MOCK_MEMBER, type: 'MEMBER' }
        : { key: who.key, type: 'GUEST', name: guestName, code: null },
      content,
      result,
      createdAt: toServerTime(now),
      reporters: new Set(),
      hidden: false,
      isAuthorWithdrawn: false,
    }
    state.nextId += 1
    state.comments.push(comment)
    return HttpResponse.json(toItem(comment, who.isMember ? who.key : null), {
      headers: who.headers,
    })
  }),

  http.delete('*/v1/events/kurumi/comments/:id', ({ request, params }) => {
    if (!isAuthenticated(request)) return problem(401, 'unauthenticated')
    const comment = findComment(Number(params.id))
    if (comment === undefined || comment.hidden) {
      return problem(404, 'event-comment-not-found')
    }
    if (comment.author.key !== MOCK_MEMBER.key) {
      return problem(403, 'event-comment-forbidden')
    }
    state.comments = state.comments.filter((entry) => entry !== comment)
    return HttpResponse.json({ id: comment.id })
  }),

  http.post(
    '*/v1/events/kurumi/comments/:id/reports',
    ({ request, params }) => {
      const comment = findComment(Number(params.id))
      if (comment === undefined) return problem(404, 'event-comment-not-found')
      const who = requester(request)
      // 이미 가린 댓글은 아무것도 바꾸지 않고 가림 상태만 돌려준다.
      if (!comment.hidden) {
        comment.reporters.add(who.key)
        comment.hidden = comment.reporters.size >= HIDE_THRESHOLD
      }
      return HttpResponse.json(
        { hidden: comment.hidden },
        { headers: who.headers },
      )
    },
  ),
]
