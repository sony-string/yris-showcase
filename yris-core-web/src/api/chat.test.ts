import { beforeEach, describe, expect, it } from 'vitest'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import {
  fetchChatConversation,
  fetchChatConversations,
  reconnectChatTurn,
  sendChatMessage,
  type ChatMessage,
} from '@/api/chat'
import { fetchProgress } from '@/api/reading-history'
import { readNdjson } from '@/lib/ndjson'
import { rememberVisitorId } from '@/lib/visitor-id'
import { parseChatStreamEvent } from '@/schemas/chat'
import { useAuthStore } from '@/stores/auth-store'

/** 가이드 챗봇 API 계층 — 기본 목과의 왕복 (SPEC-FDH-12-fe-panel §7 작업 3). */

const ANIME_ID = 501
const message: ChatMessage = {
  question: '그 검은 지금 어디에 있어?',
  lang: 'ko',
  basis: { season: 1, episode: 12, kind: 'view' },
  requestId: '6f1c2d3e-0000-4000-8000-000000000001',
}

async function events(response: Response) {
  const collected = []
  for await (const line of readNdjson(response)) {
    const event = parseChatStreamEvent(line)
    if (event) collected.push(event)
  }
  return collected
}

beforeEach(() => {
  useAuthStore.getState().setAccessToken('token')
})

describe('챗봇 API', () => {
  it('대화가 없으면 목록이 비어 있다', async () => {
    await expect(fetchChatConversations(ANIME_ID, null, 1)).resolves.toEqual({
      conversations: [],
      nextCursor: null,
    })
  })

  it('새 대화 전송은 start부터 done까지의 줄을 주고 그 대화가 목록과 로딩에 보인다', async () => {
    const stream = await events(
      await sendChatMessage(
        { animeId: ANIME_ID },
        message,
        new AbortController().signal,
      ),
    )

    expect(stream.map((event) => event.event)).toStrictEqual([
      'start',
      'delta',
      'delta',
      'delta',
      'evidence',
      'usage',
      'done',
    ])
    const start = stream[0]
    if (start?.event !== 'start') throw new Error('start가 첫 줄이 아니다')

    const list = await fetchChatConversations(ANIME_ID, null)
    expect(list.conversations.map((item) => item.conversationId)).toEqual([
      start.conversationId,
    ])
    const page = await fetchChatConversation(start.conversationId, null)
    expect(page.turns.map((turn) => turn.turnId)).toEqual([start.turnId])
    expect(page.conversation.answerBasis).toEqual({ season: 1, episode: 12 })
  })

  it('재연결은 after 다음 이벤트부터 준다', async () => {
    const first = await events(
      await sendChatMessage(
        { animeId: ANIME_ID },
        message,
        new AbortController().signal,
      ),
    )
    const start = first[0]
    if (start?.event !== 'start') throw new Error('start가 첫 줄이 아니다')

    const replay = await events(
      await reconnectChatTurn(
        start.conversationId,
        start.turnId,
        2,
        new AbortController().signal,
      ),
    )

    expect(
      replay.map((event) => ('seq' in event ? event.seq : event.event)),
    ).toStrictEqual(['start', 3, 4, 5, 6])
  })

  it('없는 대화의 로딩은 404 conversation-not-found다', async () => {
    await expect(
      fetchChatConversation('00000000-0000-4000-8000-00000000dead', null),
    ).rejects.toMatchObject({ status: 404, type: 'conversation-not-found' })
  })
})

describe('챗봇 API — 방문자 번호 요청 헤더 (케이스 63)', () => {
  const A = '6f1c2a3b-4d5e-4f60-8a7b-9c0d1e2f3a4b'

  function recordVisitorHeaders() {
    const headers: (string | null)[] = []
    server.events.on('request:start', ({ request }) => {
      if (new URL(request.url).pathname.includes('/v1/chat/')) {
        headers.push(request.headers.get('X-Yris-Visitor-Id'))
      }
    })
    return headers
  }

  it('케이스 63 — 저장소에 번호 A가 있으면 목록 · 로딩 · 전송 · 재연결이 모두 X-Yris-Visitor-Id: A를 싣는다', async () => {
    rememberVisitorId(A)
    const headers = recordVisitorHeaders()
    const signal = new AbortController().signal

    const stream = await events(
      await sendChatMessage({ animeId: ANIME_ID }, message, signal),
    )
    const start = stream[0]
    if (start?.event !== 'start') throw new Error('start가 없다')
    await fetchChatConversations(ANIME_ID, null, 1)
    await fetchChatConversation(start.conversationId, null)
    await events(
      await reconnectChatTurn(start.conversationId, start.turnId, 0, signal),
    )

    expect(headers).toStrictEqual([A, A, A, A])
    server.events.removeAllListeners('request:start')
  })

  it('번호가 없으면 헤더 없이 보낸다', async () => {
    const headers = recordVisitorHeaders()
    await fetchChatConversations(ANIME_ID, null, 1)
    expect(headers).toStrictEqual([null])
    server.events.removeAllListeners('request:start')
  })
})

describe('fetchProgress', () => {
  it('이 작품의 진행도 회차만 돌려주고 없으면 null이다', async () => {
    server.use(
      http.get('*/v1/users/me/reading-history', () =>
        HttpResponse.json({
          items: [
            {
              animeId: ANIME_ID,
              title: { ko: '장송의 프리렌', en: null },
              landing: { season: 1, episode: 12 },
              progress: {
                season: 1,
                episode: 18,
                updatedAt: '2026-10-01T00:00:00Z',
              },
              recentView: null,
            },
          ],
        }),
      ),
    )

    await expect(fetchProgress(ANIME_ID)).resolves.toStrictEqual({
      season: 1,
      episode: 18,
    })
    await expect(fetchProgress(999)).resolves.toBeNull()
  })
})
