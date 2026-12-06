import type { AnimeTitle, EpisodeRef, RoomSummary } from '@/schemas/cowatch'

/**
 * 같이보기 방 목 고정 데이터 — 로비 목과 방 단건·입장·생성 목이 함께 읽는 공용 모듈.
 *
 * 로비에 보이는 어떤 방이든 단건 조회가 404가 되지 않으려면 목이 방을 한 벌만 가져야 한다. 그래서
 * 방 배열을 여기 한 곳에 두고, 생성 목은 `addMockRoom`으로 여기에 더한다. 테스트 사이에 새지 않게
 * `resetMockCowatchRooms`를 `test/setup.ts`가 매 테스트 뒤 부른다.
 *
 * 구성이 곧 테스트 입력이다 — 바꾸면 로비 케이스가 함께 깨진다:
 * - LIVE 30개 = 공개 26 · 비번 4. 한 페이지가 24개라 전체는 두 페이지, 공개 탭 둘째 페이지는 2개다.
 * - 진격의 거인(A1) 12개 = 공개 10(R1 포함) · 비번 2. 예시 작품(A2)은 비번방 R2 하나(가이드 없음).
 * - 장송의 프리렌은 공개방만 있다. 주술회전의 공개방 하나가 시즌 1에서 시즌 2로 걸친다.
 * - 시청자 수는 20개 방이 서로 다른 1 이상 값이고 나머지 10개(모두 공개방)는 0이다. R1이 시청자
 *   1위, 생성 시각은 R2가 가장 최근이고 R1이 그다음이다 — R1·R2는 어느 조건에서든 첫 페이지다.
 * - 편성 방은 둘이다(`MOCK_SCHEDULED_ROOMS`) — R1(시작한 편성)과 「진격 조용히 보기」(시작 전 편성)만
 *   `scheduledStartsAt`이 있고 나머지는 null이다.
 *
 * ID는 cowatch 대체 구현의 고정 데이터와 같다(R1·R2·U1·U2·작품·회차 ID).
 */

/** 방장 — U1·U2는 cowatch 대체 구현의 고정 사용자다. */
const HOSTS = {
  u1: {
    userId: '00000000-0000-7000-8000-000000000001',
    nickname: '민우',
    nicknameCode: '001233',
  },
  u2: {
    userId: '00000000-0000-7000-8000-000000000002',
    nickname: '영표',
    nicknameCode: '000412',
  },
  u3: {
    userId: '00000000-0000-7000-8000-000000000003',
    nickname: '의현',
    nicknameCode: '007781',
  },
  u5: {
    userId: '00000000-0000-7000-8000-000000000005',
    nickname: '하루',
    nicknameCode: '120034',
  },
  u6: {
    userId: '00000000-0000-7000-8000-000000000006',
    nickname: '소라',
    nicknameCode: '555001',
  },
} as const

type MockHost = (typeof HOSTS)[keyof typeof HOSTS]

interface MockAnime {
  cowatchTitleId: number
  animeId: number | null
  title: AnimeTitle
  coverAssetUrl: string | null
  /**
   * 배너용 포스터 — 서버가 응답에 싣는 값 그대로다. 목에는 배너 그림이 따로 없어, 배너가 없으면
   * 목록용 주소를 넣는 서버 규칙대로 목록용 주소를 싣는다.
   */
  bannerAssetUrl: string | null
  /** 같이보기 회차 ID = 이 값 + 시즌 안 화(시즌 하나짜리 작품) */
  episodeIdBase: number
  season: number
}

/** 진격의 거인 — TMDB 시즌 2의 1~12화, 같이보기 회차 4127~4138, 우리 가이드 작품 9. */
export const MOCK_ANIME_A1: MockAnime = {
  cowatchTitleId: 17,
  animeId: 9,
  title: { ko: '진격의 거인', en: 'Attack on Titan' },
  coverAssetUrl: '/covers/101.svg',
  bannerAssetUrl: '/covers/101.svg',
  episodeIdBase: 4126,
  season: 2,
}

/** 예시 작품 — 영어 작품명·커버·이은 가이드 작품이 없다. 회차 2301~2303. */
export const MOCK_ANIME_A2: MockAnime = {
  cowatchTitleId: 23,
  animeId: null,
  title: { ko: '예시 작품', en: null },
  coverAssetUrl: null,
  bannerAssetUrl: null,
  episodeIdBase: 2300,
  season: 1,
}

/** 공개방만 있는 작품. */
const ANIME_FRIEREN: MockAnime = {
  cowatchTitleId: 31,
  animeId: 12,
  title: { ko: '장송의 프리렌', en: "Frieren: Beyond Journey's End" },
  coverAssetUrl: '/covers/201.svg',
  bannerAssetUrl: '/covers/201.svg',
  episodeIdBase: 3100,
  season: 1,
}

/** 시즌 1·2가 있는 목 전용 작품 — 시즌을 걸치는 방을 만든다. 회차 ID는 시즌 2가 5100부터다. */
const ANIME_JUJUTSU: MockAnime = {
  cowatchTitleId: 42,
  animeId: 15,
  title: { ko: '주술회전', en: 'Jujutsu Kaisen' },
  coverAssetUrl: null,
  bannerAssetUrl: null,
  episodeIdBase: 5000,
  season: 1,
}

function episodeOf(
  anime: MockAnime,
  episode: number,
  season = anime.season,
): EpisodeRef {
  const base =
    season === anime.season ? anime.episodeIdBase : anime.episodeIdBase + 100
  return { cowatchEpisodeId: base + episode, season, episode }
}

export const MOCK_ROOM_R1_ID = 'r_00000000000070008000000000000101'
export const MOCK_ROOM_R2_ID = 'r_00000000000070008000000000000102'

interface MockRoomSeed {
  id: string
  title: string
  anime: MockAnime
  visibility: 'PUBLIC' | 'PRIVATE'
  range: [EpisodeRef, EpisodeRef]
  now: EpisodeRef | null
  host: MockHost
  viewers: number
  /** 지금으로부터 몇 분 전에 생겼는지 — 작을수록 최근. */
  minutesAgo: number
}

function roomId(n: number): string {
  return `r_000000000000700080000000000002${String(n).padStart(2, '0')}`
}

/**
 * 편성 방 — 편성표 목(`mocks/cowatch-schedule.ts`)의 LIVE·OPEN 편성이 이어진 방과 그 편성의 시작 시각
 * (방 목을 만든 시각의 분 내림에서 몇 분 뒤인가, 음수면 이미 시작). 두 목이 이 표 하나를 읽어 로비 방의
 * `scheduledStartsAt`과 편성의 `startsAt`이 같은 문자열이 된다. 나머지 방은 null이다.
 */
export const MOCK_SCHEDULED_ROOMS = {
  /** 11분 전에 시작한 편성 — R1이 이어져 LIVE다. */
  live: { roomId: MOCK_ROOM_R1_ID, startsInMinutes: -11 },
  /**
   * 40분 뒤 시작할 편성 — 봇이 시작 1시간 전에 미리 연 「진격 조용히 보기」(재생 회차가 아직 없다)가 이어져
   * OPEN이다.
   */
  open: { roomId: roomId(5), startsInMinutes: 40 },
} as const

/** 편성 시각 서식 — 서버(Java `Instant`)처럼 0인 밀리초를 빼고 UTC `Z`로 쓴다. */
export function toMockScheduleInstant(ms: number): string {
  return new Date(ms).toISOString().replace('.000Z', 'Z')
}

/** `now`(밀리초)의 분 내림에서 `startsInMinutes`분 뒤의 편성 시각. */
export function mockScheduledStartsAt(
  startsInMinutes: number,
  now: number,
): string {
  return toMockScheduleInstant(
    Math.floor(now / 60_000) * 60_000 + startsInMinutes * 60_000,
  )
}

function scheduledStartsAtOf(id: string, now: number): string | null {
  const scheduled = Object.values(MOCK_SCHEDULED_ROOMS).find(
    (room) => room.roomId === id,
  )
  return scheduled === undefined
    ? null
    : mockScheduledStartsAt(scheduled.startsInMinutes, now)
}

function seeds(): MockRoomSeed[] {
  const a1 = MOCK_ANIME_A1
  const fr = ANIME_FRIEREN
  const jj = ANIME_JUJUTSU
  return [
    // ── 진격의 거인 12개: 공개 10(R1 포함) · 비번 2
    {
      id: MOCK_ROOM_R1_ID,
      title: '진격의 거인 2기 같이 봐요',
      anime: a1,
      visibility: 'PUBLIC',
      range: [episodeOf(a1, 1), episodeOf(a1, 12)],
      now: episodeOf(a1, 5),
      host: HOSTS.u1,
      viewers: 200,
      minutesAgo: 10,
    },
    {
      id: roomId(1),
      title: '진격 정주행 달려요',
      anime: a1,
      visibility: 'PUBLIC',
      range: [episodeOf(a1, 1), episodeOf(a1, 4)],
      now: episodeOf(a1, 3),
      host: HOSTS.u3,
      viewers: 150,
      minutesAgo: 30,
    },
    {
      id: roomId(2),
      title: '조사병단 모여라',
      anime: a1,
      visibility: 'PUBLIC',
      range: [episodeOf(a1, 5), episodeOf(a1, 8)],
      now: episodeOf(a1, 6),
      host: HOSTS.u5,
      viewers: 120,
      minutesAgo: 40,
    },
    {
      id: roomId(3),
      title: '거인 입문자 환영',
      anime: a1,
      visibility: 'PUBLIC',
      range: [episodeOf(a1, 1), episodeOf(a1, 2)],
      now: episodeOf(a1, 1),
      host: HOSTS.u6,
      viewers: 95,
      minutesAgo: 50,
    },
    {
      id: roomId(4),
      title: '2기 후반부 달리기',
      anime: a1,
      visibility: 'PUBLIC',
      range: [episodeOf(a1, 9), episodeOf(a1, 12)],
      now: episodeOf(a1, 10),
      host: HOSTS.u3,
      viewers: 80,
      minutesAgo: 60,
    },
    {
      id: roomId(5),
      title: '진격 조용히 보기',
      anime: a1,
      visibility: 'PUBLIC',
      range: [episodeOf(a1, 3), episodeOf(a1, 6)],
      now: null,
      host: HOSTS.u5,
      viewers: 60,
      minutesAgo: 70,
    },
    {
      id: roomId(6),
      title: '밤샘 진격',
      anime: a1,
      visibility: 'PUBLIC',
      range: [episodeOf(a1, 1), episodeOf(a1, 12)],
      now: episodeOf(a1, 7),
      host: HOSTS.u6,
      viewers: 0,
      minutesAgo: 80,
    },
    {
      id: roomId(7),
      title: '진격 수다방',
      anime: a1,
      visibility: 'PUBLIC',
      range: [episodeOf(a1, 2), episodeOf(a1, 5)],
      now: episodeOf(a1, 2),
      host: HOSTS.u3,
      viewers: 0,
      minutesAgo: 90,
    },
    {
      id: roomId(8),
      title: '진격 한 편씩',
      anime: a1,
      visibility: 'PUBLIC',
      range: [episodeOf(a1, 4), episodeOf(a1, 4)],
      now: episodeOf(a1, 4),
      host: HOSTS.u5,
      viewers: 0,
      minutesAgo: 100,
    },
    {
      id: roomId(9),
      title: '진격 재탕',
      anime: a1,
      visibility: 'PUBLIC',
      range: [episodeOf(a1, 6), episodeOf(a1, 9)],
      now: episodeOf(a1, 8),
      host: HOSTS.u6,
      viewers: 0,
      minutesAgo: 110,
    },
    {
      id: roomId(10),
      title: '진격 친구들끼리',
      anime: a1,
      visibility: 'PRIVATE',
      range: [episodeOf(a1, 1), episodeOf(a1, 3)],
      now: episodeOf(a1, 2),
      host: HOSTS.u3,
      viewers: 45,
      minutesAgo: 120,
    },
    {
      id: roomId(11),
      title: '진격 스터디',
      anime: a1,
      visibility: 'PRIVATE',
      range: [episodeOf(a1, 7), episodeOf(a1, 10)],
      now: episodeOf(a1, 7),
      host: HOSTS.u5,
      viewers: 12,
      minutesAgo: 130,
    },
    // ── 예시 작품: 비번방 R2(가이드 없음)
    {
      id: MOCK_ROOM_R2_ID,
      title: '예시 작품 비번방',
      anime: MOCK_ANIME_A2,
      visibility: 'PRIVATE',
      range: [episodeOf(MOCK_ANIME_A2, 1), episodeOf(MOCK_ANIME_A2, 3)],
      now: null,
      host: HOSTS.u2,
      viewers: 5,
      minutesAgo: 1,
    },
    // ── 장송의 프리렌 9개: 모두 공개
    {
      id: roomId(12),
      title: '프리렌 정주행',
      anime: fr,
      visibility: 'PUBLIC',
      range: [episodeOf(fr, 1), episodeOf(fr, 10)],
      now: episodeOf(fr, 4),
      host: HOSTS.u6,
      viewers: 110,
      minutesAgo: 140,
    },
    {
      id: roomId(13),
      title: '힘멜 추억하기',
      anime: fr,
      visibility: 'PUBLIC',
      range: [episodeOf(fr, 11), episodeOf(fr, 20)],
      now: episodeOf(fr, 12),
      host: HOSTS.u3,
      viewers: 70,
      minutesAgo: 150,
    },
    {
      id: roomId(14),
      title: '프리렌 1급 마법사 시험',
      anime: fr,
      visibility: 'PUBLIC',
      range: [episodeOf(fr, 18), episodeOf(fr, 26)],
      now: episodeOf(fr, 19),
      host: HOSTS.u5,
      viewers: 55,
      minutesAgo: 160,
    },
    {
      id: roomId(15),
      title: '느긋하게 프리렌',
      anime: fr,
      visibility: 'PUBLIC',
      range: [episodeOf(fr, 1), episodeOf(fr, 4)],
      now: episodeOf(fr, 1),
      host: HOSTS.u6,
      viewers: 40,
      minutesAgo: 170,
    },
    {
      id: roomId(16),
      title: '프리렌 처음 봐요',
      anime: fr,
      visibility: 'PUBLIC',
      range: [episodeOf(fr, 1), episodeOf(fr, 2)],
      now: episodeOf(fr, 1),
      host: HOSTS.u3,
      viewers: 30,
      minutesAgo: 180,
    },
    {
      id: roomId(17),
      title: '프리렌 후반부',
      anime: fr,
      visibility: 'PUBLIC',
      range: [episodeOf(fr, 20), episodeOf(fr, 28)],
      now: episodeOf(fr, 22),
      host: HOSTS.u5,
      viewers: 20,
      minutesAgo: 190,
    },
    {
      id: roomId(18),
      title: '프리렌 새벽 감상',
      anime: fr,
      visibility: 'PUBLIC',
      range: [episodeOf(fr, 5), episodeOf(fr, 8)],
      now: episodeOf(fr, 5),
      host: HOSTS.u6,
      viewers: 0,
      minutesAgo: 200,
    },
    {
      id: roomId(19),
      title: '프리렌 한 화만',
      anime: fr,
      visibility: 'PUBLIC',
      range: [episodeOf(fr, 9), episodeOf(fr, 9)],
      now: episodeOf(fr, 9),
      host: HOSTS.u3,
      viewers: 0,
      minutesAgo: 210,
    },
    {
      id: roomId(20),
      title: '페른과 슈타르크',
      anime: fr,
      visibility: 'PUBLIC',
      range: [episodeOf(fr, 13), episodeOf(fr, 16)],
      now: episodeOf(fr, 14),
      host: HOSTS.u5,
      viewers: 0,
      minutesAgo: 220,
    },
    // ── 주술회전 8개: 공개 7(시즌을 걸치는 방 포함) · 비번 1
    {
      id: roomId(21),
      title: '주술회전 1기에서 2기로',
      anime: jj,
      visibility: 'PUBLIC',
      range: [episodeOf(jj, 5, 1), episodeOf(jj, 4, 2)],
      now: episodeOf(jj, 3, 2),
      host: HOSTS.u6,
      viewers: 100,
      minutesAgo: 230,
    },
    {
      id: roomId(22),
      title: '주술회전 1기',
      anime: jj,
      visibility: 'PUBLIC',
      range: [episodeOf(jj, 1), episodeOf(jj, 4)],
      now: episodeOf(jj, 3),
      host: HOSTS.u3,
      viewers: 90,
      minutesAgo: 240,
    },
    {
      id: roomId(23),
      title: '고죠 선생 보러',
      anime: jj,
      visibility: 'PUBLIC',
      range: [episodeOf(jj, 6), episodeOf(jj, 9)],
      now: episodeOf(jj, 7),
      host: HOSTS.u5,
      viewers: 50,
      minutesAgo: 250,
    },
    {
      id: roomId(24),
      title: '주술 교류회편',
      anime: jj,
      visibility: 'PUBLIC',
      range: [episodeOf(jj, 10), episodeOf(jj, 13)],
      now: episodeOf(jj, 11),
      host: HOSTS.u6,
      viewers: 25,
      minutesAgo: 260,
    },
    {
      id: roomId(25),
      title: '주술회전 끝까지',
      anime: jj,
      visibility: 'PUBLIC',
      range: [episodeOf(jj, 14), episodeOf(jj, 24)],
      now: episodeOf(jj, 15),
      host: HOSTS.u3,
      viewers: 0,
      minutesAgo: 270,
    },
    {
      id: roomId(26),
      title: '주술 한밤중',
      anime: jj,
      visibility: 'PUBLIC',
      range: [episodeOf(jj, 2), episodeOf(jj, 3)],
      now: episodeOf(jj, 2),
      host: HOSTS.u5,
      viewers: 0,
      minutesAgo: 280,
    },
    {
      id: roomId(27),
      title: '주술 정주행 마라톤',
      anime: jj,
      visibility: 'PUBLIC',
      range: [episodeOf(jj, 1), episodeOf(jj, 24)],
      now: episodeOf(jj, 1),
      host: HOSTS.u6,
      viewers: 0,
      minutesAgo: 290,
    },
    {
      id: roomId(28),
      title: '주술 비밀 감상회',
      anime: jj,
      visibility: 'PRIVATE',
      range: [episodeOf(jj, 5), episodeOf(jj, 8)],
      now: episodeOf(jj, 5),
      host: HOSTS.u3,
      viewers: 8,
      minutesAgo: 300,
    },
  ]
}

function toSummary(seed: MockRoomSeed, now: number): RoomSummary {
  return {
    roomId: seed.id,
    title: seed.title,
    status: 'LIVE',
    visibility: seed.visibility,
    anime: {
      cowatchTitleId: seed.anime.cowatchTitleId,
      animeId: seed.anime.animeId,
      title: seed.anime.title,
      coverAssetUrl: seed.anime.coverAssetUrl,
      bannerAssetUrl: seed.anime.bannerAssetUrl,
    },
    episodeRange: { start: seed.range[0], end: seed.range[1] },
    nowEpisode: seed.now,
    host: seed.host,
    viewerCount: seed.viewers,
    createdAt: new Date(now - seed.minutesAgo * 60_000).toISOString(),
    endedAt: null,
    scheduledStartsAt: scheduledStartsAtOf(seed.id, now),
    // 고정 방은 모두 넷플릭스 방이다(cowatch-api 대체 구현 R1~R3와 같다).
    provider: 'NETFLIX',
  }
}

function initialRooms(now: number): RoomSummary[] {
  return seeds().map((seed) => toSummary(seed, now))
}

let roomsBuiltAt = Date.now()
let mockCowatchRooms: RoomSummary[] = initialRooms(roomsBuiltAt)

/** 지금 목에 있는 방 전부 — 로비·단건·입장 목이 읽는다. 돌려준 배열을 고치지 않는다. */
export function getMockCowatchRooms(): readonly RoomSummary[] {
  return mockCowatchRooms
}

/** 지금 방 목을 만든 시각(밀리초) — 편성표 목이 이 시각을 기준으로 편성을 놓는다. */
export function getMockRoomsBuiltAt(): number {
  return roomsBuiltAt
}

/**
 * 생성 목이 부른다 — 시청자 0·생성 시각 지금으로 더한다. 편성 방이 아니다. 방 OTT(`provider`)는 받은 값 그대로다
 * (시험은 TVING 방을 이것으로 더한다).
 */
export function addMockRoom(
  room: Omit<
    RoomSummary,
    | 'viewerCount'
    | 'createdAt'
    | 'status'
    | 'endedAt'
    | 'scheduledStartsAt'
    | 'provider'
  > & { provider: string },
): RoomSummary {
  const added: RoomSummary = {
    ...room,
    status: 'LIVE',
    viewerCount: 0,
    createdAt: new Date().toISOString(),
    endedAt: null,
    scheduledStartsAt: null,
  }
  mockCowatchRooms = [...mockCowatchRooms, added]
  return added
}

/** dev 전용(`mocks/browser.ts`) — 「열린 방 없음」 로비를 보려고 목 방을 모두 비운다. 그 뒤 만든 방은 그대로 더해진다. */
export function clearMockCowatchRooms(): void {
  mockCowatchRooms = []
}

export function resetMockCowatchRooms(): void {
  roomsBuiltAt = Date.now()
  mockCowatchRooms = initialRooms(roomsBuiltAt)
}
