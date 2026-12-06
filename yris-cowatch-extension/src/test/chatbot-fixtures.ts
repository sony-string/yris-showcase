import { act } from '@testing-library/react'
import { http, HttpResponse } from 'msw'
import { vi } from 'vitest'
import { server } from '@/mocks/server'
import type { ChatMessage } from '@/lib/chatbot/api'
import { env } from '@/lib/env'
import type {
  ChatConversation,
  ChatConversationPage,
  ChatEpisodeRef,
  ChatEvidenceItem,
  ChatTurn,
} from '@/schemas/chatbot'

/**
 * 가이드 챗봇 테스트 픽스처 (SPEC-FDH-12-fe-panel §4) — 케이스가 서버 응답을 줄 단위로 정한다.
 * core-web `test/chat-fixtures.ts`를 옮기고, `mocks/chat.ts`의 스트림 응답 조립 둘(`ndjsonResponse` ·
 * `controlledNdjson`)을 함께 둔 것이다.
 *
 * 익스텐션에는 챗봇 공용 목이 없다 — 케이스가 쓰는 응답을 여기서 조립해 `server.use()`로 덮는다.
 * 요청은 진짜 `apiFetch`로 나가므로 케이스가 계정 · 토큰을 먼저 둔다(`serveAccessToken`).
 */

export const CONVERSATION_ID = '0b7c5a52-4f0e-4a7e-9d51-3f1f0a5c2b10'
export const OTHER_CONVERSATION_ID = '7d0e1a34-9c2b-4a6f-8e15-2b4c6d8e0f12'
export const TURN_ID = 7

export function startLine(turnId = TURN_ID, conversationId = CONVERSATION_ID) {
  return { event: 'start', conversationId, turnId }
}

export function progressLine(state: 'queued' | 'running') {
  return { event: 'progress', state }
}

export function deltaLine(seq: number, text: string) {
  return { event: 'delta', seq, text }
}

export function evidenceLine(seq: number, items: ChatEvidenceItem[]) {
  return { event: 'evidence', seq, items }
}

export function usageLine(
  seq: number,
  remainingRatio: number,
  answerBasis: ChatEpisodeRef,
  resetAt: string | null = '2026-10-06T06:12:00Z',
) {
  return { event: 'usage', seq, remainingRatio, resetAt, answerBasis }
}

export function doneLine(seq: number, result = 'answered') {
  return { event: 'done', seq, result }
}

export function errorLine(seq: number) {
  return {
    event: 'error',
    seq,
    type: 'upstream-unavailable',
    title: 'Service Unavailable',
    detail: 'mock',
  }
}

export function chatProblem(
  status: number,
  type: string,
  extra: Record<string, unknown> = {},
) {
  return HttpResponse.json(
    { type, title: type, status, detail: 'mock', instance: '/mock', ...extra },
    { status, headers: { 'Content-Type': 'application/problem+json' } },
  )
}

type Reply = () => Response | Promise<Response>

export interface RecordedSend {
  /** `newChat/{animeId}/send` 또는 `{conversationId}/send` — `/v1/chat/` 뒤의 경로. */
  path: string
  body: ChatMessage
}

/**
 * 전송(`send` · `newChat`) 요청을 받는 순서대로 준비한 응답을 준다 — 응답이 모자라면 마지막 것을
 * 되풀이한다. 받은 경로와 본문을 돌려주는 배열에 쌓는다.
 */
export function onChatSend(...replies: Reply[]): RecordedSend[] {
  const sends: RecordedSend[] = []
  const handle = async ({ request }: { request: Request }) => {
    const body = (await request.json()) as ChatMessage
    sends.push({
      path: new URL(request.url).pathname.replace(/^.*\/v1\/chat\//, ''),
      body,
    })
    const reply = replies[Math.min(sends.length, replies.length) - 1]
    return reply ? reply() : HttpResponse.error()
  }
  server.use(
    http.post('*/v1/chat/newChat/:animeId/send', handle),
    http.post('*/v1/chat/:conversationId/send', handle),
  )
  return sends
}

/** 재연결 요청을 받는 순서대로 응답한다 — 받은 `after` 값을 돌려주는 배열에 쌓는다. */
export function onChatReconnect(...replies: Reply[]): number[] {
  const afters: number[] = []
  server.use(
    http.get(
      '*/v1/chat/:conversationId/turns/:turnId/stream',
      ({ request }) => {
        afters.push(Number(new URL(request.url).searchParams.get('after')))
        const reply = replies[Math.min(afters.length, replies.length) - 1]
        return reply ? reply() : HttpResponse.error()
      },
    ),
  )
  return afters
}

export function chatConversation(
  overrides: Partial<ChatConversation> = {},
): ChatConversation {
  return {
    conversationId: CONVERSATION_ID,
    animeId: 501,
    title: '힘멜이 검을 못 뽑은 게 왜 중요해?',
    answerBasis: { season: 1, episode: 12 },
    lastTurnAt: new Date().toISOString(),
    ...overrides,
  }
}

export function chatTurn(overrides: Partial<ChatTurn> = {}): ChatTurn {
  return {
    turnId: TURN_ID,
    question: '힘멜이 검을 못 뽑은 게 왜 중요해?',
    answer:
      '검이 영웅의 자격을 증명하는 물건이 아니라는 걸 보여 주는 장면이에요.',
    evidence: [],
    result: 'answered',
    status: 'done',
    answerBasis: { season: 1, episode: 12 },
    createdAt: '2026-10-05T03:12:00Z',
    ...overrides,
  }
}

export function chatPage(
  overrides: Partial<ChatConversationPage> = {},
): ChatConversationPage {
  return {
    conversation: chatConversation(),
    turns: [chatTurn()],
    nextCursor: null,
    usage: { remainingRatio: 1, resetAt: null },
    ...overrides,
  }
}

/**
 * setTimeout만 가짜로 두고 시계는 진짜 시간과 함께 흐르게 한다 — 조회 라이브러리의 알림이 막히지 않고,
 * 기다릴 사건(재시도 · 재연결 간격)만 `advanceUntil`로 당긴다.
 */
export function useFlowingFakeTimers(): void {
  vi.useFakeTimers({
    toFake: ['setTimeout', 'clearTimeout'],
    shouldAdvanceTime: true,
  })
}

/** 가짜 시계를 조금씩 당기며 조건이 설 때까지 본다 — 재시도 간격을 시간 대기 없이 넘긴다. */
export async function advanceUntil(assertion: () => void): Promise<void> {
  await vi.waitFor(
    async () => {
      await act(() => vi.advanceTimersByTimeAsync(500))
      assertion()
    },
    { timeout: 4000 },
  )
}

/** 대화 로딩(`GET /v1/chat/{conversationId}`)을 받는 순서대로 응답한다 — 받은 주소를 쌓는다. */
export function onChatLoad(...replies: Reply[]): URL[] {
  const urls: URL[] = []
  server.use(
    http.get('*/v1/chat/:conversationId', ({ request }) => {
      urls.push(new URL(request.url))
      const reply = replies[Math.min(urls.length, replies.length) - 1]
      return reply ? reply() : HttpResponse.error()
    }),
  )
  return urls
}

/** 대화 목록(`GET /v1/chat/conversation/{animeId}`)을 받는 순서대로 응답한다. */
export function onChatList(...replies: Reply[]): URL[] {
  const urls: URL[] = []
  server.use(
    http.get('*/v1/chat/conversation/:animeId', ({ request }) => {
      urls.push(new URL(request.url))
      const reply = replies[Math.min(urls.length, replies.length) - 1]
      return reply ? reply() : HttpResponse.error()
    }),
  )
  return urls
}

/**
 * 챗봇 서버의 `/v1/chat/*`로 나간 요청을 「메서드 경로?쿼리」로 쌓는다 — 「요청 0건」 · 「조회 1건」 단언에
 * 쓴다. 같이보기 채팅의 cowatch-api `/v1/chat/settings/*`는 다른 서버라 세지 않는다.
 * 테스트 뒤 `server.events.removeAllListeners('request:start')`로 걷는다.
 */
export function recordChatRequests(): string[] {
  const requests: string[] = []
  server.events.on('request:start', ({ request }) => {
    const url = new URL(request.url)
    if (url.origin !== env.coreApiBaseUrl) return
    if (!url.pathname.includes('/v1/chat/')) return
    requests.push(
      `${request.method} ${url.pathname.replace(/^.*\/v1\/chat\//, '')}${url.search}`,
    )
  })
  return requests
}

const NDJSON_HEADERS = {
  'Content-Type': 'application/x-ndjson; charset=utf-8',
  'Cache-Control': 'no-store',
}

function encodeLine(line: unknown): Uint8Array {
  return new TextEncoder().encode(`${JSON.stringify(line)}\n`)
}

/** 줄들을 NDJSON 스트림 응답으로 — 다 내보내면 닫는다(종료 이벤트가 없는 줄들이면 「종료 없이 닫힘」). */
export function ndjsonResponse(
  lines: readonly unknown[],
): HttpResponse<ReadableStream<Uint8Array>> {
  const stream = new ReadableStream<Uint8Array>({
    start(controller) {
      for (const line of lines) controller.enqueue(encodeLine(line))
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
