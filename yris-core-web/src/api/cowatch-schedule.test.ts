import { beforeEach, describe, expect, it } from 'vitest'
import { http, HttpResponse } from 'msw'
import {
  createScheduleSlot,
  scheduleSlotErrorOf,
  weekScheduleQueryOptions,
  type CreateScheduleSlotInput,
} from '@/api/cowatch-schedule'
import { MOCK_ROOM_R1_ID, getMockCowatchRooms } from '@/mocks/cowatch-rooms'
import { buildMockWeekSchedule } from '@/mocks/cowatch-schedule'
import { server } from '@/mocks/server'
import { useAuthStore } from '@/stores/auth-store'
import { createTestQueryClient } from '@/test/test-utils'

/** 편성표 API 계층 — 기본 목과의 왕복, 편성하기 거절 → 화면 갈래. */

const input: CreateScheduleSlotInput = {
  cowatchTitleId: 17,
  startCowatchEpisodeId: 4127,
  endCowatchEpisodeId: 4128,
  startsAt: '2026-10-29T21:00:00+09:00',
  provider: 'NETFLIX',
}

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

describe('weekScheduleQueryOptions', () => {
  it('이번 주 편성표를 받고, LIVE 편성의 시작 시각이 이어진 로비 방의 편성 시작 시각과 같다', async () => {
    const schedule = await createTestQueryClient().fetchQuery(
      weekScheduleQueryOptions(),
    )
    const live = schedule.slots.find((slot) => slot.status === 'LIVE')
    const room = getMockCowatchRooms().find(
      (candidate) => candidate.roomId === MOCK_ROOM_R1_ID,
    )

    expect(live?.roomId).toBe(MOCK_ROOM_R1_ID)
    expect(live?.startsAt).toBe(room?.scheduledStartsAt)
  })
})

describe('createScheduleSlot', () => {
  beforeEach(() => {
    useAuthStore.getState().setAccessToken('token')
  })

  it('회차 범위를 방 만들기와 같은 꼴로 보내고 받은 편성을 돌려준다', async () => {
    let body: unknown = null
    const [slot] = buildMockWeekSchedule(
      new Date('2026-10-28T15:00:00+09:00'),
    ).slots
    server.use(
      http.post('*/v1/schedule/slots', async ({ request }) => {
        body = await request.json()
        return HttpResponse.json(slot)
      }),
    )

    await expect(createScheduleSlot(input)).resolves.toStrictEqual(slot)
    expect(body).toStrictEqual({
      cowatchTitleId: 17,
      episodeRange: { startCowatchEpisodeId: 4127, endCowatchEpisodeId: 4128 },
      startsAt: '2026-10-29T21:00:00+09:00',
      provider: 'NETFLIX',
    })
  })

  it('로그인하지 않았으면 로그인 갈래다', async () => {
    useAuthStore.getState().clear()

    expect(scheduleSlotErrorOf(await errorOf(createScheduleSlot(input)))).toBe(
      'login',
    )
  })

  it('지난 시각이면 시작 시각 갈래다', async () => {
    const error = await errorOf(
      createScheduleSlot({ ...input, startsAt: '2020-01-06T21:00:00+09:00' }),
    )

    expect(scheduleSlotErrorOf(error)).toBe('slotStartInvalid')
  })

  it.each([
    [409, 'slot-overlap', 'slotOverlap'],
    [409, 'slot-limit', 'slotLimit'],
    [422, 'anime-not-supported', 'animeNotSupported'],
    [422, 'episode-range-invalid', 'episodeRangeInvalid'],
    [403, 'system-account-forbidden', 'forbidden'],
    [400, 'invalid-request', 'unknown'],
    [500, 'about:blank', 'unknown'],
  ] as const)('%i %s는 %s 갈래다', async (status, type, expected) => {
    server.use(http.post('*/v1/schedule/slots', () => problem(status, type)))

    expect(scheduleSlotErrorOf(await errorOf(createScheduleSlot(input)))).toBe(
      expected,
    )
  })
})
