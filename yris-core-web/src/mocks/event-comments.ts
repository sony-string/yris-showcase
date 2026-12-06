import { http, HttpResponse } from 'msw'
import {
  COMMENT_CONTENT_MAX_LENGTH,
  GUEST_NAME_MAX_LENGTH,
  GUEST_NAME_MIN_LENGTH,
  type EventComment,
} from '@/schemas/event-kurumi'
import { resolveMockVisitorId, visitorIdHeader } from '@/mocks/visitor'
import type { EventCommentKey } from '@/api/event-comments'

/**
 * 이벤트 공용 댓글 목 — `/v1/events/{eventKey}/comments` 계약을 이벤트마다 메모리 상태로 흉내 낸다. 규칙은 쿠루미
 * 훈수 댓글 목(`mocks/event-kurumi.ts`)과 같다: Bearer 토큰이 있으면 목 회원 한 명, 없으면 방문자 번호로 가른
 * 비회원이고, 같은 사람 30초 1개(429 `rate-limited`), 서로 다른 신고자 수가 기준에 닿으면 가린다.
 *
 * 처음 상태는 `hero-rank` 댓글 6개다 — 등급이 고루 나오게 결과 코드(총점×10)를 붙였고, 5번은 목 회원 본인 댓글이라
 * 지울 수 있다. 시각은 core-api처럼 소수 초 없이 싣는다.
 */

const RATE_LIMIT_MS = 30_000
const HIDE_THRESHOLD = 0 // [비공개] 운영 값은 공개 저장소에서 제외
const DEFAULT_LIMIT = 20
const MAX_LIMIT = 50
const EVENT_KEYS: readonly EventCommentKey[] = ['hero-rank']

const MOCK_MEMBER = { key: 'member:me', name: 'meowing', code: '184233' }

interface MockComment {
  id: number
  eventKey: EventCommentKey
  author: {
    key: string
    type: 'MEMBER' | 'GUEST'
    name: string
    code: string | null
  }
  content: string
  result: EventComment['result']
  createdAt: string
  reporters: Set<string>
  hidden: boolean
}

function toServerTime(epochMs: number): string {
  return new Date(epochMs).toISOString().replace(/\.\d{3}Z$/, 'Z')
}

const SEED: readonly [string, 'MEMBER' | 'GUEST', string, string | null][] = [
  ['원펀 지망생', 'GUEST', '반응 속도에서 다 날렸어요 ㅋㅋ', '702'],
  [
    '대머리망토',
    'GUEST',
    '필기 세일 문제 사이타마 생각하고 골랐는데 맞음',
    '884',
  ],
  ['제노스제자', 'GUEST', '스페이스바 부서질 뻔', '963'],
  ['괴인협회', 'GUEST', '불합격… 팔굽혀펴기부터 하러 갑니다', '455'],
  ['meowing', 'MEMBER', 'S급 가 보자고', '951'],
  ['C급 388위', 'GUEST', '사이타마보다 높게 나와서 기분 좋음', '738'],
]

function createState() {
  const now = Date.now()
  const comments: MockComment[] = SEED.map(
    ([name, type, content, code], index) => ({
      id: index + 1,
      eventKey: 'hero-rank',
      author:
        type === 'MEMBER'
          ? { ...MOCK_MEMBER, type }
          : { key: `visitor:seed${index}`, type, name, code: null },
      content,
      result: code === null ? null : { game: 'exam', code },
      createdAt: toServerTime(now - (SEED.length - index) * 53 * 60_000),
      reporters: new Set<string>(),
      hidden: false,
    }),
  )
  return {
    comments,
    nextId: SEED.length + 1,
    lastPostAt: new Map<string, number>(),
  }
}

let state = createState()

export function resetMockEventComments(): void {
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

function eventKeyOf(params: Record<string, unknown>): EventCommentKey | null {
  const key = params.eventKey
  return EVENT_KEYS.find((entry) => entry === key) ?? null
}

function findComment(eventKey: EventCommentKey, id: number) {
  return state.comments.find(
    (comment) => comment.eventKey === eventKey && comment.id === id,
  )
}

function requester(request: Request) {
  if (isAuthenticated(request))
    return { key: MOCK_MEMBER.key, isMember: true, headers: undefined }
  const visitorId = resolveMockVisitorId(request)
  return {
    key: `visitor:${visitorId}`,
    isMember: false,
    headers: visitorIdHeader(visitorId),
  }
}

/** 결과 읽기 — 없으면 null, 모양이 어긋나면 undefined(400). */
function readResult(value: unknown): EventComment['result'] | undefined {
  if (value === undefined || value === null) return null
  if (typeof value !== 'object') return undefined
  const { game, code } = value as Record<string, unknown>
  const isValid =
    typeof game === 'string' &&
    /^[a-z][a-z0-9-]{0,15}$/.test(game) &&
    typeof code === 'string' &&
    /^[A-Za-z0-9.-]{1,64}$/.test(code)
  return isValid ? { game, code } : undefined
}

const PATH = '*/v1/events/:eventKey/comments'

export const eventCommentHandlers = [
  http.get(PATH, ({ request, params }) => {
    const eventKey = eventKeyOf(params)
    if (eventKey === null) return undefined
    const url = new URL(request.url)
    const rawCursor = url.searchParams.get('cursor') ?? ''
    const cursor = rawCursor === '' ? Infinity : Number(rawCursor)
    const limit = Number(url.searchParams.get('limit') ?? DEFAULT_LIMIT)
    if (!Number.isInteger(limit) || limit < 1 || limit > MAX_LIMIT) {
      return problem(400, 'invalid-request')
    }
    const viewerKey = isAuthenticated(request) ? MOCK_MEMBER.key : null
    const newestFirst = state.comments
      .filter(
        (comment) =>
          comment.eventKey === eventKey &&
          !comment.hidden &&
          comment.id < cursor,
      )
      .sort((a, b) => b.id - a.id)
    const picked = newestFirst.slice(0, limit)
    return HttpResponse.json({
      items: picked.map((comment) => toItem(comment, viewerKey)),
      nextCursor:
        newestFirst.length > limit
          ? String(picked[picked.length - 1].id)
          : null,
    })
  }),
  http.post(PATH, async ({ request, params }) => {
    const eventKey = eventKeyOf(params)
    if (eventKey === null) return undefined
    let body: Record<string, unknown> = {}
    try {
      const parsed: unknown = await request.json()
      if (typeof parsed === 'object' && parsed !== null)
        body = parsed as Record<string, unknown>
    } catch {
      body = {}
    }
    const who = requester(request)
    const content = typeof body.content === 'string' ? body.content.trim() : ''
    const guestName =
      typeof body.guestName === 'string' ? body.guestName.trim() : ''
    const result = readResult(body.result)
    const isValid =
      content.length >= 1 &&
      content.length <= COMMENT_CONTENT_MAX_LENGTH &&
      (who.isMember ||
        (guestName.length >= GUEST_NAME_MIN_LENGTH &&
          guestName.length <= GUEST_NAME_MAX_LENGTH)) &&
      result !== undefined
    if (!isValid) return problem(400, 'invalid-request')
    const now = Date.now()
    const last = state.lastPostAt.get(`${eventKey}:${who.key}`)
    if (last !== undefined && now - last < RATE_LIMIT_MS)
      return problem(429, 'rate-limited')
    state.lastPostAt.set(`${eventKey}:${who.key}`, now)
    const comment: MockComment = {
      id: state.nextId,
      eventKey,
      author: who.isMember
        ? { ...MOCK_MEMBER, type: 'MEMBER' }
        : { key: who.key, type: 'GUEST', name: guestName, code: null },
      content,
      result,
      createdAt: toServerTime(now),
      reporters: new Set(),
      hidden: false,
    }
    state.nextId += 1
    state.comments.push(comment)
    return HttpResponse.json(toItem(comment, who.isMember ? who.key : null), {
      headers: who.headers,
    })
  }),
  http.delete(`${PATH}/:id`, ({ request, params }) => {
    const eventKey = eventKeyOf(params)
    if (eventKey === null) return undefined
    if (!isAuthenticated(request)) return problem(401, 'unauthenticated')
    const comment = findComment(eventKey, Number(params.id))
    if (comment === undefined || comment.hidden)
      return problem(404, 'event-comment-not-found')
    if (comment.author.key !== MOCK_MEMBER.key)
      return problem(403, 'event-comment-forbidden')
    state.comments = state.comments.filter((entry) => entry !== comment)
    return HttpResponse.json({ id: comment.id })
  }),
  http.post(`${PATH}/:id/reports`, ({ request, params }) => {
    const eventKey = eventKeyOf(params)
    if (eventKey === null) return undefined
    const comment = findComment(eventKey, Number(params.id))
    if (comment === undefined) return problem(404, 'event-comment-not-found')
    const who = requester(request)
    comment.reporters.add(who.key)
    if (comment.reporters.size >= HIDE_THRESHOLD) comment.hidden = true
    return HttpResponse.json(
      { hidden: comment.hidden },
      { headers: who.headers },
    )
  }),
]
