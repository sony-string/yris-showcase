import { HttpResponse, http } from 'msw'
import type { RequestHandler } from 'msw'
import type {
  TierBoard,
  TierChatReportGroup,
  TierChatReportResolution,
  TierComment,
  TierItem,
  TierReportGroup,
  TierReportReason,
} from '@/schemas/tier-list'

/**
 * 온라인 애니 티어표 어드민 목 — 작품 풀 8 · 티어표 5 · 댓글 9 · 처리 대기 댓글 신고 3묶음(시안 AdminTier·
 * AdminComments·AdminReports의 값) · 채팅 신고 3묶음(처리 대기 2 · 처리 끝 1, 메시지는 복사본뿐이다). 거르기·검색·쪽 나누기·순서 집합 검사·제목 규칙은 서버 규칙대로 목이
 * 끝낸다(ARCH-FDH-392 §5 「REST — admin-api」). 신고는 댓글에 붙어 있어 댓글 삭제와 신고 처리가 서로의 목록에
 * 그대로 보이고, 티어표 제목을 바꾸면 그 티어표 댓글의 티어표 이름도 바뀐다.
 */

type MockItem = Omit<TierItem, 'status'> & {
  status: TierItem['status'] | 'DELETED'
}

interface MockReport {
  reason: TierReportReason
  reasonText: string | null
  reportedAt: string
  status: 'PENDING' | 'RESOLVED'
}

type MockComment = Omit<TierComment, 'reportCount'> & {
  reports: MockReport[]
}

type MockChatMessage = Pick<
  TierChatReportGroup,
  'messageId' | 'boardId' | 'boardTitle' | 'authorName' | 'body' | 'sentAt'
> & {
  reports: MockReport[]
  resolution: TierChatReportResolution | null
}

/** 목 포스터 — 2:3 판에 색 한 장(인라인 SVG라 dev 서버에서도 깨진 그림이 안 뜬다). */
function mockPoster(fill: string) {
  return `data:image/svg+xml;utf8,${encodeURIComponent(
    `<svg xmlns="http://www.w3.org/2000/svg" width="120" height="180"><rect width="120" height="180" fill="${fill}"/></svg>`,
  )}`
}

function isoMinutesAgo(minutes: number) {
  return new Date(Date.now() - minutes * 60_000).toISOString()
}

function item(
  id: number,
  title: string,
  fill: string | null,
  anime: [number, string] | null,
  status: TierItem['status'] = 'ACTIVE',
): MockItem {
  return {
    id,
    title,
    posterUrl: fill === null ? null : mockPoster(fill),
    animeId: anime?.[0] ?? null,
    animeTitle: anime?.[1] ?? null,
    status,
  }
}

function initialItems(): MockItem[] {
  return [
    item(1, '장송의 프리렌', '#3f4a5c', null),
    item(2, '약사의 혼잣말 2기', '#5b4a3f', null),
    item(3, '던전밥', '#3f5c4e', null),
    item(4, '주술회전 3기', '#5c3f52', [12, '주술회전']),
    item(5, '봇치 더 록!', null, [55, '봇치 더 록!']),
    item(6, '스파이 패밀리 3기', '#3f565c', [23, '스파이 패밀리']),
    item(7, '진격의 거인 완결편', '#5c533f', [61, '진격의 거인'], 'ARCHIVED'),
    item(8, '체인소 맨 레제편', '#46523b', null, 'ARCHIVED'),
  ]
}

const AUTUMN = {
  boardId: 't_0192f1a0c3b47d2e8f10a9b8c7d6e5f4',
  boardTitle: '2026 가을 신작 내 맘대로 티어',
}
const ART = {
  boardId: 't_0192f1a0c3b47d2e8f10a9b8c7d6e5f5',
  boardTitle: '작화 원툴 티어 (스토리 무시)',
}
const OPENING = {
  boardId: 't_0192f1a0c3b47d2e8f10a9b8c7d6e5f6',
  boardTitle: '오프닝 곡 기준 티어',
}
const LIFE = {
  boardId: 't_0192f1a0c3b47d2e8f10a9b8c7d6e5f7',
  boardTitle: '반박 시 니 말이 맞음 — 인생 애니 티어',
}
const BINGE = {
  boardId: 't_0192f1a0c3b47d2e8f10a9b8c7d6e5f8',
  boardTitle: '정주행 난이도 티어',
}

/** 티어표 다섯 — 최신순(만든 지 오래되지 않은 것이 앞). 댓글 수는 읽을 때 댓글에서 센다. */
function initialBoards(): Omit<TierBoard, 'commentCount'>[] {
  return [AUTUMN, ART, OPENING, LIFE, BINGE].map((board, index) => ({
    boardId: board.boardId,
    title: board.boardTitle,
    createdAt: isoMinutesAgo(60 * 24 * (index + 1)),
  }))
}

function reports(
  count: number,
  reason: TierReportReason,
  minutesAgo: number,
  status: MockReport['status'] = 'PENDING',
): MockReport[] {
  return Array.from({ length: count }, (_, index) => ({
    reason,
    reasonText: null,
    reportedAt: isoMinutesAgo(minutesAgo + index),
    status,
  }))
}

function comment(
  id: number,
  board: { boardId: string; boardTitle: string },
  author: [string, boolean],
  body: string,
  minutesAgo: number,
  options: {
    parentId?: number
    deleted?: boolean
    reports?: MockReport[]
  } = {},
): MockComment {
  return {
    id,
    ...board,
    parentId: options.parentId ?? null,
    authorName: author[0],
    member: author[1],
    body,
    deleted: options.deleted ?? false,
    createdAt: isoMinutesAgo(minutesAgo),
    reports: options.reports ?? [],
  }
}

function initialComments(): MockComment[] {
  return [
    comment(909, AUTUMN, ['ㅇㅇ', false], '던전밥 S 맞음 반박 안 받음', 0, {
      parentId: 907,
    }),
    comment(
      908,
      AUTUMN,
      ['애니고인물', true],
      '프리렌 S는 인정인데 던전밥이 S는 좀...',
      0,
    ),
    comment(
      907,
      AUTUMN,
      ['ㅇㅇ', false],
      'D줄 비어 있는 거 실화냐 누가 좀 채워 봐',
      2,
      {
        reports: [
          ...reports(3, 'ABUSE', 1),
          {
            reason: 'OTHER',
            reasonText: '티어표 주인 저격 같아요',
            reportedAt: isoMinutesAgo(4),
            status: 'PENDING',
          },
        ],
      },
    ),
    comment(
      906,
      ART,
      ['무료시청', false],
      '[광고] 애니 무료로 보는 곳 여기',
      3,
      {
        reports: reports(2, 'ADVERTISING', 2),
      },
    ),
    comment(905, AUTUMN, ['졸린 펭귄', true], '그래서 내가 B로 올림', 4, {
      parentId: 908,
    }),
    comment(904, AUTUMN, ['ㅇㅇ', false], '이건 좀 아니지 않냐', 6, {
      deleted: true,
      reports: reports(1, 'ABUSE', 5, 'RESOLVED'),
    }),
    comment(
      903,
      OPENING,
      ['아이돌덕후', true],
      '오프닝 곡이면 최애의 아이가 S지',
      9,
    ),
    comment(
      902,
      LIFE,
      ['막말러', false],
      '이 티어 만든 사람 수준 알 만하다',
      12,
      {
        deleted: true,
        reports: reports(6, 'ABUSE', 10, 'RESOLVED'),
      },
    ),
    comment(
      901,
      BINGE,
      ['애니고인물', true],
      '이거 마지막에 주인공 죽는 거 알고 보면 더 재밌음',
      25,
      {
        reports: reports(1, 'SPOILER', 20),
      },
    ),
  ]
}

let items = initialItems()
let boards = initialBoards()
let comments = initialComments()
let nextItemId = 100
function initialChatMessages(): MockChatMessage[] {
  return [
    {
      ...AUTUMN,
      messageId: '0192f3a0-0000-7000-8000-000000000001',
      authorName: '졸린 펭귄',
      body: '이 티어표 만든 사람 제정신이냐?',
      sentAt: isoMinutesAgo(9),
      resolution: null,
      reports: [
        ...reports(2, 'ABUSE', 2),
        {
          reason: 'OTHER',
          reasonText: '시비를 걸어요',
          reportedAt: isoMinutesAgo(5),
          status: 'PENDING',
        },
      ],
    },
    {
      ...ART,
      messageId: '0192f3a0-0000-7000-8000-000000000002',
      authorName: null,
      body: '신작 무료로 보는 곳 여기요 www.example.com/free',
      sentAt: isoMinutesAgo(40),
      resolution: null,
      reports: reports(1, 'ADVERTISING', 30),
    },
    {
      ...OPENING,
      messageId: '0192f3a0-0000-7000-8000-000000000003',
      authorName: '익명 고양이',
      body: '마지막 화에서 주인공이 죽어요',
      sentAt: isoMinutesAgo(600),
      resolution: 'CONFIRMED',
      reports: reports(2, 'SPOILER', 500, 'RESOLVED'),
    },
  ]
}

let chatMessages = initialChatMessages()

/** 간편 변경 번호 — 서버 시퀀스처럼 같은 제목 수를 세지 않고 하나씩 오른다. */
let nextDefaultTitle = 1

export function resetTierListMocks(): void {
  items = initialItems()
  boards = initialBoards()
  comments = initialComments()
  chatMessages = initialChatMessages()
  nextItemId = 100
  nextDefaultTitle = 1
}

function problem(status: number, type: string, detail: string) {
  return HttpResponse.json({ type, title: type, status, detail }, { status })
}

/** `page`는 1부터, `size`는 기본 20 · 최대 200(같이보기 목록과 같은 규칙). */
function readPage(url: URL): { page: number; size: number } | null {
  const page = Number(url.searchParams.get('page') ?? '1')
  const size = Number(url.searchParams.get('size') ?? '20')
  const isValid =
    Number.isInteger(page) &&
    page >= 1 &&
    Number.isInteger(size) &&
    size >= 1 &&
    size <= 200
  return isValid ? { page, size } : null
}

function slice<T>(rows: T[], { page, size }: { page: number; size: number }) {
  return rows.slice((page - 1) * size, page * size)
}

function includes(value: string | null, needle: string) {
  return value !== null && value.toLowerCase().includes(needle.toLowerCase())
}

function liveItems() {
  return items.filter((row) => row.status !== 'DELETED')
}

function findLiveItem(id: unknown) {
  return liveItems().find((row) => row.id === Number(id))
}

function readTitle(value: unknown, max = 100): string | null {
  if (typeof value !== 'string') return null
  const title = value.trim()
  // 서버처럼 코드 포인트로 센다.
  const length = [...title].length
  return length >= 1 && length <= max ? title : null
}

function toBoard(row: Omit<TierBoard, 'commentCount'>): TierBoard {
  return {
    ...row,
    commentCount: comments.filter(
      (comment) => comment.boardId === row.boardId && !comment.deleted,
    ).length,
  }
}

/** 제목 바꾸기 — 그 티어표 댓글의 티어표 이름도 따라 바뀐다(서버는 읽을 때 묶는다). */
function renameBoard(boardId: string, title: string): TierBoard {
  boards = boards.map((row) =>
    row.boardId === boardId ? { ...row, title } : row,
  )
  comments = comments.map((row) =>
    row.boardId === boardId ? { ...row, boardTitle: title } : row,
  )
  return toBoard(boards.find((row) => row.boardId === boardId) ?? boards[0])
}

function toComment({
  reports: commentReports,
  ...row
}: MockComment): TierComment {
  return { ...row, reportCount: commentReports.length }
}

/** 고른 상태의 신고 요약 — 댓글·채팅 묶음이 같이 쓴다. */
function summarize(rows: MockReport[], status: MockReport['status']) {
  const picked = rows.filter((report) => report.status === status)
  const reasonCounts: TierReportGroup['reasonCounts'] = {}
  for (const report of picked) {
    reasonCounts[report.reason] = (reasonCounts[report.reason] ?? 0) + 1
  }
  return {
    reportCount: picked.length,
    reasonCounts,
    otherReasons: picked.flatMap((report) =>
      report.reason === 'OTHER' && report.reasonText !== null
        ? [report.reasonText]
        : [],
    ),
    lastReportedAt: picked
      .map((report) => report.reportedAt)
      .reduce((latest, at) => (at > latest ? at : latest)),
  }
}

function toGroup(
  row: MockComment,
  status: MockReport['status'],
): TierReportGroup {
  return {
    commentId: row.id,
    boardId: row.boardId,
    boardTitle: row.boardTitle,
    authorName: row.authorName,
    member: row.member,
    body: row.body,
    deleted: row.deleted,
    ...summarize(row.reports, status),
  }
}

function groupsOf(status: MockReport['status']) {
  return comments
    .filter((row) => row.reports.some((report) => report.status === status))
    .map((row) => toGroup(row, status))
    .sort((a, b) => b.lastReportedAt.localeCompare(a.lastReportedAt))
}

/** 처리 대기 신고를 모두 처리 끝으로 — `deleteComment`면 댓글도 지운다. */
function resolveAll(row: MockComment, deleteComment: boolean): MockComment {
  return {
    ...row,
    deleted: row.deleted || deleteComment,
    reports: row.reports.map((report) => ({ ...report, status: 'RESOLVED' })),
  }
}

function chatGroupsOf(status: MockReport['status']): TierChatReportGroup[] {
  return chatMessages
    .filter((row) => row.reports.some((report) => report.status === status))
    .map(({ reports: rows, resolution, ...row }) => ({
      ...row,
      ...summarize(rows, status),
      resolution: status === 'RESOLVED' ? resolution : null,
    }))
    .sort((a, b) => b.lastReportedAt.localeCompare(a.lastReportedAt))
}

const itemHandlers: RequestHandler[] = [
  http.get('*/v1/tier-list/items', ({ request }) => {
    const url = new URL(request.url)
    const paging = readPage(url)
    if (paging === null)
      return problem(400, 'invalid-query', 'page/size out of range')
    const status = url.searchParams.get('status')
    const query = url.searchParams.get('q') ?? ''
    // `counts`는 `q`만 건 상태별 개수, `total`은 `status`·`q`를 모두 건 개수다(SPEC-FDH-392-admin-api §2).
    const searched = liveItems().filter((row) => includes(row.title, query))
    const matched = searched.filter(
      (row) => status === null || row.status === status,
    )
    return HttpResponse.json({
      items: slice(matched, paging),
      total: matched.length,
      counts: {
        all: searched.length,
        active: searched.filter((row) => row.status === 'ACTIVE').length,
        archived: searched.filter((row) => row.status === 'ARCHIVED').length,
      },
    })
  }),

  http.post('*/v1/tier-list/items', async ({ request }) => {
    const body = (await request.json()) as {
      title?: unknown
      animeId?: unknown
    }
    const title = readTitle(body.title)
    const animeId = typeof body.animeId === 'number' ? body.animeId : null
    if (title === null)
      return problem(400, 'invalid-request', 'title must be 1..100')
    const created: MockItem = {
      id: nextItemId++,
      title,
      posterUrl: null,
      animeId,
      // 가져온 제목이 곧 가이드 작품 이름이다 — 목은 따로 묻지 않는다.
      animeTitle: animeId === null ? null : title,
      status: 'ACTIVE',
    }
    items = [...items, created]
    return HttpResponse.json(created)
  }),

  // 리터럴 `order`를 `:id`보다 앞에 둔다 — 메서드가 달라 겹치지 않지만 읽는 순서를 맞춘다.
  http.put('*/v1/tier-list/items/order', async ({ request }) => {
    const body = (await request.json()) as { itemIds?: unknown }
    const ids = Array.isArray(body.itemIds) ? body.itemIds : []
    const live = liveItems()
    const isSameSet =
      ids.length === live.length &&
      new Set(ids).size === ids.length &&
      live.every((row) => ids.includes(row.id))
    if (!isSameSet)
      return problem(409, 'order-mismatch', 'itemIds differ from the pool')
    const byId = new Map(items.map((row) => [row.id, row]))
    items = [
      ...ids.flatMap((id) => {
        const row = byId.get(Number(id))
        return row === undefined ? [] : [row]
      }),
      ...items.filter((row) => row.status === 'DELETED'),
    ]
    return HttpResponse.json({})
  }),

  http.patch('*/v1/tier-list/items/:id', async ({ params, request }) => {
    const target = findLiveItem(params.id)
    if (target === undefined)
      return problem(404, 'tier-item-not-found', 'no such item')
    const body = (await request.json()) as { title?: unknown; status?: unknown }
    // 서버처럼 null은 없는 칸이고, 둘 다 없으면 무변경이 아니라 400이다.
    const title = body.title == null ? target.title : readTitle(body.title)
    const status = body.status ?? target.status
    if (
      (body.title == null && body.status == null) ||
      title === null ||
      (status !== 'ACTIVE' && status !== 'ARCHIVED')
    ) {
      return problem(
        400,
        'invalid-request',
        'title 1..100, status ACTIVE|ARCHIVED',
      )
    }
    const updated: MockItem = {
      ...target,
      title,
      status: status === 'ARCHIVED' ? 'ARCHIVED' : 'ACTIVE',
    }
    items = items.map((row) => (row.id === target.id ? updated : row))
    return HttpResponse.json(updated)
  }),

  http.delete('*/v1/tier-list/items/:id', ({ params }) => {
    const target = findLiveItem(params.id)
    if (target === undefined)
      return problem(404, 'tier-item-not-found', 'no such item')
    items = items.map((row) =>
      row.id === target.id ? { ...row, status: 'DELETED' as const } : row,
    )
    return HttpResponse.json({})
  }),

  http.put('*/v1/tier-list/items/:id/poster', async ({ params, request }) => {
    const target = findLiveItem(params.id)
    if (target === undefined)
      return problem(404, 'tier-item-not-found', 'no such item')
    const file = (await request.formData()).get('file')
    if (!(file instanceof File))
      return problem(400, 'missing-required-field', 'file')
    const posterUrl = URL.createObjectURL(file)
    items = items.map((row) =>
      row.id === target.id ? { ...row, posterUrl } : row,
    )
    return HttpResponse.json({ posterUrl })
  }),

  // TMDB 포스터 후보 — 검색어 「없음」은 빈 목록. 주소는 같이보기 목이 가로채는 TMDB 이미지 CDN 경로다.
  http.get('*/v1/tier-list/tmdb-posters', ({ request }) => {
    const query = (new URL(request.url).searchParams.get('query') ?? '').trim()
    if (query.length < 1 || query.length > 100) {
      return problem(400, 'invalid-query', 'query must be 1..100')
    }
    if (query === '없음') return HttpResponse.json({ posters: [] })
    return HttpResponse.json({
      posters: [1, 2, 3, 4, 5, 6].map((index) => ({
        url: `https://image.tmdb.org/t/p/original/mock-tier-poster-${index}.jpg`,
        thumbnailUrl: `https://image.tmdb.org/t/p/w342/mock-tier-poster-${index}.jpg`,
        name: query,
      })),
    })
  }),
]

const boardHandlers: RequestHandler[] = [
  // 검색은 제목 대소문자 무시 부분 일치이거나 공개 식별자 정확 일치다.
  http.get('*/v1/tier-list/boards', ({ request }) => {
    const url = new URL(request.url)
    const paging = readPage(url)
    if (paging === null)
      return problem(400, 'invalid-query', 'page/size out of range')
    const query = url.searchParams.get('q') ?? ''
    const matched = boards.filter(
      (row) =>
        query === '' || includes(row.title, query) || row.boardId === query,
    )
    return HttpResponse.json({
      boards: slice(matched, paging).map(toBoard),
      total: matched.length,
    })
  }),

  http.post('*/v1/tier-list/boards/:boardId/default-title', ({ params }) => {
    if (!boards.some((row) => row.boardId === params.boardId))
      return problem(404, 'tier-board-not-found', 'no such board')
    return HttpResponse.json(
      renameBoard(String(params.boardId), `멋진 티어표${nextDefaultTitle++}`),
    )
  }),

  http.patch('*/v1/tier-list/boards/:boardId', async ({ params, request }) => {
    if (!boards.some((row) => row.boardId === params.boardId))
      return problem(404, 'tier-board-not-found', 'no such board')
    const body = (await request.json()) as { title?: unknown }
    const title = readTitle(body.title, 40)
    if (title === null)
      return problem(400, 'invalid-request', 'title must be 1 to 40 characters')
    return HttpResponse.json(renameBoard(String(params.boardId), title))
  }),

  // 지운 티어표는 목록에서 빠지고 댓글은 어드민 탭에 남는다.
  http.delete('*/v1/tier-list/boards/:boardId', ({ params }) => {
    if (!boards.some((row) => row.boardId === params.boardId))
      return problem(404, 'tier-board-not-found', 'no such board')
    boards = boards.filter((row) => row.boardId !== params.boardId)
    return new HttpResponse(null, { status: 200 })
  }),
]

const moderationHandlers: RequestHandler[] = [
  http.get('*/v1/tier-list/comments', ({ request }) => {
    const url = new URL(request.url)
    const paging = readPage(url)
    if (paging === null)
      return problem(400, 'invalid-query', 'page/size out of range')
    const status = url.searchParams.get('status')
    const query = url.searchParams.get('q') ?? ''
    const matched = comments.filter(
      (row) =>
        (status === null || row.deleted === (status === 'DELETED')) &&
        (query === '' ||
          includes(row.body, query) ||
          includes(row.authorName, query)),
    )
    return HttpResponse.json({
      comments: slice(matched, paging).map(toComment),
      total: matched.length,
    })
  }),

  http.post('*/v1/tier-list/comments/:id/deletion', ({ params }) => {
    const target = comments.find((row) => row.id === Number(params.id))
    if (target === undefined)
      return problem(404, 'tier-comment-not-found', 'no such comment')
    // 관리자 삭제는 그 댓글의 처리 대기 신고도 처리 끝으로 옮긴다(SPEC-FDH-392-admin-api §2).
    comments = comments.map((row) =>
      row === target ? resolveAll(row, true) : row,
    )
    return HttpResponse.json({})
  }),

  http.get('*/v1/tier-list/reports', ({ request }) => {
    const url = new URL(request.url)
    const paging = readPage(url)
    // 서버처럼 status가 없거나 비면 처리 대기다.
    const status = url.searchParams.get('status')?.trim() || 'PENDING'
    if (paging === null || (status !== 'PENDING' && status !== 'RESOLVED')) {
      return problem(400, 'invalid-query', 'status PENDING|RESOLVED, page/size')
    }
    const groups = groupsOf(status)
    return HttpResponse.json({
      groups: slice(groups, paging),
      total: groups.length,
      pendingTotal: groupsOf('PENDING').length,
    })
  }),

  http.post('*/v1/tier-list/reports/resolve', async ({ request }) => {
    const body = (await request.json()) as {
      commentId?: unknown
      action?: unknown
    }
    const target = comments.find((row) => row.id === body.commentId)
    if (target === undefined)
      return problem(404, 'tier-comment-not-found', 'no such comment')
    if (body.action !== 'DISMISS' && body.action !== 'DELETE_COMMENT') {
      return problem(400, 'invalid-request', 'action DISMISS|DELETE_COMMENT')
    }
    const resolved = resolveAll(target, body.action === 'DELETE_COMMENT')
    comments = comments.map((row) => (row === target ? resolved : row))
    return HttpResponse.json({})
  }),

  http.get('*/v1/tier-list/chat-reports', ({ request }) => {
    const url = new URL(request.url)
    const paging = readPage(url)
    // 서버처럼 status가 없거나 비면 처리 대기다.
    const status = url.searchParams.get('status')?.trim() || 'PENDING'
    if (paging === null || (status !== 'PENDING' && status !== 'RESOLVED')) {
      return problem(400, 'invalid-query', 'status PENDING|RESOLVED, page/size')
    }
    const groups = chatGroupsOf(status)
    return HttpResponse.json({
      groups: slice(groups, paging),
      total: groups.length,
      pendingTotal: chatGroupsOf('PENDING').length,
    })
  }),

  http.post('*/v1/tier-list/chat-reports/resolve', async ({ request }) => {
    const body = (await request.json()) as {
      messageId?: unknown
      action?: unknown
    }
    if (body.action !== 'DISMISS' && body.action !== 'CONFIRM') {
      return problem(400, 'invalid-request', 'action DISMISS|CONFIRM')
    }
    const target = chatMessages.find((row) => row.messageId === body.messageId)
    if (target === undefined)
      return problem(404, 'tier-chat-report-not-found', 'no such message')
    if (target.reports.some((report) => report.status === 'PENDING')) {
      const resolution = body.action === 'CONFIRM' ? 'CONFIRMED' : 'DISMISSED'
      chatMessages = chatMessages.map((row) =>
        row === target
          ? {
              ...row,
              resolution,
              reports: row.reports.map((report) => ({
                ...report,
                status: 'RESOLVED',
              })),
            }
          : row,
      )
    }
    return HttpResponse.json({})
  }),
]

export const tierListHandlers: RequestHandler[] = [
  ...itemHandlers,
  ...boardHandlers,
  ...moderationHandlers,
]
