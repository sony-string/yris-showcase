import { z } from 'zod'

/**
 * 화면 ↔ 어드민 OTT 수집 확장 규약 (정본: SPEC-FDH-230-ext §3.3·SPEC-FDH-409-admin §3.8·
 * cowatch-extension#66 계약서 §5.2, 소비: SPEC-FDH-230-web §3.3). 넷플릭스 메시지와 TVING 메시지(`tving-*`),
 * 쿠팡플레이 메시지(`coupang-play-*`)를 한 파일·한 포트·한 번호로 둔다(LD-11).
 *
 * 같은 내용의 파일이 두 레포에 있다 — `yris-admin-extension`(정본)과 `yris-admin-web`(사본), 둘 다
 * `src/schemas/netflix-extension.ts`. 두 레포의 지문 테스트(`netflix-extension.copy.test.ts`)가 이 파일의
 * SHA-256을 같은 값으로 고정한다. 바꾸려면 두 레포를 함께 고치고 고정값도 함께 바꾼다. 메시지 모양이
 * 바뀌면 `NETFLIX_EXTENSION_PROTOCOL`을 올린다.
 *
 * 화면 포트 래퍼(`yris-admin-web` `src/lib/netflix-extension.ts`)와 확장 서비스 워커가 import하므로
 * DOM·React·`chrome` 전역을 import하지 않는다 — 순수 Zod만 둔다.
 *
 * 양쪽 다 받은 메시지를 이 스키마로 검사한다. 화면은 확장 응답을, 확장은 화면 요청을. 다른 칸이 섞이면
 * 거절하도록 요청·응답 모두 `strictObject`다. 어긋남은 `protocol` 번호로 먼저 막는다.
 */

/**
 * 화면이 아는 규약 번호. 확장 `hello`의 `protocol`이 이것과 다르면 「업데이트 필요」.
 * 2: `hello`에 켜짐 여부(`enabled`)와 실패 코드 `extension-disabled`가 생겼다(SD-29).
 * 3: TVING 메시지 넷(`tving-search`·`tving-bundle`·`tving-collect`·`tving-resolve`)과 실패 코드 `tving-*`가
 *    생겼다(SPEC-FDH-409-admin §3.8, LD-11). 넷플릭스 메시지는 그대로다.
 * 4: `tving-resolve`가 영화 코드(`M…`)도 받고 `tving-resolved`에 판(`version`)이 생겼다(SD-40·SD-41).
 *    회차 코드(`E…`)의 답은 판이 null이다. 나머지 메시지는 그대로다.
 * 5: 쿠팡플레이 메시지 둘(`coupang-play-collect`·`coupang-play-resolve`)과 실패 코드 `coupang-play-*`가
 *    생겼다(cowatch-extension#66 계약서 §5.2, 규약 4 위). 넷플릭스·TVING 메시지는 그대로다.
 * 6: `coupang-play-resolve`가 영화 ID도 받는다 — 영화는 소속 작품이 자기 자신, 길이는 그 영화의
 *    `running_time`(계약서 §14). 메시지 모양은 그대로이고 뜻만 넓어졌다(옛 확장은 영화를 `NOT_EPISODE`로
 *    거절하므로 번호로 막는다).
 */
export const NETFLIX_EXTENSION_PROTOCOL = 6

/** `chrome.runtime.connect(id, { name })`의 포트 이름. */
export const NETFLIX_EXTENSION_PORT_NAME = 'yris-admin-netflix'

/** 넷플릭스 ID 상한(int32). */
export const NETFLIX_ID_MAX = 2_147_483_647

const netflixId = z.number().int().min(1).max(NETFLIX_ID_MAX)
const count = z.number().int().nonnegative()

/** 등록 쿼리(LD-4) — 값은 admin-api `GET /v1/cowatch-titles/netflix-config`가 준다. */
export const videosQuerySchema = z.strictObject({
  // 버전 자리 검사를 하는 `z.uuid()`는 쓰지 않는다 — 넷플릭스가 다음에 줄 ID가 RFC 변형 규칙을 지킨다는 보장이 없다.
  id: z
    .string()
    .regex(/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i),
  version: z.number().int().min(1).max(10_000),
})
export type VideosQuery = z.infer<typeof videosQuerySchema>

/** 확장이 정리한 넷플릭스 작품 하나 — admin-api 올리기 본문의 `collected`와 같은 모양(SPEC-FDH-230-api §3.5). */
export const collectedTitleSchema = z.strictObject({
  netflixTitleId: netflixId,
  /** 대조용 작품명. 저장하지 않는다(NFR-2). */
  title: z.string().max(500).nullable(),
  /** 시즌 순 → 화 순. 이 순서가 끼우기 순서다. */
  episodes: z
    .array(
      z.strictObject({
        videoId: netflixId,
        seasonName: z.string().max(200).nullable(),
        number: z.number().int().min(0).max(100_000),
        title: z.string().max(500).nullable(),
      }),
    )
    .max(5_000),
})
export type CollectedTitle = z.infer<typeof collectedTitleSchema>

// ── TVING 값 (SPEC-FDH-409-admin §3.2·§3.8) ─────────────────

/** TVING 작품 코드(`/contents/P…`). 문자열로만 다룬다 — 숫자로 온 코드는 거절한다. */
export const tvingTitleIdSchema = z.string().regex(/^P\d{9}$/)

/** TVING 회차 코드(`/player/E…`). */
export const tvingVideoIdSchema = z.string().regex(/^E\d{9}$/)

/**
 * TVING 영화 코드(`/contents/M…`·`/player/M…`). 영화는 작품 코드가 곧 재생 코드다(SD-40). 숫자는 1~9자리 —
 * 옛 영화는 `M38433`처럼 짧은 코드를 그대로 쓴다(11-17 실측).
 */
export const tvingMovieIdSchema = z.string().regex(/^M\d{1,9}$/)

/** TVING 판 — 자막판·더빙판(SD-13). */
export const tvingVersionSchema = z.enum(['SUB', 'DUB'])
export type TvingVersion = z.infer<typeof tvingVersionSchema>

/** TVING 묶음 코드(`season_code`). */
export const tvingBundleCodeSchema = z.string().regex(/^T\d{9}$/)

/** TVING 길이·구간의 초 상한(하루). */
export const TVING_SECONDS_MAX = 86_400

const tvingSecond = z.number().int().min(0).max(TVING_SECONDS_MAX)

/** 구간 `[시작, 끝]`(초), 시작 < 끝. 확장은 0~0 같은 빈 구간을 null로 바꿔 보낸다. */
export const tvingIntervalSchema = z
  .tuple([tvingSecond, tvingSecond])
  .refine(([start, end]) => start < end)

/**
 * TVING·쿠팡플레이 제목 — 1~500 코드 포인트(admin-api 검사와 같은 셈). 대조용이고 저장하지 않는다(NFR-3).
 */
const ottText = z.string().refine((text) => {
  const length = [...text].length
  return length >= 1 && length <= 500
})

/** `fixedParams`에 둘 수 없는 이름 — 확장이 요청마다 붙이는 칸이다. */
// [비공개] 플랫폼 내부 요청 칸 이름은 공개 저장소에서 제외
export const TVING_RESERVED_PARAMS = [] as const

/**
 * TVING 웹의 공개 apiKey와 고정 코드값(LD-15) — 값은 admin-api `GET /v1/cowatch-titles/tving-config`가 준다.
 * 화면은 그 응답을 이 스키마로 먼저 검사한다. 확장은 TVING 요청 쿼리에만 붙인다.
 */
export const tvingConfigSchema = z.strictObject({
  apiKey: z.string().regex(/^[A-Za-z0-9_-]{1,100}$/),
  fixedParams: z
    .record(
      z.string().regex(/^[A-Za-z][A-Za-z0-9_]{0,39}$/),
      z.string().regex(/^[A-Za-z0-9_.-]{1,100}$/),
    )
    .refine((params) => Object.keys(params).length <= 10)
    .refine((params) =>
      Object.keys(params).every(
        (key) => !(TVING_RESERVED_PARAMS as readonly string[]).includes(key),
      ),
    ),
})
export type TvingConfig = z.infer<typeof tvingConfigSchema>

/** 확장이 정리한 TVING 작품 하나 — admin-api 올리기 본문의 `collected`와 같은 모양(SPEC-FDH-409-admin §3.2). */
export const tvingCollectedTitleSchema = z.strictObject({
  tvingTitleId: tvingTitleIdSchema,
  bundleCode: tvingBundleCodeSchema.nullable(),
  seasonNo: z.number().int().min(0).max(10_000).nullable(),
  /** 대조용 작품명. 저장하지 않는다(NFR-3). */
  title: ottText.nullable(),
  /** 화수 순(같으면 `episode_sort` 순). 이 순서가 끼우기 순서다. */
  episodes: z
    .array(
      z.strictObject({
        videoId: tvingVideoIdSchema,
        /** TVING 화수(`frequency`) — 작품마다 1부터 센다. */
        number: z.number().int().min(0).max(100_000),
        title: ottText.nullable(),
        runtimeSec: z.number().int().min(1).max(TVING_SECONDS_MAX).nullable(),
        openingSec: tvingIntervalSchema.nullable(),
        recapSec: tvingIntervalSchema.nullable(),
      }),
    )
    .max(5_000)
    .refine(
      (episodes) =>
        new Set(episodes.map((episode) => episode.videoId)).size ===
        episodes.length,
    ),
})
export type TvingCollectedTitle = z.infer<typeof tvingCollectedTitleSchema>

// ── 쿠팡플레이 값 (cowatch-extension#66 계약서 §2·§5.2) ─────────

/** 쿠팡플레이 작품·회차 ID — 소문자 UUID(`/titles?titleId=…`·`/play/…/episode`). 대문자는 거절한다. */
const COUPANG_PLAY_UUID =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/

/** 쿠팡플레이 작품 ID. */
export const coupangPlayTitleIdSchema = z.string().regex(COUPANG_PLAY_UUID)

/** 쿠팡플레이 회차 ID. */
export const coupangPlayVideoIdSchema = z.string().regex(COUPANG_PLAY_UUID)

/** 쿠팡플레이 길이의 초 상한(하루). */
export const COUPANG_PLAY_SECONDS_MAX = 86_400

/**
 * 확장이 정리한 쿠팡플레이 작품 하나 — admin-api 올리기 본문의 `collected`와 같은 모양(계약서 §5.2).
 * 판·묶음·구간 칸은 없다(더빙은 따로인 작품, 구간은 쿠팡이 주지 않는다).
 */
export const coupangPlayCollectedTitleSchema = z.strictObject({
  coupangPlayTitleId: coupangPlayTitleIdSchema,
  /** 대조용 작품명. 저장하지 않는다(NFR-3). */
  title: ottText.nullable(),
  /** 시즌 순 → 시즌 안 화 순. 이 순서가 끼우기 순서다. */
  episodes: z
    .array(
      z.strictObject({
        videoId: coupangPlayVideoIdSchema,
        season: z.number().int().min(0).max(1_000),
        /** 시즌 안 화수(`episode`) — 시즌마다 1부터 센다. */
        number: z.number().int().min(0).max(100_000),
        title: ottText.nullable(),
        runtimeSec: z
          .number()
          .int()
          .min(1)
          .max(COUPANG_PLAY_SECONDS_MAX)
          .nullable(),
      }),
    )
    .max(5_000)
    .refine(
      (episodes) =>
        new Set(episodes.map((episode) => episode.videoId)).size ===
        episodes.length,
    ),
})
export type CoupangPlayCollectedTitle = z.infer<
  typeof coupangPlayCollectedTitleSchema
>

// ── 화면 → 확장 ─────────────────────────────────────────────

export const extensionRequestSchema = z.discriminatedUnion('type', [
  z.strictObject({ type: z.literal('hello') }),
  z.strictObject({
    type: z.literal('collect'),
    netflixTitleId: netflixId,
    query: videosQuerySchema,
  }),
  z.strictObject({
    type: z.literal('lookup'),
    videoIds: z.array(netflixId).min(1).max(2_000),
    query: videosQuerySchema,
  }),
  z.strictObject({ type: z.literal('resolve'), videoId: netflixId }),
  /** TVING 제목 검색 1번 — `P` 작품만, 규약 상한 50개(SD-11). TVING은 한 번에 20개까지 준다(작업 0 ⑥ 실측). */
  z.strictObject({
    type: z.literal('tving-search'),
    keyword: z.string().trim().min(1).max(100),
    config: tvingConfigSchema,
  }),
  /** 그 작품이 속한 묶음의 작품 목록(묶음 순). */
  z.strictObject({
    type: z.literal('tving-bundle'),
    tvingTitleId: tvingTitleIdSchema,
    config: tvingConfigSchema,
  }),
  /** 작품 하나의 회차 전부. */
  z.strictObject({
    type: z.literal('tving-collect'),
    tvingTitleId: tvingTitleIdSchema,
    config: tvingConfigSchema,
  }),
  /** 직접 넣기: 회차 코드(`E…`)의 소속 작품·길이·구간, 영화 코드(`M…`)의 길이·판. */
  z.strictObject({
    type: z.literal('tving-resolve'),
    videoId: z.union([tvingVideoIdSchema, tvingMovieIdSchema]),
    config: tvingConfigSchema,
  }),
  /** 쿠팡플레이 작품 하나의 회차 전부(시즌·화 순). */
  z.strictObject({
    type: z.literal('coupang-play-collect'),
    coupangPlayTitleId: coupangPlayTitleIdSchema,
  }),
  /** 직접 넣기: 회차 ID의 소속 작품. */
  z.strictObject({
    type: z.literal('coupang-play-resolve'),
    videoId: coupangPlayVideoIdSchema,
  }),
  /** 작업 중 화면이 10초마다 보낸다 — 받은 메시지가 서비스 워커 수명을 늘린다(실측). 답하지 않는다. */
  z.strictObject({ type: z.literal('ping') }),
])
export type ExtensionRequest = z.infer<typeof extensionRequestSchema>

// ── 확장 → 화면 ─────────────────────────────────────────────

/**
 * 실패 코드 — admin-api 슬러그 어휘와 같게 둬서 화면 문구표(`messages.ts`)를 그대로 쓴다.
 * `extension-disabled`(관리자가 팝업에서 확장을 껐다)만 확장 고유이고 화면이 서버에 보고하지 않는다.
 * `tving-*`는 TVING 메시지만, `coupang-play-*`는 쿠팡플레이 메시지만 낸다.
 */
export const EXTENSION_FAILURE_CODES = [
  'netflix-input-rejected',
  'netflix-unavailable',
  'netflix-changed',
  'tving-input-rejected',
  'tving-unavailable',
  'tving-changed',
  'coupang-play-input-rejected',
  'coupang-play-unavailable',
  'coupang-play-changed',
  'collect-timeout',
  'invalid-request',
  'extension-disabled',
] as const
export type ExtensionFailureCode = (typeof EXTENSION_FAILURE_CODES)[number]

/**
 * `netflix-input-rejected`·`tving-input-rejected`·`coupang-play-input-rejected`의 사유. `NOT_EPISODE`는
 * resolve에서만 난다. TVING은 `NOT_FOUND`·`NOT_EPISODE`만 쓴다. 쿠팡플레이는 `NOT_FOUND`·`NOT_TITLE`
 * (회차 ID를 작품 칸에)·`MOVIE`(영화를 작품 칸에)·`NOT_EPISODE`(시리즈 작품 ID를 회차 칸에)를 쓴다.
 */
export const EXTENSION_REJECT_REASONS = [
  'NOT_FOUND',
  'NOT_TITLE',
  'MOVIE',
  'NOT_AVAILABLE',
  'NOT_EPISODE',
] as const
export type ExtensionRejectReason = (typeof EXTENSION_REJECT_REASONS)[number]

export const extensionResponseSchema = z.discriminatedUnion('type', [
  z.strictObject({
    type: z.literal('hello'),
    protocol: z.number().int().positive(),
    version: z.string().regex(/^\d+\.\d+\.\d+$/),
    /** 관리자가 팝업에서 켜 두었는가. false면 작업 요청을 `extension-disabled`로 거절한다. */
    enabled: z.boolean(),
  }),
  z.strictObject({
    type: z.literal('progress'),
    stage: z.enum(['page', 'probe']),
    lookups: count,
    found: count,
  }),
  z.strictObject({ type: z.literal('collected'), title: collectedTitleSchema }),
  z.strictObject({
    type: z.literal('videos'),
    /** 요청한 ID마다 한 줄. 넷플릭스가 null을 준 ID는 나머지 칸이 null. */
    videos: z.array(
      z.strictObject({
        videoId: netflixId,
        type: z.string().max(50).nullable(),
        title: z.string().max(500).nullable(),
        parentShowId: netflixId.nullable(),
      }),
    ),
  }),
  /** resolve: 회차 ID가 넘어간 넷플릭스 작품. */
  z.strictObject({ type: z.literal('resolved'), netflixTitleId: netflixId }),
  /** tving-search: `P` 작품만, 검색 순. */
  z.strictObject({
    type: z.literal('tving-results'),
    items: z
      .array(
        z.strictObject({ tvingTitleId: tvingTitleIdSchema, title: ottText }),
      )
      .max(50),
  }),
  /** tving-bundle: 묶음 순. 묶음 코드가 없으면 `bundleCode` null에 그 작품 하나. */
  z.strictObject({
    type: z.literal('tving-bundle'),
    bundleCode: tvingBundleCodeSchema.nullable(),
    titles: z
      .array(
        z.strictObject({
          tvingTitleId: tvingTitleIdSchema,
          title: ottText.nullable(),
          seasonNo: z.number().int().min(0).max(10_000).nullable(),
          episodeCount: count.nullable(),
        }),
      )
      .min(1)
      .max(200),
  }),
  z.strictObject({
    type: z.literal('tving-collected'),
    title: tvingCollectedTitleSchema,
  }),
  /**
   * tving-resolve: 회차 코드면 그 회차가 속한 TVING 작품(`P…`)과 길이·구간, 판은 null. 영화 코드면
   * `tvingTitleId`가 그 영화 코드이고 판이 있다(SD-41). 영화 코드인데 판이 없거나 그 반대면 거절한다.
   */
  z
    .strictObject({
      type: z.literal('tving-resolved'),
      tvingTitleId: z.union([tvingTitleIdSchema, tvingMovieIdSchema]),
      runtimeSec: z.number().int().min(1).max(TVING_SECONDS_MAX).nullable(),
      openingSec: tvingIntervalSchema.nullable(),
      recapSec: tvingIntervalSchema.nullable(),
      version: tvingVersionSchema.nullable(),
    })
    .refine(
      (resolved) =>
        tvingMovieIdSchema.safeParse(resolved.tvingTitleId).success ===
        (resolved.version !== null),
    ),
  z.strictObject({
    type: z.literal('coupang-play-collected'),
    title: coupangPlayCollectedTitleSchema,
  }),
  /**
   * coupang-play-resolve: 회차 ID가 속한 쿠팡플레이 작품과 그 회차의 길이(`running_time` 초, 없으면 null).
   * 영화 ID면 소속 작품은 그 영화 자신이고 길이는 영화의 `running_time`이다(규약 6).
   */
  z.strictObject({
    type: z.literal('coupang-play-resolved'),
    coupangPlayTitleId: coupangPlayTitleIdSchema,
    runtimeSec: z
      .number()
      .int()
      .min(1)
      .max(COUPANG_PLAY_SECONDS_MAX)
      .nullable(),
  }),
  z.strictObject({
    type: z.literal('failed'),
    code: z.enum(EXTENSION_FAILURE_CODES),
    reason: z.enum(EXTENSION_REJECT_REASONS).optional(),
    netflixTitleId: netflixId.optional(),
    /** `tving-bundle`·`tving-collect` 실패에만 싣는다(요청한 작품 코드). */
    tvingTitleId: tvingTitleIdSchema.optional(),
    /** `coupang-play-collect` 실패에만 싣는다(요청한 작품 ID). */
    coupangPlayTitleId: coupangPlayTitleIdSchema.optional(),
  }),
])
export type ExtensionResponse = z.infer<typeof extensionResponseSchema>
