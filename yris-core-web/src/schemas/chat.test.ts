import { describe, expect, it, vi } from 'vitest'
import {
  chatConversationListSchema,
  chatConversationPageSchema,
  parseChatStreamEvent,
} from '@/schemas/chat'

/** 가이드 챗봇 스키마 (SPEC-FDH-12-fe-panel §3.2 · §4 케이스 39). */

const conversation = {
  conversationId: '0b7c5a52-4f0e-4a7e-9d51-3f1f0a5c2b10',
  animeId: 501,
  title: '힘멜이 검을 못 뽑은 게 왜 중요해?',
  answerBasis: { season: 1, episode: 12 },
  lastTurnAt: '2026-10-05T03:12:00Z',
}

describe('chatConversationListSchema', () => {
  it('대화 목록과 다음 커서를 읽는다', () => {
    const parsed = chatConversationListSchema.parse({
      conversations: [conversation],
      nextCursor: conversation.conversationId,
    })

    expect(parsed.conversations[0]?.answerBasis).toStrictEqual({
      season: 1,
      episode: 12,
    })
    expect(parsed.nextCursor).toBe(conversation.conversationId)
  })

  it('마지막 시각이 ISO 형식이 아니면 거부한다', () => {
    expect(() =>
      chatConversationListSchema.parse({
        conversations: [{ ...conversation, lastTurnAt: '어제' }],
        nextCursor: null,
      }),
    ).toThrow()
  })
})

describe('chatConversationPageSchema', () => {
  it('턴의 답변 기준 회차와 사용량을 읽고 여분 필드는 버린다', () => {
    const parsed = chatConversationPageSchema.parse({
      conversation,
      turns: [
        {
          turnId: 7,
          question: '그 검은 앞으로 누가 뽑아?',
          answer: '',
          evidence: [
            {
              layer: 1,
              absoluteNumber: 12,
              season: 1,
              episode: 12,
              blockType: 'world-memo',
            },
            {
              layer: 2,
              absoluteNumber: 9,
              season: 1,
              episode: 9,
              source: 'subtitle',
              sourceKey: 'k',
            },
            {
              layer: 1,
              absoluteNumber: 99,
              season: null,
              episode: null,
              blockType: null,
            },
          ],
          result: null,
          status: 'streaming',
          answerBasis: { season: 1, episode: 12 },
          createdAt: '2026-10-05T03:12:00Z',
          model: 'internal',
        },
      ],
      nextCursor: 7,
      usage: { remainingRatio: 1, resetAt: null },
    })

    expect(parsed.turns[0]).not.toHaveProperty('model')
    expect(parsed.turns[0]?.evidence).toHaveLength(3)
    expect(parsed.usage).toStrictEqual({ remainingRatio: 1, resetAt: null })
  })
})

describe('parseChatStreamEvent', () => {
  it('아는 이벤트 여섯 가지를 읽는다', () => {
    const lines = [
      {
        event: 'start',
        conversationId: conversation.conversationId,
        turnId: 7,
      },
      { event: 'delta', seq: 1, text: '검은 숲에 있어요. ' },
      {
        event: 'evidence',
        seq: 2,
        items: [{ layer: 1, season: 1, episode: 12, blockType: 'world-memo' }],
      },
      {
        event: 'usage',
        seq: 3,
        remainingRatio: 0.62,
        resetAt: '2026-10-06T03:12:00Z',
        answerBasis: { season: 1, episode: 12 },
      },
      { event: 'done', seq: 4, result: 'answered' },
      {
        event: 'error',
        seq: 4,
        type: 'upstream-unavailable',
        title: 'Service Unavailable',
        detail: '…',
      },
    ]

    expect(
      lines.map((line) => parseChatStreamEvent(line)?.event),
    ).toStrictEqual(['start', 'delta', 'evidence', 'usage', 'done', 'error'])
  })

  it('진행 신호(progress)는 seq 없이 읽는다 — 모르는 state도 버리지 않는다', () => {
    expect(
      parseChatStreamEvent({ event: 'progress', state: 'queued' }),
    ).toStrictEqual({ event: 'progress', state: 'queued' })
    expect(
      parseChatStreamEvent({ event: 'progress', state: 'thinking' })?.event,
    ).toBe('progress')
  })

  it('케이스 39 — 모르는 이벤트는 알리지 않고 버린다', () => {
    const onMismatch = vi.fn()

    expect(parseChatStreamEvent({ event: 'status' }, onMismatch)).toBeNull()
    expect(onMismatch).not.toHaveBeenCalled()
  })

  it('아는 이벤트인데 모양이 다르면 버리고 알린다', () => {
    const onMismatch = vi.fn()

    expect(
      parseChatStreamEvent({ event: 'delta', seq: 'x', text: 1 }, onMismatch),
    ).toBeNull()
    expect(parseChatStreamEvent('문자열 줄', onMismatch)).toBeNull()
    expect(onMismatch).toHaveBeenCalledTimes(2)
  })
})

describe('방문자 사용량', () => {
  it('목록 · 로딩 · usage 이벤트가 방문자의 {canAsk} 모양을 읽는다', () => {
    expect(
      chatConversationListSchema.parse({
        conversations: [],
        nextCursor: null,
        usage: { canAsk: true },
      }).usage,
    ).toStrictEqual({ canAsk: true })
    expect(
      chatConversationPageSchema.parse({
        conversation,
        turns: [],
        nextCursor: null,
        usage: { canAsk: false },
      }).usage,
    ).toStrictEqual({ canAsk: false })
    expect(
      parseChatStreamEvent({ event: 'usage', seq: 4, canAsk: false }),
    ).toStrictEqual({ event: 'usage', seq: 4, canAsk: false })
  })
})
