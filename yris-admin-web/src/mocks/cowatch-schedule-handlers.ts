import { HttpResponse, http } from 'msw'
import type { RequestHandler } from 'msw'
import { z } from 'zod'
import { isProvider } from '@/lib/cowatch-links'
import type { Provider } from '@/lib/cowatch-links'
import {
  SCHEDULE_CELL_MS,
  SCHEDULE_ROOM_OPEN_LEAD_MS,
  checkEpisodeRange,
  isStartAllowed,
  overlappingSlot,
} from '@/routes/-cowatch-schedule/rules'
import { DAY_MS, kstWeekStartOf } from '@/routes/-cowatch-schedule/time'
import type {
  CowatchScheduleEpisodeRef,
  CowatchScheduleSlot,
} from '@/schemas/cowatch-schedule'
import type { CowatchTitle } from '@/schemas/cowatch-titles'
import { cowatchTitleMockResponse } from './cowatch-title-handlers'

/**
 * 같이보기 편성표 목 — 어드민 API 3개(조회·운영 편성 넣기·지우기)를 한 메모리 상태로 흉내 낸다.
 *
 * - 응답 꼴·슬러그는 admin-api 담당(S2)이 알린 계약(10-29) 그대로다. 규칙의 수는 화면과 같은
 *   `-cowatch-schedule/rules.ts`를 읽는다 — 서버 규칙이 바뀌면 한 곳만 고친다.
 * - 처음 편성은 초기화 뒤 **첫 요청 시각**을 기준으로 놓는다 — dev 화면이 언제 열어도, 테스트가 시계를
 *   언제 고정해도 이번 주에 모든 경우가 보인다. 기준(`base`)은 지금이 든 30분 칸의 시작이다:
 *   끝남(회원, base−3h) · 방송 중(회원, base) · 방 열림(운영, base+1h) · 예정(회원, base+3h) ·
 *   예정(운영, base+5h, 지울 수 있음) · 자정을 넘는 편성(닉네임 못 읽은 회원, 시즌 걸침, 이틀 뒤 23:30 —
 *   토·일이면 이틀 전).
 * - 작품·회차는 같이보기 작품 목의 기본 픽스처(프리렌 12 · 코타로 13 · 리틀 위치 9)에서 읽어 회차 번호·
 *   러닝타임이 맞는다. 넣기 창에서 고를 수 있는 공개 작품은 프리렌(과 봇 목이 더한 작품)이다.
 * - `status`·`opensAt`·`deletable`·`roomId`는 응답 때마다 시각으로 계산한다. 시각은 UTC ISO.
 *
 * `upstream-unavailable`을 내는 스위치는 없다 — 테스트마다 `server.use`로 준다.
 *
 * `provider`(SPEC-FDH-409-admin §3.6): `NETFLIX`·`TVING`·`COUPANG_PLAY`, 없거나 null이면 `NETFLIX`, 다른 값은 400
 * `invalid-request`(`provider is invalid`). 링크·러닝타임은 그 OTT로 본다(`rules.ts`). 처음 편성은 넷플릭스다.
 */

const MINUTE_MS = 60_000
const HOUR_MS = 60 * MINUTE_MS

interface MockSlot {
  slotId: string
  provider: Provider
  startsAt: number
  endsAt: number
  cowatchTitleId: number
  title: string | null
  coverAssetUrl: string | null
  start: CowatchScheduleEpisodeRef
  end: CowatchScheduleEpisodeRef
  scheduledBy: CowatchScheduleSlot['scheduledBy']
}

interface SlotSeed {
  /** `base`에서 몇 분 뒤에 시작하는가 — 함수면 기준 시각으로 시작을 직접 정한다. */
  start: number | ((base: number) => number)
  cowatchTitleId: number
  episodes: readonly [number, number]
  scheduledBy: CowatchScheduleSlot['scheduledBy']
}

/** 이틀 뒤 23:30(KST) — 토·일이면 이틀 전. 앞뒤 몇 시간 안의 다른 처음 편성과 겹치지 않는다. */
function midnightCrossingStart(base: number): number {
  const weekStart = kstWeekStartOf(base)
  const todayIndex = Math.floor((base - weekStart) / DAY_MS)
  const dayIndex = todayIndex <= 4 ? todayIndex + 2 : todayIndex - 2
  return weekStart + dayIndex * DAY_MS + 23 * HOUR_MS + 30 * MINUTE_MS
}

const SEEDS: readonly SlotSeed[] = [
  {
    // 끝남 — 코타로 1~2화(52분)
    start: -180,
    cowatchTitleId: 13,
    episodes: [701, 702],
    scheduledBy: {
      userId: '0199b0c1-0000-7000-8000-000000000001',
      nickname: '하늘',
      nicknameCode: '000412',
    },
  },
  {
    // 방송 중 — 프리렌 1~2화(56분)
    start: 0,
    cowatchTitleId: 12,
    episodes: [501, 502],
    scheduledBy: {
      userId: '0199b0c1-0000-7000-8000-000000000002',
      nickname: '소라',
      nicknameCode: '555001',
    },
  },
  {
    // 방 열림 — 운영 편성, 프리렌 3화(28분). 방이 열려 지울 수 없다.
    start: 60,
    cowatchTitleId: 12,
    episodes: [503, 503],
    scheduledBy: null,
  },
  {
    // 예정 — 회원 편성, 리틀 위치 1~2화(52분). 보기만 한다.
    start: 180,
    cowatchTitleId: 9,
    episodes: [901, 902],
    scheduledBy: {
      userId: '0199b0c1-0000-7000-8000-000000000003',
      nickname: '이리스',
      nicknameCode: '1234',
    },
  },
  {
    // 예정 — 운영 편성, 프리렌 4~5화(56분). 방 여는 시각 전이라 지울 수 있다.
    start: 300,
    cowatchTitleId: 12,
    episodes: [504, 505],
    scheduledBy: null,
  },
  {
    // 자정을 넘는다 — 프리렌 S1 28화~S2 1화(56분), 닉네임을 못 읽은 회원.
    start: midnightCrossingStart,
    cowatchTitleId: 12,
    episodes: [528, 529],
    scheduledBy: {
      userId: '0199b0c1-0000-7000-8000-000000000004',
      nickname: null,
      nicknameCode: null,
    },
  },
]

let slots: MockSlot[] = []
let seeded = false
let nextSlotNumber = 1

function mockSlotId(n: number): string {
  return `0193f7a2-0000-7000-8000-${String(n).padStart(12, '0')}`
}

/** 방 번호 — `r_` + 32자리 16진수, 편성마다 고정. */
function mockRoomId(slotId: string): string {
  return `r_${slotId.replace(/-/g, '').padStart(32, '0').slice(-32)}`
}

function findTitle(cowatchTitleId: number): CowatchTitle | undefined {
  try {
    return cowatchTitleMockResponse(cowatchTitleId)
  } catch {
    return undefined
  }
}

function refOf(
  title: CowatchTitle,
  cowatchEpisodeId: number,
): CowatchScheduleEpisodeRef {
  const episode = title.episodes.find(
    (e) => e.cowatchEpisodeId === cowatchEpisodeId,
  )
  return {
    cowatchEpisodeId,
    season: episode?.seasonNumber ?? null,
    episode: episode?.episodeNumber ?? null,
  }
}

function newSlot(
  title: CowatchTitle,
  startsAt: number,
  runtimeSec: number,
  [startId, endId]: readonly [number, number],
  scheduledBy: CowatchScheduleSlot['scheduledBy'],
  provider: Provider,
): MockSlot {
  const slotId = mockSlotId(nextSlotNumber)
  nextSlotNumber += 1
  return {
    slotId,
    provider,
    startsAt,
    endsAt: startsAt + runtimeSec * 1000,
    cowatchTitleId: title.cowatchTitleId,
    title: title.titleKo ?? title.titleEn,
    coverAssetUrl: title.coverAssetUrl,
    start: refOf(title, startId),
    end: refOf(title, endId),
    scheduledBy,
  }
}

/** 처음 편성을 지금 기준으로 놓는다(초기화 뒤 첫 요청에서 한 번). */
function seedIfNeeded(now: number): void {
  if (seeded) return
  seeded = true
  const base = Math.floor(now / SCHEDULE_CELL_MS) * SCHEDULE_CELL_MS
  for (const seed of SEEDS) {
    const title = findTitle(seed.cowatchTitleId)
    if (title === undefined) continue
    const check = checkEpisodeRange(title.episodes, ...seed.episodes, 'NETFLIX')
    if (!check.ok) continue
    const startsAt =
      typeof seed.start === 'number'
        ? base + seed.start * MINUTE_MS
        : seed.start(base)
    slots.push(
      newSlot(
        title,
        startsAt,
        check.runtimeSec,
        seed.episodes,
        seed.scheduledBy,
        'NETFLIX',
      ),
    )
  }
  slots.sort((a, b) => a.startsAt - b.startsAt)
}

function opensAtOf(slot: MockSlot): number {
  return slot.startsAt - SCHEDULE_ROOM_OPEN_LEAD_MS
}

function statusOf(slot: MockSlot, now: number): string {
  if (now < opensAtOf(slot)) return 'SCHEDULED'
  if (now < slot.startsAt) return 'OPEN'
  if (now < slot.endsAt) return 'LIVE'
  return 'ENDED'
}

function toWire(slot: MockSlot, now: number): CowatchScheduleSlot {
  const status = statusOf(slot, now)
  return {
    slotId: slot.slotId,
    startsAt: new Date(slot.startsAt).toISOString(),
    endsAt: new Date(slot.endsAt).toISOString(),
    opensAt: new Date(opensAtOf(slot)).toISOString(),
    anime: {
      cowatchTitleId: slot.cowatchTitleId,
      title: slot.title,
      coverAssetUrl: slot.coverAssetUrl,
    },
    episodeRange: { start: { ...slot.start }, end: { ...slot.end } },
    provider: slot.provider,
    scheduledBy: slot.scheduledBy === null ? null : { ...slot.scheduledBy },
    status,
    roomId:
      status === 'OPEN' || status === 'LIVE' ? mockRoomId(slot.slotId) : null,
    deletable: slot.scheduledBy === null && now < opensAtOf(slot),
  }
}

function weekOf(now: number) {
  const weekStart = kstWeekStartOf(now)
  return { weekStart, weekEnd: weekStart + 7 * DAY_MS }
}

function problem(status: number, type: string, detail = `${type} (mock)`) {
  // `detail`은 진단용 영문이다 — 화면은 이것을 그리지 않는다.
  return HttpResponse.json({ type, title: type, status, detail }, { status })
}

const createBodySchema = z.object({
  cowatchTitleId: z.number().int(),
  episodeRange: z.object({
    startCowatchEpisodeId: z.number().int(),
    endCowatchEpisodeId: z.number().int(),
  }),
  startsAt: z.iso.datetime({ offset: true }),
  /** 없거나 null이면 넷플릭스. 다른 값은 아래에서 따로 400(`provider is invalid`)으로 거른다. */
  provider: z.unknown().optional(),
})

async function readJson(request: Request): Promise<unknown> {
  try {
    return await request.json()
  } catch {
    return null
  }
}

/* ─────────────── 테스트 도구 ─────────────── */

/** 처음 상태로 — 처음 편성은 다음 첫 요청 시각을 기준으로 다시 놓는다. */
export function resetCowatchScheduleMocks(): void {
  slots = []
  seeded = false
  nextSlotNumber = 1
}

resetCowatchScheduleMocks()

/* ─────────────── 핸들러 ─────────────── */

export const cowatchScheduleHandlers: RequestHandler[] = [
  http.get('*/v1/cowatch-schedule', () => {
    const now = Date.now()
    seedIfNeeded(now)
    const { weekStart, weekEnd } = weekOf(now)
    // 이번 주에 시작한 편성과, 지난 주에 시작해 아직 안 끝난 편성.
    const inWeek = slots.filter(
      (slot) =>
        slot.startsAt < weekEnd &&
        (slot.startsAt >= weekStart || slot.endsAt > now),
    )
    return HttpResponse.json({
      weekStart: new Date(weekStart).toISOString(),
      weekEnd: new Date(weekEnd).toISOString(),
      slots: inWeek.map((slot) => toWire(slot, now)),
    })
  }),

  http.post('*/v1/cowatch-schedule/slots', async ({ request }) => {
    const now = Date.now()
    seedIfNeeded(now)
    const parsed = createBodySchema.safeParse(await readJson(request))
    if (!parsed.success) return problem(400, 'invalid-request')
    const body = parsed.data
    const rawProvider = body.provider ?? null
    if (rawProvider !== null && !isProvider(rawProvider)) {
      return problem(400, 'invalid-request', 'provider is invalid')
    }
    const provider: Provider = rawProvider ?? 'NETFLIX'

    const startsAt = Date.parse(body.startsAt)
    if (!isStartAllowed(startsAt, now, weekOf(now))) {
      return problem(422, 'cowatch-schedule-start-invalid')
    }

    const title = findTitle(body.cowatchTitleId)
    if (title === undefined || !title.published) {
      return problem(422, 'cowatch-schedule-anime-unavailable')
    }

    const range = [
      body.episodeRange.startCowatchEpisodeId,
      body.episodeRange.endCowatchEpisodeId,
    ] as const
    const check = checkEpisodeRange(title.episodes, ...range, provider)
    if (!check.ok) {
      return problem(
        422,
        'cowatch-schedule-episode-invalid',
        check.problem === 'unlinked'
          ? `episode has no ${provider.toLowerCase()} link`
          : undefined,
      )
    }

    const endsAt = startsAt + check.runtimeSec * 1000
    const spans = slots.map((slot) => ({
      startsAt: new Date(slot.startsAt).toISOString(),
      endsAt: new Date(slot.endsAt).toISOString(),
    }))
    if (overlappingSlot(startsAt, endsAt, spans) !== undefined) {
      return problem(409, 'cowatch-schedule-slot-overlap')
    }

    const slot = newSlot(
      title,
      startsAt,
      check.runtimeSec,
      range,
      null,
      provider,
    )
    slots.push(slot)
    slots.sort((a, b) => a.startsAt - b.startsAt)
    return HttpResponse.json(toWire(slot, now), { status: 201 })
  }),

  http.delete('*/v1/cowatch-schedule/slots/:slotId', ({ params }) => {
    const now = Date.now()
    seedIfNeeded(now)
    const slot = slots.find((row) => row.slotId === params.slotId)
    if (slot === undefined) {
      return problem(404, 'cowatch-schedule-slot-not-found')
    }
    if (slot.scheduledBy !== null) {
      return problem(409, 'cowatch-schedule-slot-not-operator')
    }
    if (now >= opensAtOf(slot)) {
      return problem(409, 'cowatch-schedule-slot-opened')
    }
    slots = slots.filter((row) => row !== slot)
    return HttpResponse.json({})
  }),
]
