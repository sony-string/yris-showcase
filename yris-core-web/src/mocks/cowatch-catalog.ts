import { isOttProvider, type OttProvider } from '@/lib/cowatch-ott'
import { MOCK_ROOM_R1_ID } from '@/mocks/cowatch-rooms'
import type {
  CowatchTitleDetail,
  RoomSnapshot,
  RoomSummary,
} from '@/schemas/cowatch'

/**
 * 같이보기 작품 목록·상세와 방 스냅샷 목 — cowatch 대체 구현의 고정 데이터와 같은 값을 쓴다.
 *
 * 작품은 둘이다(계약 고정 데이터 값): 진격의 거인(A1 — 같이보기 작품 17, 이은 우리 작품 9, TMDB 시즌
 * 2의 1~12화, 회차 4127~4138, 이은 우리 회차 5127~5138, 러닝타임 모두 1,560초, 넷플릭스·TVING 링크 모두 있음)과
 * 예시 작품(A2 — 23, 이은 우리 작품·회차 없음, 시즌 1의 1~3화, 회차 2301~2303, 2화 링크 없음, 3화
 * 러닝타임 없음, 넷플릭스만). 두 작품 밖의 상세는 404다.
 *
 * 목 작품은 와이어 모양으로 둔다(SPEC-FDH-409-web §3.11) — 회차에 `links`(영상 코드·주소·구간 포함)와 넷플릭스 옛
 * 칸이 함께 있다. 시험은 {@link setMockCowatchTitle}로 작품을 더하거나 바꾸고, 매 시험 뒤 `test/setup.ts`가
 * {@link resetMockCowatchTitles}로 되돌린다. 작품 상세·방 만들기·편성 목이 모두 이 목록을 읽는다.
 */

/** 와이어 링크 한 행 — cowatch-api 작품 조회의 `links[]`(SPEC-FDH-409-cowatch-api §3.3). */
export interface MockOttLink {
  provider: string
  videoId: string
  url: string
  runtimeSec: number | null
  openingSec: [number, number] | null
  recapSec: [number, number] | null
}

/** 와이어 회차 — 옛 칸은 넷플릭스 링크에서 채운다(한 릴리스, LD-4). */
export interface MockCowatchEpisode {
  cowatchEpisodeId: number
  episodeId: number | null
  number: number
  netflixVideoId: string | null
  netflixUrl: string | null
  urlStatus: string
  runtimeSec: number | null
  links: MockOttLink[]
}

export interface MockCowatchTitle extends Omit<CowatchTitleDetail, 'seasons'> {
  seasons: { number: number; episodes: MockCowatchEpisode[] }[]
}

/**
 * OTT 시청 주소 — 영상 코드를 머리와 꼬리 사이에 넣는다(SPEC-FDH-409-cowatch-api §3.9). 쿠팡플레이는
 * `https://www.coupangplay.com/play/<회차 UUID>/episode`다(cowatch-extension#66 계약 §2).
 */
const OTT_WATCH_URL: Record<OttProvider, { head: string; tail: string }> = {
  NETFLIX: { head: 'https://www.netflix.com/watch/', tail: '' },
  TVING: { head: 'https://www.tving.com/player/', tail: '' },
  COUPANG_PLAY: { head: 'https://www.coupangplay.com/play/', tail: '/episode' },
}

/** 쿠팡플레이 목 회차 코드 — 회차 ID로 만든 소문자 UUID 모양(계약 §2 식을 지킨다). */
export function mockCoupangPlayVideoId(cowatchEpisodeId: number): string {
  return `00000000-0000-4000-8000-${String(cowatchEpisodeId).padStart(12, '0')}`
}

/** 링크 한 행 — 구간이 없으면 null이다. */
export function mockOttLink(
  provider: OttProvider,
  videoId: string,
  runtimeSec: number | null,
  openingSec: [number, number] | null = null,
): MockOttLink {
  const { head, tail } = OTT_WATCH_URL[provider]
  return {
    provider,
    videoId,
    url: `${head}${videoId}${tail}`,
    runtimeSec,
    openingSec,
    recapSec: null,
  }
}

/** 링크로 와이어 회차를 만든다 — 옛 칸은 넷플릭스 링크에서 채운다(없으면 null·`MISSING`). */
export function mockEpisode(
  cowatchEpisodeId: number,
  number: number,
  runtimeSec: number | null,
  links: MockOttLink[],
  episodeId: number | null = null,
): MockCowatchEpisode {
  const netflix = links.find((link) => link.provider === 'NETFLIX')
  return {
    cowatchEpisodeId,
    episodeId,
    number,
    netflixVideoId: netflix?.videoId ?? null,
    netflixUrl: netflix?.url ?? null,
    urlStatus: netflix === undefined ? 'MISSING' : 'OK',
    runtimeSec,
    links,
  }
}

interface EpisodeOptions {
  /** 링크가 없는 화. */
  missing?: number[]
  /** 이은 우리 회차 ID의 기준값 — 없으면 이은 회차가 없다. */
  episodeIdBase?: number
  /** 러닝타임을 모르는 화. */
  noRuntime?: number[]
  /** 화마다 넷플릭스 뒤에 붙일 TVING 링크 — 없으면 넷플릭스만. */
  tving?: (number: number) => MockOttLink
  /** 화마다 TVING 뒤에 붙일 쿠팡플레이 링크 — 없으면 붙이지 않는다. */
  coupangPlay?: (number: number) => MockOttLink
}

/** 넷플릭스 링크(`8004<회차 ID>`, 길이는 회차 값)를 단 회차들. */
function episodes(
  base: number,
  count: number,
  {
    missing = [],
    episodeIdBase,
    noRuntime = [],
    tving,
    coupangPlay,
  }: EpisodeOptions = {},
): MockCowatchEpisode[] {
  return Array.from({ length: count }, (_, index) => {
    const number = index + 1
    const id = base + number
    const runtimeSec = noRuntime.includes(number) ? null : 1_560
    const links = missing.includes(number)
      ? []
      : [
          mockOttLink('NETFLIX', `8004${id}`, runtimeSec),
          ...(tving === undefined ? [] : [tving(number)]),
          ...(coupangPlay === undefined ? [] : [coupangPlay(number)]),
        ]
    return mockEpisode(
      id,
      number,
      runtimeSec,
      links,
      episodeIdBase === undefined ? null : episodeIdBase + number,
    )
  })
}

/**
 * A1 n화의 TVING 링크 — cowatch-api 대체 구현과 같은 값(SPEC-FDH-409-cowatch-api §3.10): 영상 코드
 * `E%09d`(3,278,305 + n), 길이 1,446초, 1화만 오프닝 `[0, 11]`.
 */
function a1TvingLink(number: number): MockOttLink {
  return mockOttLink(
    'TVING',
    `E${String(3_278_305 + number).padStart(9, '0')}`,
    1_446,
    number === 1 ? [0, 11] : null,
  )
}

const INITIAL_COWATCH_TITLES: readonly MockCowatchTitle[] = [
  {
    cowatchTitleId: 23,
    animeId: null,
    title: { ko: '예시 작품', en: null },
    seasons: [
      {
        number: 1,
        episodes: episodes(2300, 3, { missing: [2], noRuntime: [3] }),
      },
    ],
  },
  {
    cowatchTitleId: 17,
    animeId: 9,
    title: { ko: '진격의 거인', en: 'Attack on Titan' },
    seasons: [
      {
        number: 2,
        episodes: episodes(4126, 12, {
          episodeIdBase: 5126,
          tving: a1TvingLink,
        }),
      },
    ],
  },
]

/** 기본 작품 — 시험이 바꾼 작품은 {@link resetMockCowatchTitles}가 이 값으로 되돌린다. */
export const MOCK_COWATCH_TITLES: readonly MockCowatchTitle[] =
  INITIAL_COWATCH_TITLES

let baseTitles: readonly MockCowatchTitle[] = INITIAL_COWATCH_TITLES

/** 시험용 — 같은 ID의 작품이면 바꾸고 없으면 더한다(와이어 모양). */
export function setMockCowatchTitle(detail: MockCowatchTitle): void {
  baseTitles = baseTitles.some(
    (title) => title.cowatchTitleId === detail.cowatchTitleId,
  )
    ? baseTitles.map((title) =>
        title.cowatchTitleId === detail.cowatchTitleId ? detail : title,
      )
    : [...baseTitles, detail]
}

export function resetMockCowatchTitles(): void {
  baseTitles = INITIAL_COWATCH_TITLES
}

/** 작품 목록 항목의 목록용 포스터 — 방 목의 같은 작품과 같은 값이다(예시 작품은 커버가 없다). */
const MOCK_COWATCH_TITLE_COVERS = new Map<number, string>([
  [17, '/covers/101.svg'],
])

/**
 * dev 「열린 방 없음」 둘러보기에서만 더하는 작품 — 빈 로비 작품 칸이 12개를 넘어 「더 보기」까지
 * 보이게 운영 공개 작품명으로 14개를 채운다. 모두 시즌 1의 1~12화, 링크·러닝타임이 다 있다. 둘은 커버가
 * 없어 자리표시를 그린다. 「스파이 패밀리」는 쿠팡플레이 링크(길이 1,440초)도 있어 dev에서 쿠팡플레이 방을 만들어
 * 볼 수 있다(cowatch-extension#66). 테스트·E2E는 이 작품을 보지 않는다(기본은 위 두 작품뿐).
 */
const SHOWCASE_TITLES: readonly {
  title: CowatchTitleDetail['title']
  animeId: number | null
  cover: string | null
  hasCoupangPlay?: boolean
}[] = [
  {
    title: { ko: '그 비스크 돌은 사랑을 한다', en: 'My Dress-Up Darling' },
    animeId: null,
    cover: '/covers/201.svg',
  },
  {
    title: { ko: '나 혼자만 레벨업', en: 'Solo Leveling' },
    animeId: 11,
    cover: '/covers/102.svg',
  },
  {
    title: { ko: '더 퍼스트 슬램덩크', en: 'The First Slam Dunk' },
    animeId: null,
    cover: '/covers/301.svg',
  },
  {
    title: {
      ko: '못 미더운 악녀입니다만',
      en: 'Though I Am an Inept Villainess',
    },
    animeId: null,
    cover: null,
  },
  {
    title: { ko: '블루 록', en: 'BLUE LOCK' },
    animeId: null,
    cover: '/covers/101.svg',
  },
  {
    title: { ko: '얼음 성벽', en: 'The Ramparts of Ice' },
    animeId: null,
    cover: '/covers/201.svg',
  },
  {
    title: { ko: '푸른 상자', en: 'Blue Box' },
    animeId: null,
    cover: '/covers/102.svg',
  },
  {
    title: { ko: '벼랑 위의 포뇨', en: 'Ponyo' },
    animeId: null,
    cover: '/covers/301.svg',
  },
  {
    title: { ko: '담배 고양이', en: 'Chainsmoker Cat' },
    animeId: null,
    cover: null,
  },
  {
    title: { ko: '던전밥', en: 'Delicious in Dungeon' },
    animeId: null,
    cover: '/covers/101.svg',
  },
  {
    title: { ko: '원펀맨', en: 'One-Punch Man' },
    animeId: 12,
    cover: '/covers/201.svg',
  },
  {
    title: { ko: '체인소 맨', en: 'Chainsaw Man' },
    animeId: 4,
    cover: '/covers/102.svg',
  },
  {
    title: { ko: '장송의 프리렌', en: "Frieren: Beyond Journey's End" },
    animeId: 6,
    cover: '/covers/301.svg',
  },
  {
    title: { ko: '스파이 패밀리', en: 'SPY x FAMILY' },
    animeId: null,
    cover: '/covers/101.svg',
    hasCoupangPlay: true,
  },
]

/** 둘러보기 작품의 같이보기 작품 ID·회차 ID 시작값 — 다른 목과 겹치지 않는 범위다. */
const SHOWCASE_TITLE_ID_BASE = 900
const SHOWCASE_EPISODE_ID_BASE = 90_000

let showcaseTitles: readonly MockCowatchTitle[] = []

/** 지금 목에 있는 작품 전부 — 작품 목록·상세·방 생성·편성 목이 읽는다. */
export function mockCowatchTitles(): readonly MockCowatchTitle[] {
  return showcaseTitles.length === 0
    ? baseTitles
    : [...baseTitles, ...showcaseTitles]
}

/** 작품 목록 항목의 목록용 포스터 — 없으면 null. */
export function mockCowatchTitleCover(cowatchTitleId: number): string | null {
  return MOCK_COWATCH_TITLE_COVERS.get(cowatchTitleId) ?? null
}

/** dev 전용(`mocks/browser.ts`) — 「열린 방 없음」 둘러보기의 작품을 더한다. */
export function addMockShowcaseTitles(): void {
  showcaseTitles = SHOWCASE_TITLES.map((entry, index) => {
    const cowatchTitleId = SHOWCASE_TITLE_ID_BASE + index + 1
    if (entry.cover !== null) {
      MOCK_COWATCH_TITLE_COVERS.set(cowatchTitleId, entry.cover)
    }
    const base = SHOWCASE_EPISODE_ID_BASE + index * 100
    return {
      cowatchTitleId,
      animeId: entry.animeId,
      title: entry.title,
      seasons: [
        {
          number: 1,
          episodes: episodes(base, 12, {
            ...(entry.hasCoupangPlay === true
              ? {
                  coupangPlay: (number: number) =>
                    mockOttLink(
                      'COUPANG_PLAY',
                      mockCoupangPlayVideoId(base + number),
                      1_440,
                    ),
                }
              : {}),
          }),
        },
      ],
    }
  })
}

/** 목 요청자 — cowatch 목 핸들러는 누가 부르든 U3로 본다. */
export const MOCK_REQUESTER = {
  userId: '00000000-0000-7000-8000-000000000003',
  nickname: '의현',
  nicknameCode: '007781',
} as const

/** 목 비번방의 비밀번호 — R2를 비롯해 목에 있는 비번방이 모두 같은 값을 쓴다. */
export const MOCK_JOIN_CODE = '482913'

/** 끝난 방 R3 — 로비 목록에는 없고 단건만 ENDED로 온다. */
export const MOCK_ROOM_R3_ID = 'r_00000000000070008000000000000103'

/** 회차의 그 OTT 링크 — 회차나 링크가 없으면 null. */
export function ottLinkOf(
  cowatchEpisodeId: number,
  provider: OttProvider,
): MockOttLink | null {
  for (const title of mockCowatchTitles()) {
    for (const season of title.seasons) {
      const found = season.episodes.find(
        (episode) => episode.cowatchEpisodeId === cowatchEpisodeId,
      )
      if (found) {
        return found.links.find((link) => link.provider === provider) ?? null
      }
    }
  }
  return null
}

/** 회차의 그 OTT 시청 주소 — 없으면 null. */
export function ottUrlOf(
  cowatchEpisodeId: number,
  provider: OttProvider,
): string | null {
  return ottLinkOf(cowatchEpisodeId, provider)?.url ?? null
}

/** 목 방의 OTT — 요약 값, 없으면(모르는 값 포함) 넷플릭스. */
export function mockRoomOtt(room: Pick<RoomSummary, 'provider'>): OttProvider {
  return isOttProvider(room.provider) ? room.provider : 'NETFLIX'
}

type MockMember = RoomSummary['host']

/**
 * 방 요약으로 스냅샷을 만든다.
 *
 * 비번방 비참여자에게는 방장 버전·`me`·`sync`·`subscribe`를 가린다(서버 규칙과 같다). 참여자면 `me`가
 * 있고, 공개방 비참여자는 `me`·`subscribe`만 비운다. 참여자 줄(`members`·`memberVersion`)은 참여자에게만
 * 준다 — 방장과 목 요청자 둘이다. 웹 스키마는 이 두 칸을 지우고, 웹 채팅 화면의 복사한 방 상태가
 * 읽는다(SPEC-FDH-344-chat-web).
 */
export function toMockSnapshot(
  room: RoomSummary,
  options: {
    isMember: boolean
    isHost?: boolean
    /** 요청자 — 비회원 토큰이면 그 비회원이다. 기본은 목 회원 요청자(U3). */
    requester?: MockMember
  },
): RoomSnapshot & {
  members: MockMember[] | null
  memberVersion: number | null
} {
  const isMasked = room.visibility === 'PRIVATE' && !options.isMember
  const nowEpisode = room.nowEpisode
  const requester = options.requester ?? MOCK_REQUESTER
  return {
    roomId: room.roomId,
    title: room.title,
    status: room.status,
    visibility: room.visibility,
    anime: room.anime,
    episodeRange: room.episodeRange,
    host: room.host,
    hostVersion: isMasked ? null : 1,
    viewerCount: room.viewerCount,
    me: options.isMember
      ? { userId: requester.userId, isHost: options.isHost ?? false }
      : null,
    members: options.isMember
      ? room.host.userId === requester.userId
        ? [room.host]
        : [room.host, requester]
      : null,
    memberVersion: options.isMember ? 1 : null,
    createdAt: room.createdAt,
    endedAt: room.endedAt,
    scheduledStartsAt: room.scheduledStartsAt,
    sync:
      isMasked || nowEpisode === null
        ? null
        : {
            episode: nowEpisode,
            ott: {
              url: ottUrlOf(nowEpisode.cowatchEpisodeId, mockRoomOtt(room)),
            },
          },
    subscribe: options.isMember
      ? ['room', 'sync', 'chat'].map(
          (channel) => `/topic/rooms/${room.roomId}/${channel}`,
        )
      : null,
    // 가린 응답에도 싣는다(SPEC-FDH-409-cowatch-api §3.5) — 요약에 없으면 넷플릭스다.
    provider: room.provider ?? 'NETFLIX',
  }
}

/**
 * 신원(회원·비회원 번호)별 참여 중인 방 — 회원과 비회원은 서버에서 다른 사람이라 따로 센다. 기본값은 목
 * 요청자(U3)의 R1 한 건이라 방장 방 수 상한 안내가 없고, 비회원은 아무 방에도 없다.
 */
function initialParticipations(): Map<string, ReadonlySet<string>> {
  return new Map([[MOCK_REQUESTER.userId, new Set([MOCK_ROOM_R1_ID])]])
}

let participations = initialParticipations()

export function isMockParticipating(
  roomId: string,
  userId: string = MOCK_REQUESTER.userId,
): boolean {
  return participations.get(userId)?.has(roomId) === true
}

/** 생성·입장 목이 부른다 — 만든 사람·들어온 사람은 그 방의 참여자다. */
export function addMockParticipation(
  roomId: string,
  userId: string = MOCK_REQUESTER.userId,
): void {
  const rooms = participations.get(userId) ?? new Set<string>()
  participations = new Map(participations).set(
    userId,
    new Set([...rooms, roomId]),
  )
}

export function resetMockParticipations(): void {
  participations = initialParticipations()
}
