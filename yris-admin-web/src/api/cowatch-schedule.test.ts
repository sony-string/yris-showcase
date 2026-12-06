import { beforeEach, describe, expect, it } from 'vitest'
import { QueryClient } from '@tanstack/react-query'
import { HttpResponse, http } from 'msw'
import { ApiError } from '@/lib/fetch-client'
import { server } from '@/mocks/server'
import { problem } from '@/routes/-cowatch-bots/test-support'
import {
  COWATCH_SCHEDULE_ERROR,
  COWATCH_SCHEDULE_KEY,
  cowatchScheduleQueryOptions,
  createOperatorSlot,
  deleteOperatorSlot,
} from './cowatch-schedule'
import { DASHBOARD_POLL_INTERVAL_MS } from './polling'

/**
 * 편성표 API 모듈 — 경로·본문 꼴·슬러그를 이 파일 하나가 쥐는지 본다. 화면은 도메인 값만 넘긴다.
 */

interface Recorded {
  method: string
  path: string
  body: unknown
}

const recorded: Recorded[] = []
server.events.on('request:start', async ({ request }) => {
  const url = new URL(request.url)
  if (!url.pathname.startsWith('/v1/cowatch-schedule')) return
  recorded.push({
    method: request.method,
    path: url.pathname,
    body:
      request.method === 'POST'
        ? await request
            .clone()
            .json()
            .catch(() => undefined)
        : undefined,
  })
})

beforeEach(() => {
  recorded.length = 0
})

const SLOT = {
  slotId: '0193f7a2-0000-7000-8000-000000000099',
  startsAt: '2026-10-28T13:00:00Z',
  endsAt: '2026-10-28T13:56:00Z',
  opensAt: '2026-10-28T12:00:00Z',
  anime: { cowatchTitleId: 12, title: '장송의 프리렌', coverAssetUrl: null },
  episodeRange: {
    start: { cowatchEpisodeId: 501, season: 1, episode: 1 },
    end: { cowatchEpisodeId: 502, season: 1, episode: 2 },
  },
  provider: 'NETFLIX',
  scheduledBy: null,
  status: 'SCHEDULED',
  roomId: null,
  deletable: true,
}

describe('편성표 조회', () => {
  it('키는 [cowatch-schedule]이고 대시보드 주기로 다시 받는다', () => {
    expect(cowatchScheduleQueryOptions()).toMatchObject({
      queryKey: COWATCH_SCHEDULE_KEY,
      refetchInterval: DASHBOARD_POLL_INTERVAL_MS,
    })
    expect(COWATCH_SCHEDULE_KEY).toEqual(['cowatch-schedule'])
  })

  it('GET /v1/cowatch-schedule — 계약 v2의 더한 칸·모르는 상태도 받는다', async () => {
    server.use(
      http.get('*/v1/cowatch-schedule', () =>
        HttpResponse.json({
          weekStart: '2026-10-25T15:00:00Z',
          weekEnd: '2026-11-01T15:00:00Z',
          extra: 1,
          slots: [{ ...SLOT, status: 'PAUSED', future: { a: 1 } }],
        }),
      ),
    )
    const week = await new QueryClient().fetchQuery(
      cowatchScheduleQueryOptions(),
    )
    expect(week.slots[0].status).toBe('PAUSED')
    expect(recorded).toEqual([
      { method: 'GET', path: '/v1/cowatch-schedule', body: undefined },
    ])
  })
})

describe('운영 편성 넣기', () => {
  it('POST /slots — 회원 편성과 같은 본문, 시작은 KST 오프셋 문자열이다', async () => {
    server.use(
      http.post('*/v1/cowatch-schedule/slots', () =>
        HttpResponse.json(SLOT, { status: 201 }),
      ),
    )
    const slot = await createOperatorSlot({
      provider: 'NETFLIX',
      cowatchTitleId: 12,
      startCowatchEpisodeId: 501,
      endCowatchEpisodeId: 502,
      startsAtMs: Date.parse('2026-10-28T13:00:00Z'),
    })
    expect(slot.slotId).toBe(SLOT.slotId)
    expect(recorded).toEqual([
      {
        method: 'POST',
        path: '/v1/cowatch-schedule/slots',
        body: {
          cowatchTitleId: 12,
          episodeRange: {
            startCowatchEpisodeId: 501,
            endCowatchEpisodeId: 502,
          },
          startsAt: '2026-10-28T22:00:00+09:00',
          provider: 'NETFLIX',
        },
      },
    ])
  })

  it('W17 — 고른 OTT를 본문 `provider`에 싣는다(SPEC-FDH-409-admin §3.6)', async () => {
    server.use(
      http.post('*/v1/cowatch-schedule/slots', () =>
        HttpResponse.json({ ...SLOT, provider: 'TVING' }, { status: 201 }),
      ),
    )
    const slot = await createOperatorSlot({
      provider: 'TVING',
      cowatchTitleId: 17,
      startCowatchEpisodeId: 4127,
      endCowatchEpisodeId: 4128,
      startsAtMs: Date.parse('2026-11-05T12:00:00Z'),
    })
    expect(slot.provider).toBe('TVING')
    expect(recorded[0].body).toMatchObject({ provider: 'TVING' })
  })

  it('KST로 날이 바뀌는 시각도 KST 날짜로 보낸다', async () => {
    server.use(
      http.post('*/v1/cowatch-schedule/slots', () =>
        HttpResponse.json(SLOT, { status: 201 }),
      ),
    )
    await createOperatorSlot({
      provider: 'NETFLIX',
      cowatchTitleId: 12,
      startCowatchEpisodeId: 501,
      endCowatchEpisodeId: 501,
      startsAtMs: Date.parse('2026-10-28T15:30:00Z'),
    })
    expect(recorded[0].body).toMatchObject({
      startsAt: '2026-10-29T00:30:00+09:00',
    })
  })

  it('거절 슬러그를 ApiError.type으로 그대로 넘긴다', async () => {
    server.use(
      http.post('*/v1/cowatch-schedule/slots', () =>
        problem(409, 'cowatch-schedule-slot-overlap'),
      ),
    )
    const error = await createOperatorSlot({
      provider: 'NETFLIX',
      cowatchTitleId: 12,
      startCowatchEpisodeId: 501,
      endCowatchEpisodeId: 501,
      startsAtMs: Date.parse('2026-10-28T13:00:00Z'),
    }).catch((caught: unknown) => caught)
    expect(error).toBeInstanceOf(ApiError)
    expect((error as ApiError).type).toBe(COWATCH_SCHEDULE_ERROR.slotOverlap)
  })
})

describe('운영 편성 지우기', () => {
  it('DELETE /slots/{slotId} — 200 {}', async () => {
    server.use(
      http.delete('*/v1/cowatch-schedule/slots/:slotId', () =>
        HttpResponse.json({}),
      ),
    )
    await expect(deleteOperatorSlot(SLOT.slotId)).resolves.toEqual({})
    expect(recorded).toEqual([
      {
        method: 'DELETE',
        path: `/v1/cowatch-schedule/slots/${SLOT.slotId}`,
        body: undefined,
      },
    ])
  })

  it('거절 슬러그를 ApiError.type으로 그대로 넘긴다', async () => {
    server.use(
      http.delete('*/v1/cowatch-schedule/slots/:slotId', () =>
        problem(409, 'cowatch-schedule-slot-opened'),
      ),
    )
    await expect(deleteOperatorSlot(SLOT.slotId)).rejects.toMatchObject({
      type: COWATCH_SCHEDULE_ERROR.slotOpened,
    })
  })
})

describe('오류 슬러그', () => {
  it('S2가 알린 이름 그대로다', () => {
    expect(COWATCH_SCHEDULE_ERROR).toEqual({
      invalidRequest: 'invalid-request',
      startInvalid: 'cowatch-schedule-start-invalid',
      animeUnavailable: 'cowatch-schedule-anime-unavailable',
      episodeInvalid: 'cowatch-schedule-episode-invalid',
      slotOverlap: 'cowatch-schedule-slot-overlap',
      slotNotFound: 'cowatch-schedule-slot-not-found',
      slotNotOperator: 'cowatch-schedule-slot-not-operator',
      slotOpened: 'cowatch-schedule-slot-opened',
      upstreamUnavailable: 'upstream-unavailable',
    })
  })
})
