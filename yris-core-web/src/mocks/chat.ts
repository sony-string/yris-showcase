import { HttpResponse, delay } from 'msw'
import type {
  ChatConversation,
  ChatEpisodeRef,
  ChatEvidenceItem,
  ChatTurn,
} from '@/schemas/chat'

/**
 * 가이드 챗봇 목 — 대화 저장소와 스트림 픽스처 (SPEC-FDH-12-fe-panel §3.2). 핸들러 배선은
 * `mocks/handlers.ts`에 있고, 이 모듈은 그 핸들러와 테스트가 함께 읽는 상태와 응답 조립이다.
 *
 * 기본 목은 **대화 없음**에서 시작한다 — 첫 질문이 새 대화를 만들고, 그 뒤로는 같은 대화에 턴이
 * 쌓인다. 답변 엔진을 흉내 내지 않는다: 문장 셋 · 근거 셋(층 1 둘 + 층 2 하나) · 사용량 하나의
 * 고정 응답이다. 끊김 · 거절 · 소진 같은 시나리오는 테스트가 `server.use()`로 덮는다.
 *
 * 요청자는 챗봇 실서버처럼 가른다(SPEC-FDH-12-visitor) — `Authorization`이 있으면 회원, 없으면 방문자
 * 번호 헤더의 방문자다. 대화는 요청자 것만 보이고, 회원 요청에 번호가 실려 있으면 그 번호의 대화를
 * 회원 쪽으로 옮긴다. 방문자는 정상 답변 1개까지다(가드 거절 · IP 한도는 흉내 내지 않는다).
 *
 * 테스트 사이에 새지 않게 `resetMockChat`을 `test/setup.ts`가 매 테스트 뒤 부른다.
 */

/** 요청자 — 회원은 하나(목 계정), 방문자는 번호별이다. */
export type MockChatOwner = 'member' | { visitorId: string }

/** 방문자 정상 답변 한도(PRD FR-10). */
const MOCK_VISITOR_ANSWERED_MAX = 1

function ownerKey(owner: MockChatOwner): string {
  return owner === 'member' ? 'member' : `visitor:${owner.visitorId}`
}

interface MockConversation {
  /** `ownerKey` 값 — 회원 · 방문자 번호. */
  owner: string
  conversationId: string
  animeId: number
  title: string
  lastTurnAt: string
  turns: ChatTurn[]
}

/** 턴 하나가 쓰는 예산 비율 — 기본 목에서 17번째 질문이 소진을 만난다. */
const MOCK_TURN_COST = 0.06

let conversations: MockConversation[] = []
/** 턴마다 내보낸 스트림 줄(`start` 제외) — 재연결 목이 `after` 다음부터 다시 준다. */
const turnStreams = new Map<number, MockStreamLine[]>()
let turnSerial = 0
let conversationSerial = 0
let usedRatio = 0
let resetAt: string | null = null
/** 방문자 번호별 정상 답변 수. */
const visitorAnswered = new Map<string, number>()

export function resetMockChat(): void {
  conversations = []
  turnStreams.clear()
  turnSerial = 0
  conversationSerial = 0
  usedRatio = 0
  resetAt = null
  visitorAnswered.clear()
}

/** 회원 요청 앞의 옮기기 — 그 번호의 방문자 대화를 회원 것으로 바꾼다(LD-27). */
export function adoptMockVisitorConversations(visitorId: string): void {
  const from = ownerKey({ visitorId })
  conversations.forEach((conversation) => {
    if (conversation.owner === from) conversation.owner = 'member'
  })
}

export function mockVisitorCanAsk(visitorId: string): boolean {
  return (visitorAnswered.get(visitorId) ?? 0) < MOCK_VISITOR_ANSWERED_MAX
}

/** 요청자의 사용량 — 회원은 남은 비율 · 만료 시각, 방문자는 `{canAsk}`. */
export function mockChatUsageOf(owner: MockChatOwner) {
  return owner === 'member'
    ? mockChatUsage()
    : { canAsk: mockVisitorCanAsk(owner.visitorId) }
}

/** 스트림 이벤트의 목 쪽 모양 — 와이어 그대로다(`start`만 `seq`가 없다). */
export type MockStreamLine = Record<string, unknown> & { event: string }

function isLater(a: ChatEpisodeRef, b: ChatEpisodeRef): boolean {
  return a.season !== b.season ? a.season > b.season : a.episode > b.episode
}

function answerBasisOf(conversation: MockConversation): ChatEpisodeRef | null {
  return conversation.turns.reduce<ChatEpisodeRef | null>(
    (highest, turn) =>
      turn.answerBasis !== null &&
      (highest === null || isLater(turn.answerBasis, highest))
        ? turn.answerBasis
        : highest,
    null,
  )
}

function toWire(conversation: MockConversation): ChatConversation {
  return {
    conversationId: conversation.conversationId,
    animeId: conversation.animeId,
    title: conversation.title,
    answerBasis: answerBasisOf(conversation),
    lastTurnAt: conversation.lastTurnAt,
  }
}

export function mockChatUsage() {
  return { remainingRatio: Math.max(0, 1 - usedRatio), resetAt }
}

/** 대화 목록 한 쪽 — 최근순, 커서는 앞 쪽의 마지막 `conversationId`. */
export function listMockConversations(
  owner: MockChatOwner,
  animeId: number,
  cursor: string | null,
  limit: number,
) {
  const all = conversations
    .filter(
      (conversation) =>
        conversation.animeId === animeId &&
        conversation.owner === ownerKey(owner),
    )
    .sort((a, b) => b.lastTurnAt.localeCompare(a.lastTurnAt))
  const start =
    cursor === null
      ? 0
      : all.findIndex((item) => item.conversationId === cursor) + 1
  const page = all.slice(start, start + limit)
  return {
    conversations: page.map(toWire),
    nextCursor:
      start + limit < all.length
        ? (page[page.length - 1]?.conversationId ?? null)
        : null,
    ...(owner === 'member' ? {} : { usage: mockChatUsageOf(owner) }),
  }
}

function findOwned(owner: MockChatOwner, conversationId: string) {
  return conversations.find(
    (item) =>
      item.conversationId === conversationId && item.owner === ownerKey(owner),
  )
}

/** 대화 로딩 한 쪽 — 최신 턴부터 `limit`개를 오래된 → 최신 순으로. 없는 대화면 null. */
export function loadMockConversation(
  owner: MockChatOwner,
  conversationId: string,
  cursor: number | null,
  limit: number,
) {
  const conversation = findOwned(owner, conversationId)
  if (!conversation) return null
  const older =
    cursor === null
      ? conversation.turns
      : conversation.turns.filter((turn) => turn.turnId < cursor)
  const page = older.slice(-limit)
  return {
    conversation: toWire(conversation),
    turns: page,
    nextCursor: older.length > page.length ? (page[0]?.turnId ?? null) : null,
    usage: mockChatUsageOf(owner),
  }
}

export function isMockChatExhausted(): boolean {
  return usedRatio >= 1
}

/**
 * 질문 한 건을 접수해 그 턴의 스트림 줄을 만든다 — `conversationId`가 null이면 새 대화다.
 * 없는 대화면 null을 준다. 목은 턴을 접수 즉시 끝난 것으로 저장한다(스트림은 응답 쪽에서만 흐른다).
 */
export function acceptMockTurn(
  owner: MockChatOwner,
  target: { conversationId: string } | { animeId: number },
  question: string,
  basis: ChatEpisodeRef,
): MockStreamLine[] | null {
  let conversation: MockConversation | undefined
  if ('conversationId' in target) {
    conversation = findOwned(owner, target.conversationId)
    if (!conversation) return null
  } else {
    conversationSerial += 1
    conversation = {
      owner: ownerKey(owner),
      conversationId: `00000000-0000-4000-8000-${String(conversationSerial).padStart(12, '0')}`,
      animeId: target.animeId,
      title: question.slice(0, 60),
      lastTurnAt: new Date().toISOString(),
      turns: [],
    }
    conversations.push(conversation)
  }

  const previous = answerBasisOf(conversation)
  const answerBasis =
    previous !== null && isLater(previous, basis) ? previous : basis
  const sentences = [
    `시즌 ${answerBasis.season} · ${answerBasis.episode}화까지의 가이드에서 찾은 내용이에요. `,
    '목 서버라서 같은 답만 돌려 드려요. ',
    `${answerBasis.episode}화 회차 요약에 따르면 이 장면이 다음 여정의 계기가 돼요.`,
  ]
  const evidence: ChatEvidenceItem[] = [
    { layer: 1, ...answerBasis, blockType: 'episode-summary' },
    { layer: 1, ...answerBasis, blockType: 'world-memo' },
    { layer: 2, ...answerBasis },
  ]
  turnSerial += 1
  if (owner === 'member') {
    usedRatio += MOCK_TURN_COST
    resetAt ??= new Date(Date.now() + 24 * 60 * 60 * 1000).toISOString()
  } else {
    visitorAnswered.set(
      owner.visitorId,
      (visitorAnswered.get(owner.visitorId) ?? 0) + 1,
    )
  }
  const now = new Date().toISOString()
  conversation.turns.push({
    turnId: turnSerial,
    question,
    answer: sentences.join(''),
    evidence,
    result: 'answered',
    status: 'done',
    answerBasis,
    createdAt: now,
  })
  conversation.lastTurnAt = now

  const events: MockStreamLine[] = [
    ...sentences.map((text, index) => ({
      event: 'delta',
      seq: index + 1,
      text,
    })),
    { event: 'evidence', seq: 4, items: evidence },
    owner === 'member'
      ? { event: 'usage', seq: 5, ...mockChatUsage(), answerBasis }
      : { event: 'usage', seq: 5, ...mockChatUsageOf(owner) },
    { event: 'done', seq: 6, result: 'answered' },
  ]
  turnStreams.set(turnSerial, events)
  return [
    {
      event: 'start',
      conversationId: conversation.conversationId,
      turnId: turnSerial,
    },
    ...events,
  ]
}

/** 재연결 스트림 줄 — `start` 뒤 `after` 다음 이벤트부터. 없는 턴이면 null. */
export function replayMockTurn(
  owner: MockChatOwner,
  conversationId: string,
  turnId: number,
  after: number,
): MockStreamLine[] | null {
  const events = turnStreams.get(turnId)
  const owns = findOwned(owner, conversationId)?.turns.some(
    (turn) => turn.turnId === turnId,
  )
  if (!events || !owns) return null
  return [
    { event: 'start', conversationId, turnId },
    ...events.filter((line) => Number(line.seq) > after),
  ]
}

const NDJSON_HEADERS = {
  'Content-Type': 'application/x-ndjson; charset=utf-8',
  'Cache-Control': 'no-store',
}

function encodeLine(line: unknown): Uint8Array {
  return new TextEncoder().encode(`${JSON.stringify(line)}\n`)
}

/**
 * 줄들을 NDJSON 스트림 응답으로 — 다 내보내면 닫는다(종료 이벤트가 없는 줄들이면 「종료 없이 닫힘」).
 *
 * `paced`면 줄 사이에 `delay()`를 둔다 — 브라우저(dev)에서는 문장이 하나씩 붙는 것이 보이고,
 * Node(테스트)에서는 기다리지 않는다.
 */
export function ndjsonResponse(
  lines: readonly unknown[],
  { paced = false }: { paced?: boolean } = {},
): HttpResponse<ReadableStream<Uint8Array>> {
  const stream = new ReadableStream<Uint8Array>({
    async start(controller) {
      for (const line of lines) {
        if (paced) await delay()
        controller.enqueue(encodeLine(line))
      }
      controller.close()
    },
  })
  return new HttpResponse(stream, { headers: NDJSON_HEADERS })
}

/**
 * 테스트가 줄을 하나씩 밀어 넣는 스트림 — 「진행 중」 화면을 붙잡아 두고 단언할 때 쓴다.
 * `fail()`은 연결 끊김(읽기 오류)이다.
 */
export function controlledNdjson() {
  let controller!: ReadableStreamDefaultController<Uint8Array>
  const stream = new ReadableStream<Uint8Array>({
    start(streamController) {
      controller = streamController
    },
  })
  return {
    response: new HttpResponse(stream, { headers: NDJSON_HEADERS }),
    push: (line: unknown) => controller.enqueue(encodeLine(line)),
    close: () => controller.close(),
    fail: () => controller.error(new Error('mock: 연결 끊김')),
  }
}
