import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  cowatchScheduleSlotSchema,
  cowatchScheduleWeekSchema,
} from '@/schemas/cowatch-schedule'
import type { CowatchScheduleWeek } from '@/schemas/cowatch-schedule'
import { resetCowatchScheduleMocks } from './cowatch-schedule-handlers'
import {
  addTvingSceneMock,
  attachTvingSceneMock,
  patchCowatchTitleMock,
  resetCowatchTitleMocks,
} from './cowatch-title-handlers'

/**
 * 편성표 목 계약 — 응답이 스키마를 지나고, 처음 편성이 모든 경우를 덮고, 넣기·지우기가 서버 규칙과 같은
 * 슬러그로 거절하는지 본다. 시계는 `Date`만 고정한다.
 */

const ORIGIN = 'http://localhost:3000'
const BASE = `${ORIGIN}/v1/cowatch-schedule`
/** 2026-10-28(수) 20:10 KST — 처음 편성의 기준 칸은 20:00이다. */
const NOW = new Date('2026-10-28T20:10:00+09:00')

const iso = (kst: string) => new Date(`${kst}+09:00`).toISOString()

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(NOW)
  resetCowatchTitleMocks()
  resetCowatchScheduleMocks()
})

afterEach(() => {
  vi.useRealTimers()
})

async function send(path: string, method = 'GET', body?: unknown) {
  const response = await fetch(`${BASE}${path}`, {
    method,
    headers:
      body === undefined ? undefined : { 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  return { status: response.status, json: (await response.json()) as unknown }
}

async function week(): Promise<CowatchScheduleWeek> {
  const { status, json } = await send('')
  expect(status).toBe(200)
  return cowatchScheduleWeekSchema.parse(json)
}

function createBody(overrides: Record<string, unknown> = {}) {
  return {
    cowatchTitleId: 12,
    episodeRange: { startCowatchEpisodeId: 506, endCowatchEpisodeId: 507 },
    startsAt: '2026-10-28T22:00:00+09:00',
    ...overrides,
  }
}

describe('조회', () => {
  it('이번 주 범위와 처음 편성 여섯 — 끝남·방송 중·방 열림·예정 둘·자정 넘김', async () => {
    const result = await week()
    expect(result.weekStart).toBe('2026-10-25T15:00:00.000Z')
    expect(result.weekEnd).toBe('2026-11-01T15:00:00.000Z')
    expect(
      result.slots.map((slot) => [
        slot.startsAt,
        slot.status,
        slot.scheduledBy === null,
        slot.deletable,
      ]),
    ).toEqual([
      [iso('2026-10-28T17:00:00'), 'ENDED', false, false],
      [iso('2026-10-28T20:00:00'), 'LIVE', false, false],
      [iso('2026-10-28T21:00:00'), 'OPEN', true, false],
      [iso('2026-10-28T23:00:00'), 'SCHEDULED', false, false],
      [iso('2026-10-29T01:00:00'), 'SCHEDULED', true, true],
      [iso('2026-10-30T23:30:00'), 'SCHEDULED', false, false],
    ])
  })

  it('끝은 회차 러닝타임 합, 방 여는 시각은 시작 1시간 전, 방 번호는 OPEN·LIVE만', async () => {
    const [ended, live, open] = (await week()).slots
    expect(live.endsAt).toBe(iso('2026-10-28T20:56:00'))
    expect(open.opensAt).toBe(iso('2026-10-28T20:00:00'))
    expect(ended.roomId).toBeNull()
    expect(live.roomId).toMatch(/^r_[0-9a-f]{32}$/)
    expect(open.roomId).toMatch(/^r_[0-9a-f]{32}$/)
  })

  it('자정을 넘는 편성은 시즌을 걸치고, 닉네임을 못 읽은 회원이다', async () => {
    const crossing = (await week()).slots[5]
    expect(crossing.endsAt).toBe(iso('2026-10-31T00:26:00'))
    expect(crossing.episodeRange).toEqual({
      start: { cowatchEpisodeId: 528, season: 1, episode: 28 },
      end: { cowatchEpisodeId: 529, season: 2, episode: 1 },
    })
    expect(crossing.scheduledBy).toMatchObject({
      nickname: null,
      nicknameCode: null,
    })
  })
})

describe('운영 편성 넣기', () => {
  it('201 편성 하나(운영 편성) — 다음 조회에 시작 순서대로 들어간다', async () => {
    const { status, json } = await send('/slots', 'POST', createBody())
    expect(status).toBe(201)
    const slot = cowatchScheduleSlotSchema.parse(json)
    expect(slot).toMatchObject({
      startsAt: iso('2026-10-28T22:00:00'),
      endsAt: iso('2026-10-28T22:56:00'),
      scheduledBy: null,
      status: 'SCHEDULED',
      deletable: true,
      anime: { cowatchTitleId: 12, title: '장송의 프리렌' },
    })
    const starts = (await week()).slots.map((row) => row.startsAt)
    expect(starts.indexOf(slot.startsAt)).toBe(3)
  })

  it.each([
    ['본문 꼴이 틀림', { cowatchTitleId: 'x' }, 400, 'invalid-request'],
    [
      '정확히 5분 남음',
      { startsAt: '2026-10-28T20:15:00+09:00' },
      422,
      'cowatch-schedule-start-invalid',
    ],
    [
      ':00·:30이 아님',
      { startsAt: '2026-10-28T22:10:00+09:00' },
      422,
      'cowatch-schedule-start-invalid',
    ],
    [
      '공개 전 작품',
      {
        cowatchTitleId: 13,
        episodeRange: { startCowatchEpisodeId: 703, endCowatchEpisodeId: 703 },
      },
      422,
      'cowatch-schedule-anime-unavailable',
    ],
    [
      '링크 없는 회차',
      {
        episodeRange: { startCowatchEpisodeId: 525, endCowatchEpisodeId: 525 },
      },
      422,
      'cowatch-schedule-episode-invalid',
    ],
    [
      '3시간 넘음(7화 196분)',
      {
        episodeRange: { startCowatchEpisodeId: 506, endCowatchEpisodeId: 512 },
      },
      422,
      'cowatch-schedule-episode-invalid',
    ],
    [
      '다음 편성(23:00)과 겹침(22:30~23:26)',
      { startsAt: '2026-10-28T22:30:00+09:00' },
      409,
      'cowatch-schedule-slot-overlap',
    ],
  ])('%s → %i %s', async (_, overrides, status, type) => {
    const result = await send('/slots', 'POST', createBody(overrides))
    expect(result.status).toBe(status)
    expect(result.json).toMatchObject({ type })
  })
})

describe('운영 편성 지우기', () => {
  it('방 여는 시각 전의 운영 편성은 200 {}이고 조회에서 사라진다', async () => {
    const target = (await week()).slots[4]
    const result = await send(`/slots/${target.slotId}`, 'DELETE')
    expect(result).toEqual({ status: 200, json: {} })
    const ids = (await week()).slots.map((slot) => slot.slotId)
    expect(ids).not.toContain(target.slotId)
  })

  it('회원 편성은 409 not-operator, 방이 열린 운영 편성은 409 opened, 없는 편성은 404', async () => {
    const slots = (await week()).slots
    expect(await send(`/slots/${slots[3].slotId}`, 'DELETE')).toMatchObject({
      status: 409,
      json: { type: 'cowatch-schedule-slot-not-operator' },
    })
    expect(await send(`/slots/${slots[2].slotId}`, 'DELETE')).toMatchObject({
      status: 409,
      json: { type: 'cowatch-schedule-slot-opened' },
    })
    expect(
      await send('/slots/0193f7a2-0000-7000-8000-999999999999', 'DELETE'),
    ).toMatchObject({
      status: 404,
      json: { type: 'cowatch-schedule-slot-not-found' },
    })
  })
})

describe('W17 — 목 `provider` (SPEC-FDH-409-admin §3.6)', () => {
  /** 주술회전(17) — 넷플릭스 1기만(1,560초), TVING 47화(1화 1,446초·2화 1,440초). 1기 4화(4130)만 TVING 링크를 뗀다. */
  beforeEach(() => {
    addTvingSceneMock()
    attachTvingSceneMock()
    patchCowatchTitleMock(17, (title) => {
      for (const episode of title.episodes) {
        if (episode.cowatchEpisodeId === 4130) episode.tving = null
      }
    })
  })

  const JUJUTSU = {
    cowatchTitleId: 17,
    episodeRange: { startCowatchEpisodeId: 4127, endCowatchEpisodeId: 4128 },
  }

  it('TVING 1기 1~2화 — 201, `provider` TVING, 끝 = 시작 + 1,446 + 1,440초(케이스 A45), 조회에도 TVING', async () => {
    const { status, json } = await send(
      '/slots',
      'POST',
      createBody({ ...JUJUTSU, provider: 'TVING' }),
    )
    expect(status).toBe(201)
    const slot = cowatchScheduleSlotSchema.parse(json)
    expect(slot.provider).toBe('TVING')
    expect(slot.endsAt).toBe(
      new Date(Date.parse(iso('2026-10-28T22:00:00')) + 2886_000).toISOString(),
    )
    const found = (await week()).slots.find(
      (item) => item.slotId === slot.slotId,
    )
    expect(found?.provider).toBe('TVING')
  })

  it('없거나 null이면 NETFLIX — 넷플릭스 링크·러닝타임(1,560초 × 2)으로 본다', async () => {
    for (const [provider, startsAt] of [
      [undefined, '2026-10-28T22:00:00+09:00'],
      [null, '2026-10-29T03:00:00+09:00'],
    ] as const) {
      const { status, json } = await send(
        '/slots',
        'POST',
        createBody({ ...JUJUTSU, startsAt, provider }),
      )
      expect(status).toBe(201)
      const slot = cowatchScheduleSlotSchema.parse(json)
      expect(slot.provider).toBe('NETFLIX')
      expect(Date.parse(slot.endsAt) - Date.parse(slot.startsAt)).toBe(3120_000)
    }
  })

  it('다른 값은 400 `provider is invalid`', async () => {
    for (const provider of ['WAVVE', 'tving', 1]) {
      const { status, json } = await send(
        '/slots',
        'POST',
        createBody({ ...JUJUTSU, provider }),
      )
      expect(status).toBe(400)
      expect(json).toMatchObject({
        type: 'invalid-request',
        detail: 'provider is invalid',
      })
    }
  })

  it('범위에 고른 OTT 링크가 없으면 422 `episode has no tving link`', async () => {
    const { status, json } = await send(
      '/slots',
      'POST',
      createBody({
        cowatchTitleId: 17,
        episodeRange: {
          startCowatchEpisodeId: 4129,
          endCowatchEpisodeId: 4131,
        },
        provider: 'TVING',
      }),
    )
    expect(status).toBe(422)
    expect(json).toMatchObject({
      type: 'cowatch-schedule-episode-invalid',
      detail: 'episode has no tving link',
    })
  })
})
