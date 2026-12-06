import { beforeEach, describe, expect, it } from 'vitest'
import { http, HttpResponse } from 'msw'
import {
  cancelScheduleSlot,
  cancelScheduleSlotErrorOf,
} from '@/api/cowatch-schedule'
import { server } from '@/mocks/server'
import { useAuthStore } from '@/stores/auth-store'

/** 편성 취소 API 계층(계약 v2) — 요청 꼴, 거절 → 화면 갈래. */

const SLOT_ID = '0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6a'

function problem(status: number, type: string) {
  return HttpResponse.json(
    { type, title: type, status, detail: `mock: ${type}`, instance: '/mock' },
    { status, headers: { 'Content-Type': 'application/problem+json' } },
  )
}

async function errorOf(promise: Promise<unknown>): Promise<unknown> {
  return promise.then(
    () => {
      throw new Error('요청이 거절돼야 한다')
    },
    (error: unknown) => error,
  )
}

describe('cancelScheduleSlot', () => {
  beforeEach(() => {
    useAuthStore.getState().setAccessToken('token')
  })

  it('편성 ID 경로로 DELETE를 AT와 함께 보내고, 200 빈 몸통이면 끝난다', async () => {
    let seen: { method: string; path: string; auth: string | null } | null =
      null
    server.use(
      http.delete('*/v1/schedule/slots/:slotId', ({ request }) => {
        seen = {
          method: request.method,
          path: new URL(request.url).pathname,
          auth: request.headers.get('Authorization'),
        }
        return new HttpResponse(null, { status: 200 })
      }),
    )

    await expect(cancelScheduleSlot(SLOT_ID)).resolves.toBeUndefined()
    expect(seen).toStrictEqual({
      method: 'DELETE',
      path: `/v1/schedule/slots/${SLOT_ID}`,
      auth: 'Bearer token',
    })
  })

  it('로그인하지 않았으면 로그인 갈래다', async () => {
    useAuthStore.getState().clear()

    expect(
      cancelScheduleSlotErrorOf(await errorOf(cancelScheduleSlot(SLOT_ID))),
    ).toBe('login')
  })

  it.each([
    [409, 'slot-cancel-closed', 'closed'],
    [403, 'slot-not-owner', 'notMine'],
    [404, 'schedule-slot-not-found', 'notFound'],
    [403, 'system-account-forbidden', 'unknown'],
    [500, 'about:blank', 'unknown'],
  ] as const)('%i %s는 %s 갈래다', async (status, type, expected) => {
    server.use(
      http.delete('*/v1/schedule/slots/:slotId', () => problem(status, type)),
    )

    expect(
      cancelScheduleSlotErrorOf(await errorOf(cancelScheduleSlot(SLOT_ID))),
    ).toBe(expected)
  })

  it('API 오류가 아니면 알 수 없음 갈래다', () => {
    expect(cancelScheduleSlotErrorOf(new Error('네트워크'))).toBe('unknown')
  })
})
