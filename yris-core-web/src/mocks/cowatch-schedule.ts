import { z } from 'zod'
import type { OttProvider } from '@/lib/cowatch-ott'
import {
  MOCK_COWATCH_TITLES,
  MOCK_REQUESTER,
  mockCowatchTitleCover,
  mockCowatchTitles,
  type MockCowatchEpisode,
  type MockCowatchTitle,
} from '@/mocks/cowatch-catalog'
import {
  MOCK_SCHEDULED_ROOMS,
  getMockRoomsBuiltAt,
  mockScheduledStartsAt,
  toMockScheduleInstant,
} from '@/mocks/cowatch-rooms'
import type { EpisodeRange, EpisodeRef, RoomAnime } from '@/schemas/cowatch'
import type { ScheduleSlot, WeekSchedule } from '@/schemas/cowatch-schedule'

/**
 * 같이보기 편성표 목 — 이번 주 편성 고정 데이터와 편성하기 규칙. 핸들러는 `mocks/handlers.ts`에 있다.
 *
 * 편성은 지금 기준으로 놓아 dev 화면이 언제 열어도 이번 주가 보인다. 기준 시각은 방 목을 만든 시각
 * (`getMockRoomsBuiltAt`)이라 LIVE·OPEN 편성의 시작 시각이 로비 방의 `scheduledStartsAt`과 같은 문자열이다.
 * 테스트는 `buildMockWeekSchedule(now)`로 고정 시각의 편성표를 만들어 `server.use()`로 덮는다.
 *
 * 작품·회차는 작품 목(`mocks/cowatch-catalog.ts`)의 진격의 거인(A1)·예시 작품(A2)만 쓴다 — 편성하기 목이
 * 같은 작품 목으로 검사해 회차 ID·러닝타임이 맞는다. 구성:
 * - LIVE 1(11분 전 시작, R1)·OPEN 1(40분 뒤 시작, 「진격 조용히 보기」 — 봇 방은 시작 1시간 전에 열린다) — 지금
 *   기준이라 30분 단위가 아니다.
 *   R1의 회차 범위(1~12화)는 편성(1화)과 다르다. 로비 목 구성을 지키려고 둔 목의 차이다.
 * - 이번 주 칸 7개(KST 30분 단위) — 끝났으면 ENDED, 아니면 SCHEDULED. LIVE·OPEN 편성과 겹치는 칸은 뺀다.
 *   운영 편성(`scheduledBy: null`), 닉네임을 못 읽은 편성, 다음 주로 넘어가는 편성(일 23:30)이 하나씩 있다.
 * - 목 요청자(U3, dev 목 토큰의 `sub`)의 편성이 금 21:00에 하나 있다(내 편성) — 그래서 편성하기는
 *   `slot-limit`이고, 그 편성을 취소하면 자리가 돌아와 한 번 더 받는다. 편성자 uid는 방 목의 방장과 같다.
 */

const MINUTE_MS = 60_000
const DAY_MS = 24 * 60 * MINUTE_MS
const WEEK_MS = 7 * DAY_MS
const KST_OFFSET_MS = 9 * 60 * MINUTE_MS
/** 편성 시작은 지금부터 이만큼보다 더 남아야 한다 — 정확히 5분이면 거절. */
const MIN_LEAD_MS = 5 * MINUTE_MS
/** 회차 러닝타임 합의 상한(3시간). */
const MAX_RUNTIME_SEC = 10_800
/** 취소는 시작 − 이 값 전까지만 받는다(봇이 방을 여는 때). */
const CANCEL_CLOSES_BEFORE_MS = 60 * MINUTE_MS

const A1_ID = 17
const A2_ID = 23

interface MockSlotSeed {
  cowatchTitleId: number
  /** 시작·끝 같이보기 회차 ID. */
  episodes: readonly [number, number]
  scheduledBy: ScheduleSlot['scheduledBy']
}

/** 지금 기준 편성 — 방이 이어져 있다. LIVE가 끝나고 25분 뒤에 OPEN이 시작한다. */
const LINKED_SEEDS: readonly (MockSlotSeed & {
  scheduled: { roomId: string; startsInMinutes: number }
})[] = [
  {
    // 1화(26분)
    scheduled: MOCK_SCHEDULED_ROOMS.live,
    cowatchTitleId: A1_ID,
    episodes: [4127, 4127],
    scheduledBy: member(1, '민우', '001233'),
  },
  {
    // 3~6화 — 이어진 방의 회차 범위와 같다.
    scheduled: MOCK_SCHEDULED_ROOMS.open,
    cowatchTitleId: A1_ID,
    episodes: [4129, 4132],
    scheduledBy: member(6, '소라', '555001'),
  },
]

const DAY_MINUTES = 24 * 60

/** 이번 주 칸 — 월요일 00:00 KST부터 몇 분 뒤에 시작하는가. 편성자는 서로 다르다(한 사람당 한 주 1개). */
const WEEK_SEEDS: readonly (MockSlotSeed & { weekMinute: number })[] = [
  {
    // 월 21:00, 1~2화
    weekMinute: 21 * 60,
    cowatchTitleId: A1_ID,
    episodes: [4127, 4128],
    scheduledBy: member(2, '영표', '000412'),
  },
  {
    // 화 22:30 — 가이드·영어 작품명·포스터가 없는 작품
    weekMinute: DAY_MINUTES + 22 * 60 + 30,
    cowatchTitleId: A2_ID,
    episodes: [2301, 2301],
    scheduledBy: member(5, '하루', '120034'),
  },
  {
    // 수 20:00 — 운영 편성
    weekMinute: 2 * DAY_MINUTES + 20 * 60,
    cowatchTitleId: A1_ID,
    episodes: [4129, 4130],
    scheduledBy: null,
  },
  {
    // 목 21:00, 5~8화(1시간 44분)
    weekMinute: 3 * DAY_MINUTES + 21 * 60,
    cowatchTitleId: A1_ID,
    episodes: [4131, 4134],
    scheduledBy: member(7, '유나', '412907'),
  },
  {
    // 토 19:30 — 닉네임을 못 읽은 편성
    weekMinute: 5 * DAY_MINUTES + 19 * 60 + 30,
    cowatchTitleId: A1_ID,
    episodes: [4135, 4138],
    scheduledBy: member(8, null, null),
  },
  {
    // 일 23:30 — 다음 주 월 00:22에 끝난다
    weekMinute: 6 * DAY_MINUTES + 23 * 60 + 30,
    cowatchTitleId: A1_ID,
    episodes: [4127, 4128],
    scheduledBy: member(9, '태오', '030118'),
  },
  {
    // 금 21:00~21:52, 1~2화 — 목 요청자(U3)의 편성(내 편성)
    weekMinute: 4 * DAY_MINUTES + 21 * 60,
    cowatchTitleId: A1_ID,
    episodes: [4127, 4128],
    scheduledBy: { ...MOCK_REQUESTER },
  },
]

/** `now`(밀리초)가 속한 주의 월요일 00:00 KST. */
function weekStartOf(now: number): number {
  const kst = new Date(now + KST_OFFSET_MS)
  const daysSinceMonday = (kst.getUTCDay() + 6) % 7
  const kstMidnight = Date.UTC(
    kst.getUTCFullYear(),
    kst.getUTCMonth(),
    kst.getUTCDate(),
  )
  return kstMidnight - daysSinceMonday * DAY_MS - KST_OFFSET_MS
}

function mockSlotId(n: number): string {
  return `01930000-0000-7000-8000-${String(n).padStart(12, '0')}`
}

/** 디스코드 이벤트 ID — 디스코드 ID(snowflake) 꼴의 숫자 문자열. 고정 편성은 모두 이벤트가 있다. */
function mockDiscordEventId(n: number): string {
  return `130000000000000${String(n).padStart(4, '0')}`
}

/** 편성한 회원 — uid는 방 목의 고정 사용자 꼴(U1·U2·U5·U6은 같은 사람)이다. */
function member(
  n: number,
  nickname: string | null,
  nicknameCode: string | null,
): NonNullable<ScheduleSlot['scheduledBy']> {
  return {
    userId: `00000000-0000-7000-8000-${String(n).padStart(12, '0')}`,
    nickname,
    nicknameCode,
  }
}

type SlotPlan =
  | {
      ok: true
      anime: RoomAnime
      episodeRange: EpisodeRange
      runtimeSec: number
      provider: OttProvider
    }
  | { ok: false; type: 'anime-not-supported' | 'episode-range-invalid' }

function refOf(season: number, episode: MockCowatchEpisode): EpisodeRef {
  return {
    cowatchEpisodeId: episode.cowatchEpisodeId,
    season,
    episode: episode.number,
  }
}

/** 회차의 편성 OTT 길이 — 링크 길이, 없으면 회차 길이. 링크가 없으면 null(편성할 수 없음). */
function linkRuntimeOf(
  episode: MockCowatchEpisode,
  provider: OttProvider,
): number | null {
  const link = episode.links.find(
    (candidate) => candidate.provider === provider,
  )
  return link === undefined ? null : (link.runtimeSec ?? episode.runtimeSec)
}

/**
 * 작품·회차 범위 검사 — 작품이 없으면 `anime-not-supported`. 회차가 없거나 끝이 시작보다 앞이거나, 범위 안에
 * 편성 OTT 링크가 없거나 러닝타임을 모르는 회차가 있거나, 합이 3시간을 넘으면 `episode-range-invalid`. 길이는
 * 편성 OTT 링크 길이로 센다(SD-23).
 */
function planOf(
  titles: readonly MockCowatchTitle[],
  cowatchTitleId: number,
  startId: number,
  endId: number,
  provider: OttProvider = 'NETFLIX',
): SlotPlan {
  const title = titles.find(
    (candidate) => candidate.cowatchTitleId === cowatchTitleId,
  )
  if (title === undefined) return { ok: false, type: 'anime-not-supported' }
  const ordered = title.seasons.flatMap((season) =>
    season.episodes.map((episode) => ({ season: season.number, episode })),
  )
  const start = ordered.findIndex(
    ({ episode }) => episode.cowatchEpisodeId === startId,
  )
  const end = ordered.findIndex(
    ({ episode }) => episode.cowatchEpisodeId === endId,
  )
  const range = ordered.slice(start, end + 1)
  const first = range[0]
  const last = range[range.length - 1]
  const runtimeSec = range.reduce(
    (sum, { episode }) => sum + (linkRuntimeOf(episode, provider) ?? 0),
    0,
  )
  if (
    start === -1 ||
    end === -1 ||
    first === undefined ||
    last === undefined ||
    range.some(({ episode }) => linkRuntimeOf(episode, provider) === null) ||
    runtimeSec > MAX_RUNTIME_SEC
  ) {
    return { ok: false, type: 'episode-range-invalid' }
  }
  // 배너가 없으면 서버가 목록용 주소를 넣는다 — 방 목과 같다.
  const cover = mockCowatchTitleCover(title.cowatchTitleId)
  return {
    ok: true,
    anime: {
      cowatchTitleId: title.cowatchTitleId,
      animeId: title.animeId,
      title: title.title,
      coverAssetUrl: cover,
      bannerAssetUrl: cover,
    },
    episodeRange: {
      start: refOf(first.season, first.episode),
      end: refOf(last.season, last.episode),
    },
    runtimeSec,
    provider,
  }
}

/** 고정 데이터의 계획 — 작품 목과 어긋나면 목을 고쳐야 하므로 던진다. */
function seedPlanOf(seed: MockSlotSeed) {
  const plan = planOf(
    MOCK_COWATCH_TITLES,
    seed.cowatchTitleId,
    ...seed.episodes,
  )
  if (!plan.ok) {
    throw new Error(`편성표 목 고정 데이터가 작품 목과 어긋난다: ${plan.type}`)
  }
  return plan
}

function toSlot(
  slotId: string,
  startsAt: number,
  plan: Extract<SlotPlan, { ok: true }>,
  scheduledBy: ScheduleSlot['scheduledBy'],
  status: string,
  roomId: string | null,
  discordEventId: string | null,
): ScheduleSlot {
  return {
    slotId,
    startsAt: toMockScheduleInstant(startsAt),
    endsAt: toMockScheduleInstant(startsAt + plan.runtimeSec * 1000),
    anime: plan.anime,
    episodeRange: plan.episodeRange,
    scheduledBy,
    status,
    roomId,
    discordEventId,
    provider: plan.provider,
  }
}

function overlaps(a: ScheduleSlot, b: ScheduleSlot): boolean {
  return (
    Date.parse(a.startsAt) < Date.parse(b.endsAt) &&
    Date.parse(b.startsAt) < Date.parse(a.endsAt)
  )
}

function byStartsAt(a: ScheduleSlot, b: ScheduleSlot): number {
  return Date.parse(a.startsAt) - Date.parse(b.startsAt)
}

/**
 * `now`가 속한 주(KST)의 편성표 — 고정 시각을 주면 결정적이다. 서버 조회 규칙대로 이번 주에 시작했거나
 * 아직 안 끝난 편성 중 다음 주 월요일 전에 시작한 것만 시작 시각 순으로 담는다.
 */
export function buildMockWeekSchedule(now: Date): WeekSchedule {
  const nowMs = now.getTime()
  const weekStart = weekStartOf(nowMs)
  const weekEnd = weekStart + WEEK_MS
  const linked = LINKED_SEEDS.map((seed, index) => {
    const startsAt = Date.parse(
      mockScheduledStartsAt(seed.scheduled.startsInMinutes, nowMs),
    )
    return toSlot(
      mockSlotId(index + 1),
      startsAt,
      seedPlanOf(seed),
      seed.scheduledBy,
      startsAt <= nowMs ? 'LIVE' : 'OPEN',
      seed.scheduled.roomId,
      mockDiscordEventId(index + 1),
    )
  })
  const unlinked = WEEK_SEEDS.map((seed, index) => {
    const startsAt = weekStart + seed.weekMinute * MINUTE_MS
    const plan = seedPlanOf(seed)
    const endsAt = startsAt + plan.runtimeSec * 1000
    return toSlot(
      mockSlotId(index + 11),
      startsAt,
      plan,
      seed.scheduledBy,
      endsAt <= nowMs ? 'ENDED' : 'SCHEDULED',
      null,
      mockDiscordEventId(index + 11),
    )
  }).filter((slot) => !linked.some((other) => overlaps(slot, other)))
  return {
    weekStart: toMockScheduleInstant(weekStart),
    weekEnd: toMockScheduleInstant(weekEnd),
    slots: [...linked, ...unlinked]
      .filter((slot) => {
        const startsAt = Date.parse(slot.startsAt)
        return (
          (startsAt >= weekStart || Date.parse(slot.endsAt) > nowMs) &&
          startsAt < weekEnd
        )
      })
      .sort(byStartsAt),
  }
}

let mockSchedule: WeekSchedule | null = null

/** 지금 목의 편성표 — 처음 읽을 때 방 목을 만든 시각 기준으로 만든다. */
export function getMockWeekSchedule(): WeekSchedule {
  mockSchedule ??= buildMockWeekSchedule(new Date(getMockRoomsBuiltAt()))
  return mockSchedule
}

export function resetMockSchedule(): void {
  mockSchedule = null
}

/**
 * 목 요청자(U3)가 그 주(시작 시각의 주)에 이미 편성했는가 — 한 사람당 한 주 1개. 취소한 편성은 편성표에서
 * 빠지므로 취소하면 자리가 돌아온다.
 */
function isRequesterWeekTaken(
  slots: readonly ScheduleSlot[],
  startsAt: number,
): boolean {
  const week = weekStartOf(startsAt)
  return slots.some(
    (slot) =>
      slot.scheduledBy?.userId === MOCK_REQUESTER.userId &&
      weekStartOf(Date.parse(slot.startsAt)) === week,
  )
}

const createSlotBodySchema = z.object({
  cowatchTitleId: z.number().int(),
  episodeRange: z.object({
    startCowatchEpisodeId: z.number().int(),
    endCowatchEpisodeId: z.number().int(),
  }),
  startsAt: z.iso.datetime({ offset: true }),
  // 없거나 null이면 넷플릭스, 아는 값 밖이면 400(SPEC-FDH-409-cowatch-api §3.5, cowatch-extension#66).
  provider: z.enum(['NETFLIX', 'TVING', 'COUPANG_PLAY']).nullable().optional(),
})

export type MockScheduleOutcome =
  | { kind: 'created'; slot: ScheduleSlot }
  | { kind: 'rejected'; status: 400 | 409 | 422; type: string }

/**
 * 시작 시각 규칙 — KST 30분 단위(초·소수 초 0), 지금부터 5분 넘게 남음, 이번 주 안. KST는 UTC와 정시
 * 차이라 UTC 밀리초로 30분 단위를 봐도 같다.
 */
function isValidStart(raw: string, startsAt: number, now: number): boolean {
  return (
    !/\.\d*[1-9]/.test(raw) &&
    startsAt % (30 * MINUTE_MS) === 0 &&
    startsAt - now > MIN_LEAD_MS &&
    startsAt < weekStartOf(now) + WEEK_MS
  )
}

/**
 * `POST /v1/schedule/slots` 목 — 401(토큰 없음)은 핸들러가 먼저 본다. 시스템 계정 403은 흉내 내지 않는다
 * (목은 토큰 내용을 읽지 않는다 — 테스트가 `server.use()`로 덮는다). 그 뒤는 계약 순서다: 400 → 시작 시각 →
 * 작품·회차 → 한 주 1개 → 겹침. 받으면 목 요청자의 편성으로 편성표에 더한다.
 */
export function addMockScheduleSlot(
  body: unknown,
  now: Date = new Date(),
): MockScheduleOutcome {
  const parsed = createSlotBodySchema.safeParse(body)
  if (!parsed.success) {
    return { kind: 'rejected', status: 400, type: 'invalid-request' }
  }
  const { cowatchTitleId, episodeRange, startsAt: raw } = parsed.data
  const provider = parsed.data.provider ?? 'NETFLIX'
  const startsAt = Date.parse(raw)
  if (!isValidStart(raw, startsAt, now.getTime())) {
    return { kind: 'rejected', status: 422, type: 'slot-start-invalid' }
  }
  const plan = planOf(
    mockCowatchTitles(),
    cowatchTitleId,
    episodeRange.startCowatchEpisodeId,
    episodeRange.endCowatchEpisodeId,
    provider,
  )
  if (!plan.ok) return { kind: 'rejected', status: 422, type: plan.type }
  const schedule = getMockWeekSchedule()
  if (isRequesterWeekTaken(schedule.slots, startsAt)) {
    return { kind: 'rejected', status: 409, type: 'slot-limit' }
  }
  const slot = toSlot(
    crypto.randomUUID(),
    startsAt,
    plan,
    { ...MOCK_REQUESTER },
    'SCHEDULED',
    null,
    // 이벤트는 맞추기 작업이 다음 회차에 만든다 — 막 편성한 편성은 아직 없다.
    null,
  )
  if (schedule.slots.some((other) => overlaps(slot, other))) {
    return { kind: 'rejected', status: 409, type: 'slot-overlap' }
  }
  mockSchedule = {
    ...schedule,
    slots: [...schedule.slots, slot].sort(byStartsAt),
  }
  return { kind: 'created', slot }
}

export type MockCancelOutcome =
  | { kind: 'cancelled' }
  | { kind: 'rejected'; status: 403 | 404 | 409; type: string }

/**
 * `DELETE /v1/schedule/slots/{slotId}` 목(편성표 계약 v2) — 401(토큰 없음)은 핸들러가 먼저 보고, 요청자는 늘
 * 목 요청자(U3)다. 그 뒤는 계약 순서다: 없는 편성 404 → 남의·운영 편성 403 → 방이 이어졌거나 시작 1시간
 * 안 409. 받으면 편성표에서 빼서 목 요청자의 그 주 자리가 돌아온다.
 */
export function cancelMockScheduleSlot(
  slotId: string,
  now: Date = new Date(),
): MockCancelOutcome {
  const schedule = getMockWeekSchedule()
  const slot = schedule.slots.find((candidate) => candidate.slotId === slotId)
  if (slot === undefined) {
    return { kind: 'rejected', status: 404, type: 'schedule-slot-not-found' }
  }
  if (slot.scheduledBy?.userId !== MOCK_REQUESTER.userId) {
    return { kind: 'rejected', status: 403, type: 'slot-not-owner' }
  }
  if (
    slot.roomId !== null ||
    slot.status === 'OPEN' ||
    slot.status === 'LIVE' ||
    now.getTime() >= Date.parse(slot.startsAt) - CANCEL_CLOSES_BEFORE_MS
  ) {
    return { kind: 'rejected', status: 409, type: 'slot-cancel-closed' }
  }
  mockSchedule = {
    ...schedule,
    slots: schedule.slots.filter((candidate) => candidate.slotId !== slotId),
  }
  return { kind: 'cancelled' }
}
