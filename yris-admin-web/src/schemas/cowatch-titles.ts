import { z } from 'zod'
import { tvingConfigSchema } from '@/schemas/netflix-extension'

/**
 * 같이보기 작품·회차 수집 계약 (짝: `api/cowatch-titles.ts`).
 *
 * 칸 이름·null 규약의 정본은 SPEC-FDH-230-api §3이고, 화면 쪽 정리는 SPEC-FDH-230-web §3.3이다.
 *
 * 다른 어드민 화면과 달리 `strictObject`가 아니라 `object`다(web §3.3) — 서버가 칸을 더해도 화면은
 * 그대로 서야 한다. 대신 **있어야 할 칸은 null이어도 키가 있어야 한다**: 서버는 값이 없어도 키를
 * 두고 null을 싣는다(api §3.1). 그래서 null 가능 칸도 `.optional()`이 아니라 `.nullable()`이다.
 *
 * 어휘 칸(`kind`·`status`·`stage`·`foundBy`·`runtimeSource`·`linkSource`·`reason`·`action`·`code`·
 * `wikidataStatus`)은 `z.string()`이다. 서버가 값을 하나 늘렸다고 작품 화면 전체가 영역 오류로
 * 떨어지면 안 된다 — 아는 값만 한국어로 바꾸고 모르는 값은 원문으로 그린다(web §3.3).
 */

const id = z.number().int().positive()
const count = z.number().int().nonnegative()
const timestamp = z.iso.datetime()
const isoDate = z.string().regex(/^\d{4}-\d{2}-\d{2}$/)

/** 알려진 어휘 값 — 화면 표기(`-cowatch-titles/messages.ts`)와 거르기가 쓴다. 스키마는 막지 않는다. */
export const COWATCH_STATUSES = ['OK', 'INCOMPLETE', 'FAILED'] as const
export type CowatchStatus = (typeof COWATCH_STATUSES)[number]

/** `SEARCH`는 TVING 작품을 검색으로 붙였을 때다(SPEC-FDH-409-admin §3.3). */
export const FOUND_BY_VALUES = ['WIKIDATA', 'MANUAL', 'SEARCH'] as const
export type FoundBy = (typeof FOUND_BY_VALUES)[number]

/**
 * 작품 종류(SD-32) — TMDB TV와 영화. 영화는 회차 하나(시즌 1·1화)인 작품이다. 화면은 `MOVIE`일 때만
 * 영화로 그리고 그 밖은 TV로 그린다(web §3.3).
 */
export const TITLE_KINDS = ['TV', 'MOVIE'] as const
export type TitleKind = (typeof TITLE_KINDS)[number]

/** 마지막 수집 실패 — 목록에는 `at`이 없다(api §3.3). */
const lastErrorSchema = z.object({
  stage: z.string(),
  code: z.string(),
  message: z.string(),
})

/**
 * 시즌·화 번호 칸 — 같이보기 번호와 같은 꼴(정수)이다. 범위는 서버가 지킨다. 화면이 범위로 막으면
 * 작품 화면 전체가 영역 오류로 떨어진다(web §3.3).
 */
const number = z.number().int()

/**
 * 회차의 OTT 링크 한 줄(SPEC-FDH-409-admin §3.3) — OTT마다 한 줄, 넷플릭스 → TVING → 쿠팡플레이 순. 코드는 OTT를 가리지
 * 않고 문자열이다(넷플릭스는 10진 문자열). 사라진 링크는 `videoId`·`linkSource`가 null이고
 * `goneVideoId`가 있다. 「링크 있음」 판정은 `lib/cowatch-links.ts` 하나로 한다.
 */
export const episodeLinkSchema = z.object({
  /** `NETFLIX` | `TVING` | `COUPANG_PLAY` — 어휘 칸이라 `z.string()`이다. */
  provider: z.string(),
  videoId: z.string().nullable(),
  /** 링크를 준 OTT 작품(`external_id`). */
  titleId: z.string(),
  linkSource: z.string().nullable(),
  goneVideoId: z.string().nullable(),
  /** OTT가 준 회차 길이(초) — 대체값 없음. 넷플릭스는 늘 null. */
  runtimeSec: z.number().int().positive().nullable(),
})

export const cowatchEpisodeSchema = z.object({
  cowatchEpisodeId: id,
  cumulativeNumber: id,
  /** 같이보기 시즌·화 — 어드민이 정한 번호(기본 TMDB, SD-23·SD-35·SD-36). */
  seasonNumber: z.number().int(),
  episodeNumber: z.number().int(),
  /**
   * 번호 출처 — `TMDB`(자동 번호를 따름)·`MANUAL`(직접 고친 번호, 직접 추가한 회차는 늘 이 값, SD-36).
   * 어휘 칸이라 `z.string()`이다.
   */
  numberSource: z.string(),
  /** 자동 번호 — 고른 그룹이 매긴 번호, 그룹이 없으면 TMDB 번호(LD-18). 직접 추가한 회차는 null. */
  autoSeasonNumber: number.nullable(),
  autoEpisodeNumber: number.nullable(),
  /** TMDB 원래 시즌·화 — 다시 받기의 대조 키(LD-16). 직접 추가한 회차는 null. */
  tmdbSeasonNumber: number.nullable(),
  tmdbEpisodeNumber: number.nullable(),
  /** 어드민이 직접 추가한 회차(SD-37) — 이 회차만 지울 수 있다. */
  manuallyAdded: z.boolean(),
  titleKo: z.string().nullable(),
  titleEn: z.string().nullable(),
  airDate: isoDate.nullable(),
  tmdbRuntimeMin: z.number().int().nullable(),
  runtimeSec: z.number().int().positive().nullable(),
  runtimeSource: z.string().nullable(),
  netflixVideoId: id.nullable(),
  /** 링크(사라진 링크 포함)를 준 넷플릭스 작품. 빈 칸이면 null. */
  netflixTitleId: id.nullable(),
  linkSource: z.string().nullable(),
  goneVideoId: id.nullable(),
  tmdbMissing: z.boolean(),
  /** 우리 회차(`yris_core.episode.id`). 잇지 않았으면 null. */
  episodeId: id.nullable(),
  /** OTT 링크 — 늘 배열, 없으면 `[]`. 옛 넷플릭스 칸은 이 배열의 NETFLIX 줄과 같은 값이다. */
  links: z.array(episodeLinkSchema),
})

export const attachedNetflixTitleSchema = z.object({
  netflixTitleId: id,
  foundBy: z.string(),
  titleMismatch: z.boolean(),
  leftoverVideoIds: z.array(id),
})

/**
 * 붙은 OTT 작품(SPEC-FDH-409-admin §3.3) — 넷플릭스 먼저, OTT 안은 붙인 순. 넷플릭스는 `version`이 null이다.
 * TVING 제목은 저장하지 않는 값이라 칸이 없다(NFR-3).
 */
export const ottTitleSchema = z.object({
  provider: z.string(),
  titleId: z.string(),
  foundBy: z.string(),
  /** `SUB`·`DUB`(TVING). 넷플릭스는 null. */
  version: z.string().nullable(),
  bundleCode: z.string().nullable(),
  /** 어드민이 고른 시작 회차 그대로 — 비었으면 「앞 작품 다음」이다(SD-12). */
  startCowatchEpisodeId: id.nullable(),
  titleMismatch: z.boolean(),
  leftoverVideoIds: z.array(z.string()),
})

/** 작품×OTT 상태(SPEC-FDH-409-admin §3.3, SD-14) — OTT마다 한 줄, NETFLIX → TVING → COUPANG_PLAY. */
export const ottStatusSchema = z.object({
  provider: z.string(),
  titleCount: count,
  linkCount: count,
  /** 붙은 OTT인데 링크가 모자란다. 안 붙은 OTT는 늘 거짓. */
  missing: z.boolean(),
  /** 붙은 OTT의 마지막 수집 실패. `stage`는 provider다. */
  lastError: lastErrorSchema.extend({ at: timestamp }).nullable(),
  lastCollectedAt: timestamp.nullable(),
})

/** 작품 조회 — 쓰기 응답의 `result`도 이 한 벌이다(api §3.1). */
export const cowatchTitleSchema = z.object({
  cowatchTitleId: id,
  tmdbId: id,
  /** `TV` | `MOVIE`. null이 아니다. */
  kind: z.string(),
  titleKo: z.string().nullable(),
  titleEn: z.string().nullable(),
  /** 목록 포스터(16:9). */
  coverAssetUrl: z.string().nullable(),
  /** 메인 배너(5:2). 없으면 null이다 — 어드민 조회는 목록 포스터로 대신 채우지 않는다. */
  bannerAssetUrl: z.string().nullable(),
  status: z.string(),
  published: z.boolean(),
  /** 정기 갱신을 켰는가(SD-40) — 정기 갱신 화면이 켠 작품만 한 작품씩 업데이트한다. null이 아니다. */
  autoRefresh: z.boolean(),
  upcomingSkipped: count,
  lastCollectedAt: timestamp,
  lastCollectedBy: z.string(),
  lastError: lastErrorSchema.extend({ at: timestamp }).nullable(),
  netflixTitles: z.array(attachedNetflixTitleSchema),
  ottTitles: z.array(ottTitleSchema),
  ottStatus: z.array(ottStatusSchema),
  anime: z
    .object({ animeId: id, registrationTmdbId: id.nullable() })
    .nullable(),
  /** 고른 TMDB 에피소드 그룹(SD-35). 없으면 null이고 번호는 TMDB 그대로다. */
  tmdbEpisodeGroup: z
    .object({ groupId: z.string(), name: z.string() })
    .nullable(),
  episodes: z.array(cowatchEpisodeSchema),
})

export const cowatchTitleRowSchema = z.object({
  cowatchTitleId: id,
  tmdbId: id,
  kind: z.string(),
  titleKo: z.string().nullable(),
  titleEn: z.string().nullable(),
  status: z.string(),
  published: z.boolean(),
  /** 정기 갱신을 켰는가(SD-40). null이 아니다. */
  autoRefresh: z.boolean(),
  /** 지우지 않은 붙은 넷플릭스 작품 수 — 작품 조회 `netflixTitles` 길이와 같다(목록에만). */
  netflixTitleCount: count,
  episodeCount: count,
  linkCount: count,
  runtimeCount: count,
  animeLink: z.object({ animeId: id, linkedCount: count }).nullable(),
  lastCollectedAt: timestamp,
  lastCollectedBy: z.string(),
  lastError: lastErrorSchema.nullable(),
  netflixFoundBy: z.array(z.string()),
  /** 작품 조회와 같은 모양·산식(SPEC-FDH-409-admin §3.3). */
  ottStatus: z.array(ottStatusSchema),
})

/** 어드민 목록 봉투(`PageResponse`) — 목록과 이력이 같은 모양이다. */
function pageSchema<T extends z.ZodType>(item: T) {
  return z.object({
    items: z.array(item),
    page: id,
    size: id,
    totalCount: count,
  })
}

export const cowatchTitlePageSchema = pageSchema(cowatchTitleRowSchema)

export const tmdbCandidatesSchema = z.object({
  items: z.array(
    z.object({
      tmdbId: id,
      /** TV·영화를 섞어 준다(SD-33). 같은 `tmdbId`가 종류만 달리 두 줄 올 수 있다. */
      kind: z.string(),
      title: z.string(),
      originalTitle: z.string(),
      /** TV는 첫 방영일, 영화는 개봉일. */
      firstAirDate: isoDate.nullable(),
      netflixTitleIds: z.array(id),
      savedCowatchTitleId: id.nullable(),
    }),
  ),
  wikidataStatus: z.string(),
})

export const tmdbPreviewEpisodeSchema = cowatchEpisodeSchema.pick({
  cumulativeNumber: true,
  seasonNumber: true,
  episodeNumber: true,
  titleKo: true,
  titleEn: true,
  airDate: true,
  tmdbRuntimeMin: true,
  runtimeSec: true,
})

export const tmdbPreviewSchema = z.object({
  episodes: z.array(tmdbPreviewEpisodeSchema),
  specialsSkipped: count,
  upcomingSkipped: count,
})

/**
 * TMDB 배경 목록(#27, SD-34) — 언어 없는 배경만, 대표 배경이 첫 자리다. 첫 장이 기본 포스터 원본이다.
 * 주소 둘은 `image.tmdb.org`의 원본·w300이다. 칸은 전부 null이 아니다.
 */
export const tmdbBackdropSchema = z.object({
  filePath: z.string(),
  width: id,
  height: id,
  imageUrl: z.string(),
  thumbnailUrl: z.string(),
})

export const tmdbBackdropsSchema = z.object({
  backdrops: z.array(tmdbBackdropSchema),
})

/** 쓰기 응답 — 작품 조회 한 벌을 `result`로 감싼다. 삭제만 빈 바디다. */
export const cowatchTitleWriteSchema = z.object({ result: cowatchTitleSchema })

export const tmdbRefreshSchema = z.object({
  result: cowatchTitleSchema,
  /** 통산 번호 배열(다시 매긴 번호). */
  summary: z.object({
    added: z.array(id),
    tmdbMissing: z.array(id),
    returned: z.array(id),
  }),
})

/**
 * TMDB 에피소드 그룹 후보(#28, SD-35) — TMDB 순서 그대로. 못 쓰는 그룹은 `seasons`가 비고 사유가 있다.
 * `seasons`는 매길 시즌과 화수(방영 전 포함), `ungroupedCount`는 저장된 TMDB 회차 중 그룹에 없는 수다.
 */
export const tmdbEpisodeGroupSchema = z.object({
  groupId: z.string(),
  name: z.string(),
  /** TMDB 그룹 종류 1~7. */
  type: z.number().int(),
  usable: z.boolean(),
  /** `MIXED_SPECIALS`·`DUPLICATE_EPISODE`·`NO_MAIN_EPISODES`. 쓸 수 있으면 null. */
  unusableReason: z.string().nullable(),
  seasons: z.array(z.object({ seasonNumber: number, episodeCount: count })),
  ungroupedCount: count,
})

export const tmdbEpisodeGroupsSchema = z.object({
  selectedGroupId: z.string().nullable(),
  groups: z.array(tmdbEpisodeGroupSchema),
})

/** 회차 직접 추가(#31) — 쓰기 응답에 새 회차 ID를 더한다. */
export const episodeAddSchema = z.object({
  result: cowatchTitleSchema,
  cowatchEpisodeId: id,
})

/**
 * 409 `cowatch-episode-number-conflict`의 확장 칸 `conflicts`(SD-38) — 겹친 번호와 그 번호를 갖거나 받을
 * 회차. 새로 들어올 TMDB 회차는 `cowatchEpisodeId`가 null, 직접 추가한 회차는 TMDB 번호가 null이다.
 * `ApiError.body`에서 읽는다(응답 스키마가 아니라 오류 본문).
 */
export const numberConflictsSchema = z.array(
  z.object({
    seasonNumber: z.number().int(),
    episodeNumber: z.number().int(),
    episodes: z.array(
      z.object({
        cowatchEpisodeId: id.nullable(),
        tmdbSeasonNumber: z.number().int().nullable(),
        tmdbEpisodeNumber: z.number().int().nullable(),
      }),
    ),
  }),
)

export const netflixCandidatesSchema = z.object({
  netflixTitleIds: z.array(id),
  wikidataStatus: z.string(),
})

/** 미리 모으기 — 올린 `collected`를 끼웠을 때의 계산값이다(api §3.5). 회차는 올린 순서 그대로다. */
export const netflixPreviewSchema = z.object({
  netflixTitleId: id,
  netflixTitle: z.string(),
  titleMismatch: z.boolean(),
  episodes: z.array(
    z.object({
      netflixVideoId: id,
      /** 올린 `collected`의 시즌 이름 그대로 — 확장이 비워 올리면 null이다. */
      seasonName: z.string().nullable(),
      number: z.number().int(),
      title: z.string().nullable(),
    }),
  ),
  emptyEpisodeCount: count,
  leftoverCount: count,
  inUseSkipped: count,
})

export const netflixEpisodeTitleSchema = z.object({
  netflixVideoId: id,
  title: z.string(),
})

/** 끼우기와 다시 수집이 같은 모양이다(api §3.2 #10·#11). */
export const netflixCollectSchema = z.object({
  result: cowatchTitleSchema,
  summary: z.object({
    linked: count,
    gone: z.array(id),
    returned: z.array(id),
    leftover: count,
    inUseSkipped: count,
  }),
  netflixEpisodeTitles: z.array(netflixEpisodeTitleSchema),
})

/** 등록 쿼리 설정(LD-4) — 화면이 확장 작업 요청에 싣는다. 형식 검사는 확장이 한다. */
export const netflixConfigSchema = z.object({
  videosQueryId: z.string(),
  videosQueryVersion: z.number().int(),
})

/* ─────────── TVING (SPEC-FDH-409-admin §3.1·§3.3) ─────────── */

/** T1 — 규약 파일의 `config` 스키마로 검사한다. 나쁜 설정은 확장에 보내기 전에 거른다. */
export const tvingConfigResponseSchema = tvingConfigSchema

/** T2 미리보기 — 쓰기 없음. 작품은 요청 순서다. */
export const tvingPreviewSchema = z.object({
  titles: z.array(
    z.object({
      tvingTitleId: z.string(),
      /** 확장이 모은 이름, 없으면 「TVING {코드}」. 저장하지 않는다. */
      title: z.string(),
      titleMismatch: z.boolean(),
      /** 실제로 쓴 시작 회차. 시작 자리가 끝을 넘으면 null. */
      startCowatchEpisodeId: id.nullable(),
      /** 이번에 새로 끼울 짝, 통산 순. */
      pairs: z.array(z.object({ cowatchEpisodeId: id, videoId: z.string() })),
      leftoverCount: count,
      inUseSkipped: count,
    }),
  ),
  emptyEpisodeCount: count,
})

/** T3·T4 대조용 제목 — 이번 요청 회차만, 저장하지 않는다. 제목이 없는 회차는 null일 수 있다. */
export const tvingEpisodeTitleSchema = z.object({
  videoId: z.string(),
  title: z.string().nullable(),
})

/** T3 붙이기·T4 다시 수집 — 넷플릭스 `netflixCollectSchema`와 같은 모양. */
export const tvingCollectSchema = z.object({
  result: cowatchTitleSchema,
  summary: z.object({
    linked: count,
    gone: z.array(id),
    returned: z.array(id),
    leftover: count,
    inUseSkipped: count,
  }),
  tvingEpisodeTitles: z.array(tvingEpisodeTitleSchema),
})

/* ─────────── 쿠팡플레이 (cowatch-extension#66 계약서 §5.3) ─────────── */

/** 미리보기 — 쓰기 없음. 작품은 요청 순서다(TVING `tvingPreviewSchema`와 같은 꼴). */
export const coupangPlayPreviewSchema = z.object({
  titles: z.array(
    z.object({
      coupangPlayTitleId: z.string(),
      /** 확장이 모은 이름, 없으면 서버가 정한 대신 이름. 저장하지 않는다. */
      title: z.string(),
      titleMismatch: z.boolean(),
      /** 실제로 쓴 시작 회차. 시작 자리가 끝을 넘으면 null. */
      startCowatchEpisodeId: id.nullable(),
      /** 이번에 새로 끼울 짝, 통산 순. */
      pairs: z.array(z.object({ cowatchEpisodeId: id, videoId: z.string() })),
      leftoverCount: count,
      inUseSkipped: count,
    }),
  ),
  emptyEpisodeCount: count,
})

/** 붙이기·다시 수집 대조용 제목 — 이번 요청 회차만, 저장하지 않는다. */
export const coupangPlayEpisodeTitleSchema = z.object({
  videoId: z.string(),
  title: z.string().nullable(),
})

/** 붙이기·다시 수집 — TVING `tvingCollectSchema`와 같은 모양. */
export const coupangPlayCollectSchema = z.object({
  result: cowatchTitleSchema,
  summary: z.object({
    linked: count,
    gone: z.array(id),
    returned: z.array(id),
    leftover: count,
    inUseSkipped: count,
  }),
  coupangPlayEpisodeTitles: z.array(coupangPlayEpisodeTitleSchema),
})

export const linkSuggestionsSchema = z.object({
  anime: z.object({ animeId: id, registrationTmdbId: id.nullable() }),
  rows: z.array(
    z.object({
      episodeId: id,
      absoluteNumber: z.number().int(),
      seasonNumber: z.number().int(),
      episodeNumber: z.number().int(),
      suggestedCowatchEpisodeId: id.nullable(),
      currentCowatchEpisodeId: id.nullable(),
      usedByCowatchTitleId: id.nullable(),
    }),
  ),
})

export const publicationSchema = z.object({
  result: cowatchTitleSchema,
  /** 켤 때만 값이 있다. 끌 때는 `[]`. 통산 순. */
  unselectableEpisodes: z.array(
    z.object({
      cowatchEpisodeId: id,
      cumulativeNumber: id,
      seasonNumber: z.number().int(),
      episodeNumber: z.number().int(),
      reason: z.string(),
    }),
  ),
})

export const cowatchHistoryRowSchema = z.object({
  id,
  createdAt: timestamp,
  actorName: z.string(),
  action: z.string(),
  /** 작품 추가 첫 저장 실패 줄만 null이다 — 작품이 생기기 전이라 가리킬 곳이 없다. */
  cowatchTitleId: id.nullable(),
  targetLabel: z.string(),
  /** JSON 객체(문자열 아님). 비었으면 null(api 케이스 149). */
  detail: z.record(z.string(), z.unknown()).nullable(),
})

export const cowatchHistoryPageSchema = pageSchema(cowatchHistoryRowSchema)

export type CowatchEpisode = z.infer<typeof cowatchEpisodeSchema>
export type EpisodeLink = z.infer<typeof episodeLinkSchema>
export type OttTitle = z.infer<typeof ottTitleSchema>
export type OttStatus = z.infer<typeof ottStatusSchema>
export type TvingPreview = z.infer<typeof tvingPreviewSchema>
export type TvingPreviewTitle = TvingPreview['titles'][number]
export type TvingEpisodeTitle = z.infer<typeof tvingEpisodeTitleSchema>
export type TvingCollect = z.infer<typeof tvingCollectSchema>
export type CoupangPlayPreview = z.infer<typeof coupangPlayPreviewSchema>
export type CoupangPlayPreviewTitle = CoupangPlayPreview['titles'][number]
export type CoupangPlayCollect = z.infer<typeof coupangPlayCollectSchema>
export type AttachedNetflixTitle = z.infer<typeof attachedNetflixTitleSchema>
export type CowatchTitle = z.infer<typeof cowatchTitleSchema>
export type CowatchTitleRow = z.infer<typeof cowatchTitleRowSchema>
export type CowatchTitlePage = z.infer<typeof cowatchTitlePageSchema>
export type TmdbCandidates = z.infer<typeof tmdbCandidatesSchema>
export type TmdbCandidate = TmdbCandidates['items'][number]
export type TmdbPreviewEpisode = z.infer<typeof tmdbPreviewEpisodeSchema>
export type TmdbPreview = z.infer<typeof tmdbPreviewSchema>
export type TmdbBackdrop = z.infer<typeof tmdbBackdropSchema>
export type TmdbBackdrops = z.infer<typeof tmdbBackdropsSchema>
export type CowatchTitleWrite = z.infer<typeof cowatchTitleWriteSchema>
export type TmdbRefresh = z.infer<typeof tmdbRefreshSchema>
export type TmdbEpisodeGroup = z.infer<typeof tmdbEpisodeGroupSchema>
export type TmdbEpisodeGroups = z.infer<typeof tmdbEpisodeGroupsSchema>
export type EpisodeAdd = z.infer<typeof episodeAddSchema>
export type NumberConflict = z.infer<typeof numberConflictsSchema>[number]
export type NetflixCandidates = z.infer<typeof netflixCandidatesSchema>
export type NetflixPreview = z.infer<typeof netflixPreviewSchema>
export type NetflixEpisodeTitle = z.infer<typeof netflixEpisodeTitleSchema>
export type NetflixCollect = z.infer<typeof netflixCollectSchema>
export type NetflixConfig = z.infer<typeof netflixConfigSchema>
export type LinkSuggestions = z.infer<typeof linkSuggestionsSchema>
export type LinkSuggestionRow = LinkSuggestions['rows'][number]
export type Publication = z.infer<typeof publicationSchema>
export type UnselectableEpisode = Publication['unselectableEpisodes'][number]
export type CowatchHistoryRow = z.infer<typeof cowatchHistoryRowSchema>
export type CowatchHistoryPage = z.infer<typeof cowatchHistoryPageSchema>
