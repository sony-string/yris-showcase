import { z } from 'zod'

/**
 * 같이보기 방 요약·로비 페이지 응답 스키마 — 짝: `api/cowatch-rooms.ts`.
 *
 * core 성공 응답과 달리 `z.object`(비엄격)다. 같이보기 계약은 모르는 필드를 무시하고 열거값을
 * 닫지 않는다 — cowatch가 필드·값을 더해도 웹이 깨지지 않아야 한다. 대신 없는 값은 생략이 아니라
 * `null`로 오므로 nullable 필드도 키 자체는 필수다. 필수 필드가 빠지면 parse가 throw해 오류
 * 상태가 된다.
 */

/**
 * 회차 참조 — 같이보기 회차 ID와 TMDB 시즌 번호·시즌 안 화.
 *
 * 시즌·화가 null이면 번호를 모르는 회차다(지원 목록에서 빠진 작품의 복구 요약). 화면은 그때
 * 「회차 정보 없음」을 그린다.
 */
export const episodeRefSchema = z.object({
  cowatchEpisodeId: z.number().int(),
  season: z.number().int().nullable(),
  episode: z.number().int().nullable(),
})

/** 작품명 두 언어 — 둘 다 nullable. 고르기는 `lib/anime-title.ts` 한 곳이 한다. */
export const animeTitleSchema = z.object({
  ko: z.string().nullable(),
  en: z.string().nullable(),
})

/** 방·편성이 가리키는 작품 — 방 요약·방 스냅샷·편성표 편성이 같은 칸·같은 꼴로 싣는다. */
export const roomAnimeSchema = z.object({
  /** 방이 가리키는 같이보기 작품 ID — 로비 작품 필터의 값이다. */
  cowatchTitleId: z.number().int(),
  /** 이은 우리 가이드 작품 ID. null이면 가이드가 없는 작품이라 카드에 「가이드 없음」을 그린다. */
  animeId: z.number().int().nullable(),
  title: animeTitleSchema,
  /** 목록용 포스터(16:9) — 서버가 CDN 주소를 붙인 절대 URL이라 그대로 그린다. 로비 카드·순위 썸네일. */
  coverAssetUrl: z.string().nullable(),
  /**
   * 메인 배너용 포스터(5:2) — 메인 큰 카드·캐러셀 카드. 배너가 없으면 서버가 목록용 주소를 넣어
   * 주므로 화면은 두 칸 사이를 스스로 대체하지 않는다.
   */
  bannerAssetUrl: z.string().nullable(),
})

/** 회차 범위 — 시작·끝 회차. 방과 편성이 같은 꼴이다. */
export const episodeRangeSchema = z.object({
  start: episodeRefSchema,
  end: episodeRefSchema,
})

/**
 * 편성 방의 편성 시작 시각 — 편성표에서 봇이 연 방이면 그 편성의 `startsAt`, 아니면 null.
 *
 * 다른 칸과 달리 키가 빠져도 받고 null로 본다. 편성표 이전 cowatch-api는 이 칸을 싣지 않고, 웹과
 * cowatch-api 중 어느 쪽이 먼저 배포돼도 로비·방 화면이 깨지면 안 된다.
 */
const scheduledStartsAtSchema = z.iso
  .datetime({ offset: true })
  .nullable()
  .default(null)

/**
 * 방·편성의 OTT(SPEC-FDH-409-web §3.2) — 받은 글자를 그대로 둔다. 화면은 늘 `roomOtt()`(`lib/cowatch-ott.ts`)를 거쳐
 * 읽는다. TVING 이전 cowatch-api는 이 칸을 싣지 않아 키가 빠져도 받는다(없음·null은 넷플릭스, LD-4).
 */
export const roomProviderSchema = z.string().nullable().optional()

export const roomSummarySchema = z.object({
  roomId: z.string(),
  title: z.string(),
  status: z.string(),
  /** 열거값을 닫지 않는다 — `'PRIVATE'`일 때만 잠금 표시를 그리고 모르는 값은 공개로 본다. */
  visibility: z.string(),
  anime: roomAnimeSchema,
  episodeRange: episodeRangeSchema,
  nowEpisode: episodeRefSchema.nullable(),
  host: z.object({
    userId: z.string(),
    nickname: z.string().nullable(),
    /** `#` 없는 숫자 6자리(0 채움). 로비 카드·메인 블록은 닉네임만 그린다. */
    nicknameCode: z.string().nullable(),
  }),
  viewerCount: z.number().int().nonnegative(),
  /**
   * ISO-8601 시각. 형식을 여기서 검증한다 — 파싱되지 않는 값이 화면까지 가면 상대 시각 계산이 던져
   * 블록 격리가 깨진다. 여기서 막으면 응답 모양 오류(로비는 첫 페이지 오류, 메인 블록은 빠짐)로 간다.
   */
  createdAt: z.iso.datetime({ offset: true }),
  endedAt: z.iso.datetime({ offset: true }).nullable(),
  /** 시작 전이면 로비 카드가 「21:00 시작」을 그린다. */
  scheduledStartsAt: scheduledStartsAtSchema,
  /** 방 OTT — 카드 OTT 배지와 참여 전 확장 규약 판정에 쓴다. */
  provider: roomProviderSchema,
})

export const lobbyPageSchema = z.object({
  items: z.array(roomSummarySchema),
  facets: z.object({
    animes: z.array(
      z.object({
        cowatchTitleId: z.number().int(),
        /** 이은 우리 가이드 작품 ID — 작품 목록 후보의 「가이드 있음/없음」 태그를 가른다. */
        animeId: z.number().int().nullable(),
        title: animeTitleSchema,
        /** 받지만 화면에 쓰지 않는다 — 작품 목록은 방 수를 보이지 않는다. */
        roomCount: z.number().int(),
      }),
    ),
  }),
  nextCursor: z.string().nullable(),
  total: z.number().int(),
})

export type EpisodeRef = z.infer<typeof episodeRefSchema>
export type AnimeTitle = z.infer<typeof animeTitleSchema>
export type RoomAnime = z.infer<typeof roomAnimeSchema>
export type EpisodeRange = z.infer<typeof episodeRangeSchema>
export type RoomSummary = z.infer<typeof roomSummarySchema>
export type LobbyPage = z.infer<typeof lobbyPageSchema>

/**
 * 방 스냅샷 — 방 단건·입장·생성 응답과 참여 목록의 한 항목. 같은 모양이다.
 *
 * 비번방 비참여자에게는 방장 버전·`me`·`sync`·`subscribe`가 가려져 null로 온다. 열거값(`status`·
 * `visibility`·`urlStatus`)은 닫지 않고 문자열로 받아 알려진 값만 가른다 — 모르는 상태는 화면이
 * 실패로 처리한다.
 */
export const roomSnapshotSchema = z.object({
  roomId: z.string(),
  title: z.string(),
  status: z.string(),
  visibility: z.string(),
  anime: roomAnimeSchema,
  episodeRange: episodeRangeSchema,
  host: z.object({
    userId: z.string(),
    nickname: z.string().nullable(),
    nicknameCode: z.string().nullable(),
  }),
  hostVersion: z.number().int().nullable(),
  viewerCount: z.number().int().nonnegative(),
  me: z.object({ userId: z.string(), isHost: z.boolean() }).nullable(),
  createdAt: z.iso.datetime({ offset: true }),
  endedAt: z.iso.datetime({ offset: true }).nullable(),
  scheduledStartsAt: scheduledStartsAtSchema,
  sync: z
    .object({
      episode: episodeRefSchema.nullable(),
      ott: z.object({ url: z.string().nullable() }).nullable(),
    })
    .nullable(),
  subscribe: z.array(z.string()).nullable(),
  /** 방 OTT — 비번방 비참여자의 가린 응답에도 실린다(입장 전 이용권 줄, SD-4). */
  provider: roomProviderSchema,
})

export const participationsSchema = z.object({
  items: z.array(roomSnapshotSchema),
})

/** 같이보기 작품 목록 한 항목 — 방 만들기 자동완성과 빈 로비의 작품 칸. */
export const cowatchTitleSummarySchema = z.object({
  cowatchTitleId: z.number().int(),
  /** 이은 우리 가이드 작품 ID — 자동완성 항목의 「가이드 있음/없음」 태그를 가른다. */
  animeId: z.number().int().nullable(),
  title: animeTitleSchema,
  /**
   * 목록용 포스터 — 방 요약의 `anime.coverAssetUrl`과 같은 값이다. 서버가 아직 싣지 않아 빠질 수 있고,
   * 빠지거나 null이면 작품명 자리표시를 그린다.
   */
  coverAssetUrl: z.string().nullable().optional(),
})

export const cowatchTitlePageSchema = z.object({
  items: z.array(cowatchTitleSummarySchema),
  page: z.number().int(),
  size: z.number().int(),
  total: z.number().int(),
})

/**
 * 회차의 OTT 링크 하나 — 웹은 OTT와 길이만 읽는다. 영상 코드·주소·구간 칸(`videoId`·`url`·`openingSec`·
 * `recapSec`)은 선언하지 않아 버린다(화면에 두지 않는다, NFR-3). `provider`는 닫지 않고 아는 값만 센다.
 */
const ottLinkSchema = z.object({
  provider: z.string(),
  /** null이면 회차 `runtimeSec`로 본다(`runtimeOf`). */
  runtimeSec: z.number().int().nullable().default(null),
})

/**
 * 같이보기 회차 — 링크 있는 OTT를 `links`로 받는다(SPEC-FDH-409-web §3.2, LD-4).
 *
 * 넷플릭스 옛 칸(`netflixVideoId`·`netflixUrl`·`urlStatus`)은 한 릴리스 동안만 오므로 선택 키로 받고 쓰지 않는다.
 * `links` 키가 없는 응답(TVING 이전 cowatch-api)은 `urlStatus`가 `OK`인 회차에 넷플릭스 링크 하나를 만들어 준다 —
 * 출력의 `links`는 늘 배열이다. 「링크 있음」은 `hasLink(episode, provider)` 하나로 가른다.
 */
/** 옛 칸 `urlStatus`의 「넷플릭스 링크 있음」 값 — `links`가 없는 옛 응답을 바꿀 때만 쓴다. */
const LEGACY_URL_STATUS_OK = 'OK'

export const cowatchEpisodeSchema = z
  .object({
    cowatchEpisodeId: z.number().int(),
    episodeId: z.number().int().nullable(),
    number: z.number().int(),
    netflixVideoId: z.string().nullable().optional(),
    netflixUrl: z.string().nullable().optional(),
    /** 옛 칸 — `links`가 없을 때만 넷플릭스 링크를 만드는 데 쓴다. */
    urlStatus: z.string().optional(),
    runtimeSec: z.number().int().nullable().default(null),
    links: z.array(ottLinkSchema).optional(),
  })
  .transform(({ links, ...episode }) => ({
    ...episode,
    links:
      links ??
      (episode.urlStatus === LEGACY_URL_STATUS_OK
        ? [{ provider: 'NETFLIX', runtimeSec: episode.runtimeSec }]
        : []),
  }))

export const cowatchTitleDetailSchema = z.object({
  cowatchTitleId: z.number().int(),
  animeId: z.number().int().nullable(),
  title: animeTitleSchema,
  seasons: z.array(
    z.object({
      number: z.number().int(),
      episodes: z.array(cowatchEpisodeSchema),
    }),
  ),
})

export type RoomSnapshot = z.infer<typeof roomSnapshotSchema>
export type CowatchTitleSummary = z.infer<typeof cowatchTitleSummarySchema>
export type CowatchTitlePage = z.infer<typeof cowatchTitlePageSchema>
export type CowatchEpisode = z.infer<typeof cowatchEpisodeSchema>
export type CowatchTitleDetail = z.infer<typeof cowatchTitleDetailSchema>
