import { afterEach, describe, expect, it, vi } from 'vitest'
import { AccountUnavailableError } from '@/lib/cowatch/account'
import type { ApiFetchInit } from '@/lib/cowatch/api-fetch'
import { createKickClient } from '@/lib/cowatch/chat/kick'

/** 채팅 닉네임에서 내보내기 요청(PRD-FDH-253 US-3-2 · 계약 4-2) — 결과 나눔. */

const problem = (status: number, type: string) =>
  Response.json({ type }, { status })

afterEach(() => {
  vi.useRealTimers()
})

describe('createKickClient', () => {
  it('POST /v1/rooms/{id}/kick 본문 {userId}, 200이면 kicked', async () => {
    const request = vi.fn(async () => new Response(null, { status: 200 }))
    await expect(createKickClient(request).kick('R 1', 'U2')).resolves.toBe(
      'kicked',
    )
    expect(request).toHaveBeenCalledWith('cowatch', '/v1/rooms/R%201/kick', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ userId: 'U2' }),
      signal: expect.any(AbortSignal),
    })
  })

  it.each([
    [problem(403, 'not-host'), 'closed'],
    [problem(403, 'not-a-member'), 'closed'],
    [problem(409, 'room-ended'), 'closed'],
    [problem(404, 'room-not-found'), 'closed'],
    [problem(422, 'cannot-kick-self'), 'failed'],
    [new Response(null, { status: 503 }), 'failed'],
    [new Response('not json', { status: 500 }), 'failed'],
  ])('%#: 응답에 따라 closed · failed', async (response, result) => {
    const request = vi.fn(async () => response)
    await expect(createKickClient(request).kick('R', 'U2')).resolves.toBe(
      result,
    )
  })

  it('네트워크 실패는 failed, 로그인이 아니면 closed', async () => {
    const offline = vi.fn(async () => {
      throw new TypeError('Failed to fetch')
    })
    await expect(createKickClient(offline).kick('R', 'U2')).resolves.toBe(
      'failed',
    )
    const signedOut = vi.fn(async () => {
      throw new AccountUnavailableError('signed-out')
    })
    await expect(createKickClient(signedOut).kick('R', 'U2')).resolves.toBe(
      'closed',
    )
  })

  it('10초 안에 응답이 없으면 요청을 끊고 failed', async () => {
    vi.useFakeTimers()
    const request = vi.fn(
      (_target: string, _path: string, init?: ApiFetchInit) =>
        new Promise<Response>((_, reject) =>
          init?.signal?.addEventListener('abort', () =>
            reject(new DOMException('aborted', 'AbortError')),
          ),
        ),
    )
    const result = createKickClient(request).kick('R', 'U2')
    await vi.advanceTimersByTimeAsync(9_999)
    expect(request.mock.calls[0]?.[2]?.signal?.aborted).toBe(false)
    await vi.advanceTimersByTimeAsync(1)
    await expect(result).resolves.toBe('failed')
  })
})
