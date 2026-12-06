import { generateKeyBetween } from 'fractional-indexing'
import { http, HttpResponse } from 'msw'
import {
  readMockVisitorId,
  resolveMockVisitorId,
  visitorIdHeader,
} from '@/mocks/visitor'
import type {
  Lane,
  Tier,
  TierBoardEvent,
  TierMoveRejection,
} from '@/schemas/tier-list'
import type {
  MockTierServer,
  MockTierSubscriber,
  TierSend,
} from '@/routes/-tier-list/tier-realtime'

/**
 * 온라인 애니 티어표 목 — cowatch-api `tierlist` REST·실시간과 core-api 비회원 기본 이름을 흉내 낸다
 * (ARCH-FDH-392 §5). 실시간은 MSW가 아니라 `mockTierServer`가 맡는다 — 목 모드의 실시간 대역
 * (`routes/-tier-list/tier-realtime.ts`)이 여기에 붙어 보낸 이동을 반영하고 이벤트를 되돌려 받는다.
 *
 * 레이트리밋·동시 접속은 흉내 내지 않는다 — 실패 화면은 테스트가 `server.use()`로 덮는다.
 */

interface MockItem {
  id: number
  title: string
  posterUrl: string | null
  animeId: number | null
  status: 'ACTIVE' | 'ARCHIVED'
  firstAiredYear: number | null
  firstAiredQuarter: number | null
  popularity: number | null
  /** `MOCK_TIER_LARGE_BOARD_ID`에만 나오는 작품. */
  filler?: boolean
}

interface MockPlacement {
  tier: Tier
  key: string
  seq: number
}

interface MockComment {
  id: number
  boardId: string
  parentId: number | null
  member: boolean
  name: string
  password: string | null
  body: string
  deleted: boolean
  createdAt: string
  /** 목 로그인 회원(`meowing`)이 쓴 댓글 — 토큰을 실은 요청에만 `mine`이다. */
  byMockMember: boolean
}

interface MockBoard {
  boardId: string
  title: string
  ownerVisitorId: string | null
  /** 목 로그인 회원에게 연동했는가 — 참이면 토큰을 실은 요청만 주인이다(LD-17). */
  ownerIsMember: boolean
  isPrivate: boolean
  isLocked: boolean
  likeVisitors: Set<string>
  likeBase: number
  viewerCount: number
  createdAt: string
  lastActiveAt: string
  epoch: string
  seq: number
  placements: Map<number, MockPlacement>
}

/** 목 로그인 회원의 닉네임 — `handlers.ts`의 목 프로필과 같은 값이다. */
export const MOCK_TIER_MEMBER_NAME = 'meowing'
/** 대표 티어표(시안의 「2026 가을 신작 내 맘대로 티어」). */
export const MOCK_TIER_BOARD_ID = 't_0192f3a0c1d27b8e9f00a1b2c3d4e501'
export const MOCK_TIER_OWNER_VISITOR_ID = '0192f3a0-0000-7000-8000-00000000a001'
/** 미선정이 많은 티어표 — 미선정 칸의 쪽 넘김을 목에서 본다. 다른 티어표의 작품 수는 그대로다. */
export const MOCK_TIER_LARGE_BOARD_ID = hexId(2)
/** 목이 주는 비회원 기본 이름. */
export const MOCK_GUEST_NICKNAME = { ko: '졸린펭귄', en: 'SleepyPenguin' }

const COVERS = [
  '/covers/101.svg',
  '/covers/102.svg',
  '/covers/201.svg',
  '/covers/301.svg',
]

const POOL_TITLES = [
  '장송의 프리렌',
  '약사의 혼잣말',
  '던전밥',
  '주술회전',
  '봇치 더 록!',
  '스파이 패밀리',
  '최애의 아이',
  '진격의 거인',
  '체인소 맨',
  '귀멸의 칼날',
  '무직전생',
  'Re:제로',
  '츠가이',
  '스틸 볼 런',
  '엣지러너',
  '단다단',
  '괴수 8호',
  '나 혼자만 레벨업',
  '하이큐!!',
  '블루 록',
]

/**
 * 가이드 작품을 이은 작품 — 홍보 띠를 목에서 볼 수 있게 다른 목과 맞춘다. 장송의 프리렌·주술회전은 같이보기 목
 * (`mocks/cowatch-rooms.ts`)에 공개 방이 있고, 진격의 거인은 작품 목록 목(`animeCatalog`)에만 있어 가이드 띠다.
 * 대표 티어표에서 주술회전·진격의 거인은 미선정에 둔다 — 줄로 옮겨 놓을 때의 띠도 목에서 본다.
 */
const POOL_ANIME_IDS: Readonly<Record<string, number>> = {
  '장송의 프리렌': 12,
  주술회전: 15,
  '진격의 거인': 2,
}

/** 첫 방영 연도·분기 — 미선정 칸의 탭마다 작품이 있게 둔다. 스틸 볼 런은 분기를 모르는 경우다. */
const POOL_AIRED: Readonly<Record<string, readonly [number, number | null]>> = {
  '장송의 프리렌': [2023, 3],
  '약사의 혼잣말': [2023, 4],
  던전밥: [2024, 1],
  주술회전: [2020, 4],
  '봇치 더 록!': [2022, 4],
  '스파이 패밀리': [2022, 2],
  '최애의 아이': [2023, 2],
  '진격의 거인': [2013, 2],
  '체인소 맨': [2022, 4],
  '귀멸의 칼날': [2019, 2],
  무직전생: [2021, 1],
  'Re:제로': [2016, 2],
  츠가이: [2025, 3],
  '스틸 볼 런': [2026, null],
  엣지러너: [2022, 3],
  단다단: [2024, 4],
  '괴수 8호': [2024, 2],
  '나 혼자만 레벨업': [2024, 1],
  '하이큐!!': [2014, 2],
  '블루 록': [2022, 4],
}

/** 대표 티어표의 탭을 채우는 옛 작품 — 줄에 놓지 않는다. 마지막은 첫 방영·인기를 모르는 작품이다. */
const OLD_POOL: readonly (readonly [string, number | null, number | null])[] = [
  ['강철의 연금술사', 2003, 4],
  ['코드 기어스', 2006, 4],
  ['신세기 에반게리온', 1995, 4],
  ['방영일 미상 작품', null, null],
]

/** `MOCK_TIER_LARGE_BOARD_ID`의 작품 수 — 연대마다 한 쪽(60장)을 넘긴다. */
const FILLER_COUNT = 400
const FILLER_FIRST_ID = 1000

const BOARD_TITLES = [
  '반박 시 니 말이 맞음 — 인생 애니 티어',
  '작화 원툴 티어 (스토리 무시)',
  '오프닝 곡 기준 티어',
  '친구한테 추천할 순서',
  '정주행 난이도 티어',
  '2기가 1기보다 나은 작품',
  '울면서 본 작품 티어',
  '밥 먹으면서 보기 좋은 애니',
  '주인공 매력 티어',
  '악역이 더 멋있는 작품',
  '세계관 맛집 티어',
  '엔딩이 오래 남는 작품',
  '첫 화에 반한 작품',
  '친구 몰래 본 애니',
  '원작보다 나은 애니화',
  '다시 보고 싶은 작품',
  '여름에 보기 좋은 애니',
  '겨울밤 정주행 추천',
  '전투 연출 티어',
  '일상물 힐링 티어',
  '음악이 좋은 작품',
  '캐릭터 디자인 티어',
  '대사 명장면 티어',
  '애니 입문용 티어',
  '밤새서 본 작품',
  '자막 없이도 보는 작품',
  '극장판 포함 티어',
  '처음 본 애니 순서',
  '덕질 시작하게 만든 작품',
]

const MINUTE = 60_000

let pool: MockItem[] = []
let boards: MockBoard[] = []
let comments: MockComment[] = []
let commentSerial = 1000
const subscribers = new Map<string, Set<MockTierSubscriber>>()

function ago(minutes: number): string {
  return new Date(Date.now() - minutes * MINUTE).toISOString()
}

function hexId(n: number): string {
  return `t_${n.toString(16).padStart(32, '0')}`
}

function place(board: MockBoard, tier: Tier, itemIds: number[]): void {
  let key: string | null = null
  for (const itemId of itemIds) {
    key = generateKeyBetween(key, null)
    board.seq += 1
    board.placements.set(itemId, { tier, key, seq: board.seq })
  }
}

function newBoard(
  boardId: string,
  title: string,
  createdMinutesAgo: number,
  activeMinutesAgo: number,
): MockBoard {
  return {
    boardId,
    title,
    ownerVisitorId: null,
    ownerIsMember: false,
    isPrivate: false,
    isLocked: false,
    likeVisitors: new Set(),
    likeBase: 0,
    viewerCount: 0,
    createdAt: ago(createdMinutesAgo),
    lastActiveAt: ago(activeMinutesAgo),
    epoch: '9f2c01aa',
    seq: 0,
    placements: new Map(),
  }
}

function addComment(
  boardId: string,
  fields: Partial<MockComment> & { name: string; body: string },
  minutesAgo: number,
): MockComment {
  commentSerial += 1
  const comment: MockComment = {
    id: commentSerial,
    boardId,
    parentId: null,
    member: false,
    password: '1234',
    deleted: false,
    createdAt: ago(minutesAgo),
    byMockMember: false,
    ...fields,
  }
  comments.push(comment)
  return comment
}

function seedComments(): void {
  const id = MOCK_TIER_BOARD_ID
  for (let n = 22; n >= 1; n -= 1) {
    addComment(id, { name: 'ㅇㅇ', body: `옛날 댓글 ${n}` }, 60 + n * 10)
  }
  const deleted = addComment(
    id,
    { name: 'ㅇㅇ', body: '지운 댓글', deleted: true },
    6,
  )
  const replies: [string, boolean, string, number][] = [
    ['지나가던 오타쿠', true, '뭐라고 했길래 지워짐', 5],
    ['ㅇㅇ', false, '체인소 맨 C로 내리자고 함', 4],
    ['졸린펭귄', true, '그래서 내가 B로 올림', 4],
    ['ㅇㅇ', false, '근데 B는 좀 높지 않음?', 3],
    ['애니고인물', true, 'B 맞음', 3],
  ]
  for (const [name, member, body, minutes] of replies) {
    addComment(
      id,
      {
        name,
        member,
        body,
        parentId: deleted.id,
        password: member ? null : '1234',
      },
      minutes,
    )
  }
  addComment(
    id,
    { name: 'ㅇㅇ', body: 'D줄 비어 있는 거 실화냐 누가 좀 채워 봐' },
    2,
  )
  const top = addComment(
    id,
    {
      name: '애니고인물',
      member: true,
      password: null,
      body: '프리렌 S는 인정인데 던전밥이 S는 좀...',
    },
    1,
  )
  addComment(
    id,
    { name: 'ㅇㅇ', body: '던전밥 S 맞음 반박 안 받음', parentId: top.id },
    0,
  )
}

/** 처음 상태로 — 테스트가 매번 부른다(`test/setup.ts`). */
export function resetMockTierLists(): void {
  pool = POOL_TITLES.map((title, index) => ({
    id: index + 1,
    title,
    // 포스터가 없는 작품도 섞는다 — 글자 자리표시가 목에서 보인다.
    posterUrl: index % 5 === 4 ? null : (COVERS[index % COVERS.length] ?? null),
    animeId: POOL_ANIME_IDS[title] ?? null,
    status: 'ACTIVE',
    firstAiredYear: POOL_AIRED[title]?.[0] ?? null,
    firstAiredQuarter: POOL_AIRED[title]?.[1] ?? null,
    // 인기순이 풀 순서와 같다 — 대표 티어표의 미선정 칸이 풀 순서로 보인다.
    popularity: (POOL_TITLES.length - index + OLD_POOL.length) * 1000,
  }))
  pool.push({
    id: 21,
    title: '카우보이 비밥',
    posterUrl: null,
    animeId: null,
    status: 'ARCHIVED',
    firstAiredYear: 1998,
    firstAiredQuarter: 2,
    popularity: null,
  })
  OLD_POOL.forEach(([title, year, quarter], index) => {
    pool.push({
      id: 22 + index,
      title,
      posterUrl: null,
      animeId: null,
      status: 'ACTIVE',
      firstAiredYear: year,
      firstAiredQuarter: quarter,
      popularity: year === null ? null : (OLD_POOL.length - index) * 1000,
    })
  })
  for (let n = 0; n < FILLER_COUNT; n += 1) {
    pool.push({
      id: FILLER_FIRST_ID + n,
      title: `목 작품 ${n + 1}`,
      posterUrl: COVERS[n % COVERS.length] ?? null,
      animeId: null,
      status: 'ACTIVE',
      firstAiredYear: 1990 + (n % 37),
      firstAiredQuarter: n % 5 === 0 ? null : (n % 4) + 1,
      popularity: n % 7 === 0 ? null : FILLER_COUNT - n,
      filler: true,
    })
  }

  const featured = newBoard(
    MOCK_TIER_BOARD_ID,
    '2026 가을 신작 내 맘대로 티어',
    300,
    0,
  )
  featured.ownerVisitorId = MOCK_TIER_OWNER_VISITOR_ID
  featured.likeBase = 128
  featured.viewerCount = 14
  place(featured, 'S', [1, 2, 3])
  place(featured, 'A', [5, 6, 7])
  place(featured, 'B', [9])
  place(featured, 'C', [10, 21])
  boards = [featured]
  BOARD_TITLES.forEach((title, index) => {
    const board = newBoard(
      hexId(index + 2),
      title,
      200 + index * 37,
      index * 6 + 1,
    )
    board.likeBase = (index * 53) % 350
    board.viewerCount = index < 3 ? 9 - index * 3 : 0
    const ids = pool
      .filter((item) => item.status === 'ACTIVE' && item.filler !== true)
      .map((item) => item.id)
    const pick = (offset: number) =>
      ids.filter((id) => (id + index + offset) % 7 === 0)
    place(board, 'S', pick(0))
    place(board, 'A', pick(1))
    place(board, 'B', pick(2))
    place(board, 'C', pick(3))
    boards.push(board)
  })

  comments = []
  commentSerial = 1000
  seedComments()
  subscribers.clear()
}

resetMockTierLists()

// ── 테스트가 상태를 세우는 손잡이 ──

export function findMockTierBoard(boardId: string): MockBoard | undefined {
  return boards.find((board) => board.boardId === boardId)
}

/** 이 방문자 번호를 대표 티어표의 주인으로 둔다. */
export function setMockTierOwner(visitorId: string | null): void {
  const board = findMockTierBoard(MOCK_TIER_BOARD_ID)
  if (board) board.ownerVisitorId = visitorId
}

/** 실시간 구독자에게 이벤트를 보낸다 — 다른 사람의 이동·댓글을 흉내 낸다. */
export function emitMockTierEvent(
  boardId: string,
  event: TierBoardEvent,
): void {
  for (const subscriber of [...(subscribers.get(boardId) ?? [])]) {
    setTimeout(() => subscriber.onEvent(event), 0)
  }
}

export function rejectMockTierMove(
  boardId: string,
  rejection: TierMoveRejection,
): void {
  for (const subscriber of [...(subscribers.get(boardId) ?? [])]) {
    setTimeout(() => subscriber.onRejected(rejection), 0)
  }
}

/** 다른 사람의 이동 한 번 — 저장하고 이벤트를 보낸다. */
export function applyMockTierMove(
  boardId: string,
  move: { itemId: number; tier: Lane; key?: string },
  by: string | null,
): void {
  const board = findMockTierBoard(boardId)
  const item = pool.find((candidate) => candidate.id === move.itemId)
  if (board === undefined)
    return rejectMockTierMove(boardId, {
      type: 'board-not-found',
      itemId: move.itemId,
    })
  if (board.isLocked)
    return rejectMockTierMove(boardId, {
      type: 'board-locked',
      itemId: move.itemId,
    })
  if (item === undefined)
    return rejectMockTierMove(boardId, {
      type: 'item-not-found',
      itemId: move.itemId,
    })
  if (move.tier !== 'U' && (move.key === undefined || move.key === '')) {
    return rejectMockTierMove(boardId, {
      type: 'invalid-request',
      itemId: move.itemId,
    })
  }
  if (move.key !== undefined && move.key.length > 60) {
    return rejectMockTierMove(boardId, {
      type: 'sort-key-too-long',
      itemId: move.itemId,
    })
  }
  board.seq += 1
  let key: string | null = null
  if (move.tier === 'U') {
    board.placements.delete(move.itemId)
  } else {
    key = move.key ?? null
    const isTie = [...board.placements].some(
      ([id, placed]) =>
        id !== move.itemId && placed.tier === move.tier && placed.key === key,
    )
    // 동점이면 서버처럼 무작위 4글자 꼬리를 붙인다(목은 고정 꼬리).
    if (isTie) key = `${key}x7Qa`
    board.placements.set(move.itemId, {
      tier: move.tier,
      key: key ?? '',
      seq: board.seq,
    })
  }
  board.lastActiveAt = new Date().toISOString()
  emitMockTierEvent(boardId, {
    t: 'move',
    itemId: move.itemId,
    tier: move.tier,
    key,
    seq: board.seq,
    epoch: board.epoch,
    by,
  })
}

export const mockTierServer: MockTierServer = {
  subscribe(boardId, subscriber) {
    const set = subscribers.get(boardId) ?? new Set<MockTierSubscriber>()
    set.add(subscriber)
    subscribers.set(boardId, set)
    const board = findMockTierBoard(boardId)
    if (board) {
      setTimeout(
        () =>
          subscriber.onEvent({ t: 'viewers', count: board.viewerCount + 1 }),
        0,
      )
    }
    return () => {
      subscribers.get(boardId)?.delete(subscriber)
    }
  },
  receive(boardId, message: TierSend, by) {
    // 드래그 표시는 내 화면이 그리지 않으므로 되돌려 보내지 않는다.
    if (message.kind === 'move') applyMockTierMove(boardId, message.body, by)
    if (message.kind === 'chat') {
      emitMockTierEvent(boardId, {
        t: 'chat',
        id: crypto.randomUUID(),
        sender: 'mock-me',
        by,
        text: message.body.text,
        nonce: message.body.nonce,
      })
    }
  },
}

// ── REST ──

function problem(
  status: number,
  type: string,
  extra: Record<string, unknown> = {},
) {
  return HttpResponse.json(
    {
      type,
      title: type,
      status,
      detail: `mock: ${type}`,
      instance: '/mock',
      ...extra,
    },
    { status, headers: { 'Content-Type': 'application/problem+json' } },
  )
}

function isMember(request: Request): boolean {
  return request.headers.get('Authorization')?.startsWith('Bearer ') === true
}

/** 계정이 먼저다 — 계정이 빈 티어표만 방문자 번호로 가린다(LD-17). */
function isMockOwner(board: MockBoard, request: Request): boolean {
  if (board.ownerIsMember) return isMember(request)
  const visitorId = readMockVisitorId(request)
  return visitorId !== null && board.ownerVisitorId === visitorId
}

/** 회원 토큰과 방문자 번호가 함께 오면 그 번호의 계정 없는 티어표를 연동한다(LD-17). */
function adoptMockBoards(request: Request): void {
  const visitorId = readMockVisitorId(request)
  if (!isMember(request) || visitorId === null) return
  boards
    .filter((board) => board.ownerVisitorId === visitorId)
    .forEach((board) => {
      board.ownerIsMember = true
    })
}

function trimmedLength(value: unknown): number {
  return typeof value === 'string' ? [...value.trim()].length : 0
}

/** 서버 `requirePassword`처럼 — 문자열이고 코드 포인트 4~32자(공백을 걷지 않는다). */
function isPasswordLength(value: unknown): value is string {
  if (typeof value !== 'string') return false
  const length = [...value].length
  return length >= 4 && length <= 32
}

function likeCount(board: MockBoard): number {
  return board.likeBase + board.likeVisitors.size
}

function liveComments(boardId: string): MockComment[] {
  return comments.filter((comment) => comment.boardId === boardId)
}

function commentCount(boardId: string): number {
  return liveComments(boardId).filter((comment) => !comment.deleted).length
}

function snapshotOf(board: MockBoard, request: Request) {
  const visitorId = readMockVisitorId(request)
  const items = pool.filter(
    (item) =>
      (item.filler !== true || board.boardId === MOCK_TIER_LARGE_BOARD_ID) &&
      (item.status === 'ACTIVE' ||
        (item.status === 'ARCHIVED' && board.placements.has(item.id))),
  )
  return {
    boardId: board.boardId,
    title: board.title,
    isMine: isMockOwner(board, request),
    isPrivate: board.isPrivate,
    isLocked: board.isLocked,
    likeCount: likeCount(board),
    liked: visitorId !== null && board.likeVisitors.has(visitorId),
    commentCount: commentCount(board.boardId),
    viewerCount: board.viewerCount,
    createdAt: board.createdAt,
    epoch: board.epoch,
    seq: board.seq,
    items: items.map((item) => ({
      id: item.id,
      title: item.title,
      posterUrl: item.posterUrl,
      animeId: item.animeId,
      archived: item.status === 'ARCHIVED',
      firstAiredYear: item.firstAiredYear,
      firstAiredQuarter: item.firstAiredQuarter,
      popularity: item.popularity,
    })),
    placements: [...board.placements].map(([itemId, placed]) => ({
      itemId,
      tier: placed.tier,
      key: placed.key,
      seq: placed.seq,
    })),
  }
}

function summaryOf(board: MockBoard, mine: boolean) {
  const posters = (tier: Tier) =>
    [...board.placements]
      .filter(([, placed]) => placed.tier === tier)
      .sort(([, a], [, b]) => (a.key < b.key ? -1 : 1))
      .map(
        ([itemId]) =>
          pool.find((item) => item.id === itemId)?.posterUrl ?? null,
      )
      .filter((url): url is string => url !== null)
      .slice(0, 4)
  return {
    listId: boards.indexOf(board) + 1,
    boardId: board.isPrivate && !mine ? null : board.boardId,
    title: board.title,
    isPrivate: board.isPrivate,
    viewerCount: board.viewerCount,
    likeCount: likeCount(board),
    commentCount: commentCount(board.boardId),
    lastActiveAt: board.lastActiveAt,
    createdAt: board.createdAt,
    preview: (['S', 'A', 'B'] as const).map((tier) => ({
      tier,
      posterUrls: posters(tier),
    })),
  }
}

function sortBoards(sort: string): MockBoard[] {
  const byTime =
    (field: 'createdAt' | 'lastActiveAt') => (a: MockBoard, b: MockBoard) =>
      Date.parse(b[field]) - Date.parse(a[field])
  const sorted = [...boards]
  if (sort === 'newest') return sorted.sort(byTime('createdAt'))
  if (sort === 'oldest') return sorted.sort(byTime('createdAt')).reverse()
  // 추천순 — 보는 사람 많은 순, 같으면 좋아요 많은 순, 그다음 최신순(ARCH LD-15).
  return sorted.sort(
    (a, b) =>
      b.viewerCount - a.viewerCount ||
      likeCount(b) - likeCount(a) ||
      byTime('createdAt')(a, b),
  )
}

function toComment(comment: MockComment, request: Request) {
  const isDeleted = comment.deleted
  return {
    id: comment.id,
    parentId: comment.parentId,
    author: isDeleted ? null : { name: comment.name, member: comment.member },
    body: isDeleted ? null : comment.body,
    deleted: isDeleted,
    mine: comment.byMockMember && isMember(request),
    createdAt: comment.createdAt,
  }
}

function repliesOf(parentId: number): MockComment[] {
  return comments.filter((c) => c.parentId === parentId && !c.deleted)
}

function toTopComment(comment: MockComment, request: Request) {
  const replies = repliesOf(comment.id)
  return {
    ...toComment(comment, request),
    replyCount: replies.length,
    replies: replies.slice(0, 3).map((reply) => toComment(reply, request)),
  }
}

/** 최상위 댓글 최신순 — 지운 댓글은 남은 답글이 있을 때만. */
function topComments(boardId: string): MockComment[] {
  return liveComments(boardId)
    .filter(
      (c) => c.parentId === null && (!c.deleted || repliesOf(c.id).length > 0),
    )
    .sort((a, b) => b.id - a.id)
}

function findComment(id: number): MockComment | undefined {
  return comments.find((comment) => comment.id === id)
}

/** 목 커서 = 오프셋의 base64 — 읽을 수 없으면 NaN(400으로 돌려준다). */
function decodeCursor(cursor: string): number {
  try {
    return Number(atob(cursor))
  } catch {
    return Number.NaN
  }
}

export const tierListHandlers = [
  http.get('*/v1/visitors/nicknames/random', ({ request }) => {
    const lang = new URL(request.url).searchParams.get('lang')
    const visitorId = resolveMockVisitorId(request)
    return HttpResponse.json(
      {
        nickname:
          lang === 'ko' ? MOCK_GUEST_NICKNAME.ko : MOCK_GUEST_NICKNAME.en,
      },
      { headers: visitorIdHeader(visitorId) },
    )
  }),

  http.get('*/v1/tier-boards', ({ request }) => {
    const url = new URL(request.url)
    const mine = url.searchParams.get('mine') === 'true'
    if (mine && !isMember(request) && readMockVisitorId(request) === null)
      return problem(400, 'visitor-id-required')
    if (mine) adoptMockBoards(request)
    const q = url.searchParams.get('q')?.toLowerCase() ?? ''
    const cursor = url.searchParams.get('cursor')
    const offset = cursor === null ? 0 : decodeCursor(cursor)
    if (!Number.isInteger(offset)) return problem(400, 'invalid-cursor')
    const matched = sortBoards(
      url.searchParams.get('sort') ?? 'recommended',
    ).filter(
      (board) =>
        board.title.toLowerCase().includes(q) &&
        (!mine || isMockOwner(board, request)),
    )
    const page = matched.slice(offset, offset + 20)
    const next = offset + 20 < matched.length ? btoa(String(offset + 20)) : null
    return HttpResponse.json({
      boards: page.map((board) => summaryOf(board, mine)),
      nextCursor: next,
    })
  }),

  http.post('*/v1/tier-boards', async ({ request }) => {
    const visitorId = readMockVisitorId(request)
    if (visitorId === null) return problem(400, 'visitor-id-required')
    const { title } = (await request.json()) as { title?: unknown }
    if (trimmedLength(title) < 1 || trimmedLength(title) > 40)
      return problem(400, 'invalid-request')
    const board = newBoard(
      hexId(boards.length + 100),
      String(title).trim(),
      0,
      0,
    )
    board.ownerVisitorId = visitorId
    board.ownerIsMember = isMember(request)
    boards.push(board)
    return HttpResponse.json({ boardId: board.boardId })
  }),

  http.get('*/v1/tier-boards/:boardId', ({ request, params }) => {
    const board = findMockTierBoard(String(params.boardId))
    if (!board) return problem(404, 'tier-board-not-found')
    adoptMockBoards(request)
    return HttpResponse.json(snapshotOf(board, request))
  }),

  http.patch('*/v1/tier-boards/:boardId', async ({ request, params }) => {
    const board = findMockTierBoard(String(params.boardId))
    if (!board) return problem(404, 'tier-board-not-found')
    if (!isMockOwner(board, request)) return problem(403, 'not-board-owner')
    const { title } = (await request.json()) as { title?: unknown }
    if (trimmedLength(title) < 1 || trimmedLength(title) > 40)
      return problem(400, 'invalid-request')
    board.title = String(title).trim()
    emitMockTierEvent(board.boardId, { t: 'title', title: board.title })
    return HttpResponse.json({ title: board.title })
  }),

  http.patch(
    '*/v1/tier-boards/:boardId/settings',
    async ({ request, params }) => {
      const board = findMockTierBoard(String(params.boardId))
      if (!board) return problem(404, 'tier-board-not-found')
      if (!isMockOwner(board, request)) return problem(403, 'not-board-owner')
      const change = (await request.json()) as {
        isPrivate?: boolean
        isLocked?: boolean
      }
      board.isPrivate = change.isPrivate ?? board.isPrivate
      board.isLocked = change.isLocked ?? board.isLocked
      const saved = { isPrivate: board.isPrivate, isLocked: board.isLocked }
      emitMockTierEvent(board.boardId, { t: 'settings', ...saved })
      return HttpResponse.json(saved)
    },
  ),

  ...(['put', 'delete'] as const).map((method) =>
    http[method]('*/v1/tier-boards/:boardId/like', ({ request, params }) => {
      const board = findMockTierBoard(String(params.boardId))
      if (!board) return problem(404, 'tier-board-not-found')
      const visitorId = readMockVisitorId(request)
      if (visitorId === null) return problem(400, 'visitor-id-required')
      if (method === 'put') board.likeVisitors.add(visitorId)
      else board.likeVisitors.delete(visitorId)
      return HttpResponse.json({
        liked: method === 'put',
        likeCount: likeCount(board),
      })
    }),
  ),

  http.get('*/v1/tier-boards/:boardId/comments', ({ request, params }) => {
    const boardId = String(params.boardId)
    if (!findMockTierBoard(boardId)) return problem(404, 'tier-board-not-found')
    const url = new URL(request.url)
    const after = url.searchParams.get('after')
    const top = topComments(boardId)
    if (after !== null) {
      const newer = top.filter((comment) => comment.id > Number(after))
      return HttpResponse.json({
        comments: newer.slice(0, 50).map((c) => toTopComment(c, request)),
        hasMore: newer.length > 50,
      })
    }
    const before = url.searchParams.get('before')
    const older =
      before === null ? top : top.filter((c) => c.id < Number(before))
    const page = older.slice(0, 20)
    return HttpResponse.json({
      comments: page.map((c) => toTopComment(c, request)),
      nextBefore: older.length > 20 ? (page.at(-1)?.id ?? null) : null,
    })
  }),

  http.post(
    '*/v1/tier-boards/:boardId/comments',
    async ({ request, params }) => {
      const boardId = String(params.boardId)
      if (!findMockTierBoard(boardId))
        return problem(404, 'tier-board-not-found')
      const input = (await request.json()) as Record<string, unknown>
      const member = isMember(request)
      if (trimmedLength(input.body) < 1 || trimmedLength(input.body) > 500)
        return problem(400, 'invalid-request')
      if (
        !member &&
        (trimmedLength(input.guestName) < 1 ||
          !isPasswordLength(input.password))
      ) {
        return problem(400, 'invalid-request')
      }
      const parentId =
        typeof input.parentId === 'number' ? input.parentId : null
      const parent = parentId === null ? null : findComment(parentId)
      if (
        parentId !== null &&
        (!parent || parent.parentId !== null || parent.deleted)
      ) {
        return problem(400, 'invalid-parent')
      }
      const comment = addComment(
        boardId,
        {
          parentId,
          member,
          name: member ? MOCK_TIER_MEMBER_NAME : String(input.guestName).trim(),
          password: member ? null : String(input.password),
          body: String(input.body).trim(),
          byMockMember: member,
        },
        0,
      )
      emitMockTierEvent(boardId, { t: 'comment', id: comment.id, parentId })
      return HttpResponse.json(
        parentId === null
          ? toTopComment(comment, request)
          : toComment(comment, request),
      )
    },
  ),

  http.get('*/v1/tier-comments/:commentId/replies', ({ request, params }) => {
    const raw = new URL(request.url).searchParams.get('after')
    const after = raw === null ? 0 : Number(raw)
    // 서버처럼 0 이하·숫자 아님은 받지 않는다(`@Positive`).
    if (raw !== null && !(Number.isInteger(after) && after > 0)) {
      return problem(400, 'invalid-request')
    }
    const replies = repliesOf(Number(params.commentId)).filter(
      (reply) => reply.id > after,
    )
    return HttpResponse.json({
      replies: replies.slice(0, 50).map((reply) => toComment(reply, request)),
      hasMore: replies.length > 50,
    })
  }),

  http.post(
    '*/v1/tier-comments/:commentId/deletion',
    async ({ request, params }) => {
      const comment = findComment(Number(params.commentId))
      if (!comment) return problem(404, 'tier-comment-not-found')
      if (comment.deleted) return HttpResponse.json({})
      const { password } = (await request.json()) as { password?: unknown }
      if (comment.member && !(comment.byMockMember && isMember(request))) {
        return problem(403, 'not-comment-author')
      }
      // 서버처럼 길이부터 본다 — 4~32자(코드 포인트)가 아니면 비교 전에 400이다.
      if (!comment.member && !isPasswordLength(password)) {
        return problem(400, 'invalid-request')
      }
      if (!comment.member && password !== comment.password)
        return problem(403, 'wrong-password')
      comment.deleted = true
      return HttpResponse.json({})
    },
  ),

  http.post('*/v1/tier-comments/:commentId/reports', () =>
    HttpResponse.json({}),
  ),

  http.post('*/v1/tier-boards/:boardId/chat/:messageId/reports', () =>
    HttpResponse.json({}),
  ),
]
