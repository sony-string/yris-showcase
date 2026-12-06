import { z } from 'zod'
import {
  isVideoIdOf,
  parseProvider,
  providerOf,
  VIDEO_ID_PATTERN,
  type Provider,
} from '@/lib/ott/providers'

/**
 * 싱크 엔진이 받는 값의 검사(SPEC-FDH-233-sync-engine §3.2·§3.4 · ARCH-FDH-233 §5.2·§5.3 ·
 * 계약 4-1·6-1·6-2, SD-17).
 *
 * 받는 쪽 검사라 모르는 칸은 버린다(`z.object` 기본). 받는 상태는 두 모양이다 — 방 스냅샷 `sync`는
 * 공유 타입 `SyncState` 여섯 칸(위치 상태), `sync.state` 방송 payload와 `GET …/sync` 응답은 B 본문
 * (전체 상태)이다. 한 릴리스 동안 중립값으로 오는 `autoPlayInMs`·`autoPlayArmed`·`runtimeMs`·
 * `requestId`는 선언하지 않아 있든 없든 받고 쓰지 않는다(LD-15). 전체 상태의 `status`는 다섯 값 밖이면
 * 메시지를 버리고, `cause`·`urlStatus`는 문자열로 받아 아는 값만 가른다. 검사에 실패하면 `null`을
 * 주고 부르는 쪽은 그 메시지를 통째로 버린다(§2 「상태 받기」).
 */

// ── 받는 상태(§3.2) ──

const episodeSchema = z.object({
  cowatchEpisodeId: z.number().int(),
  season: z.number().int().nullable(),
  episode: z.number().int().nullable(),
})

const ottSchema = z.object({
  provider: z.string(),
  videoId: z.string().nullable(),
  url: z.string().nullable(),
  urlStatus: z.string(),
})

/** 위치 상태 — 방 스냅샷 `sync`(공유 타입 `SyncState` 여섯 칸, 계약 4-1·6-2). */
export const syncPositionSchema = z.object({
  episode: episodeSchema,
  playing: z.boolean(),
  positionMs: z.number().int().nonnegative(),
  referenceAt: z.string(),
  syncVersion: z.number().int(),
  ott: ottSchema.nullable(),
})

/** 엔진이 받아들이는 재생 상태 다섯(§2 「상태 받기」, SD-22·SD-26). 그 밖의 값이면 메시지를 버린다. */
export const SYNC_STATUSES = [
  'PREPARING',
  'PLAYING',
  'PAUSED',
  'BUFFERING',
  'AD',
] as const
export type SyncStatus = (typeof SYNC_STATUSES)[number]

/** 전체 상태 — `sync.state` 방송 payload·`GET …/sync` 응답(B 본문, 계약 6-2). */
export const syncStateFullSchema = syncPositionSchema.extend({
  status: z.enum(SYNC_STATUSES),
  completed: z.boolean(),
  finalEpisode: z.boolean(),
  changeVersion: z.number().int().nullable(),
  reportSeq: z.number().int().nullable(),
  reportIntervalMs: z.number().int().positive(),
  hostReporting: z.boolean(),
  hostGraceMs: z.number().int().nonnegative(),
  cause: z.string().nullable(),
  /** 이 방송을 낳은 보고의 건너뛰기 종류(SPEC-FDH-376 §3). 옛 서버는 없음, 모르는 값도 받는다. */
  skip: z.string().nullish(),
})

export type SyncPosition = z.infer<typeof syncPositionSchema>
export type SyncStateFull = z.infer<typeof syncStateFullSchema>

/** 스냅샷 `sync` 하나를 위치 상태로 검사한다. 모양이 틀리면 `null`(통째로 버림). */
export function parseSyncPosition(raw: unknown): SyncPosition | null {
  const parsed = syncPositionSchema.safeParse(raw)
  return parsed.success ? parsed.data : null
}

/** 방송 payload·조회 응답 하나를 전체 상태로 검사한다. 모양이 틀리거나 `status`가 다섯 밖이면 `null`. */
export function parseSyncStateFull(raw: unknown): SyncStateFull | null {
  const parsed = syncStateFullSchema.safeParse(raw)
  return parsed.success ? parsed.data : null
}

/** 싱크 방송의 유일한 봉투 type(ARCH-FDH-233 §5.2). */
export const SYNC_STATE_EVENT = 'sync.state'

/** 봉투(계약 4-4)에서 읽는 두 칸. `eventId`로 중복을 거르지 않는다(§3.2). */
const syncEnvelopeSchema = z.object({ type: z.string(), payload: z.unknown() })

/**
 * `onMessage(roomId, 'sync')`가 넘긴 봉투를 풀어 검사한다. 봉투가 아니거나 type이
 * `sync.state`가 아니면(계약 1-2 모르는 값 무시) `null`.
 */
export function parseSyncBroadcast(body: unknown): SyncStateFull | null {
  const envelope = syncEnvelopeSchema.safeParse(body)
  if (!envelope.success || envelope.data.type !== SYNC_STATE_EVENT) return null
  return parseSyncStateFull(envelope.data.payload)
}

// ── 작품 조회(§3.2, 계약 4-1·6-1 「확장 회차 이동」) ──

/** 방 스냅샷(계약 4-1)에서 작품 ID만. */
const snapshotTitleSchema = z.looseObject({
  anime: z.looseObject({ cowatchTitleId: z.number().int() }),
})

/** 방 스냅샷 본문에서 작품 ID를 읽는다. 모양이 맞지 않으면 `null`(「다음 화」만 쓰지 못함). */
export function parseSnapshotTitleId(snapshot: unknown): number | null {
  const parsed = snapshotTitleSchema.safeParse(snapshot)
  return parsed.success ? parsed.data.anime.cowatchTitleId : null
}

/**
 * 방 스냅샷 본문의 방 OTT(SPEC-FDH-409-extension §3.4 표 5). OTT 목록(`NETFLIX`·`TVING`·`COUPANG_PLAY`)
 * 밖이거나 없으면 `null` —
 * 엔진이 싱크 상태 `ott.provider`, 그다음 `NETFLIX`로 정한다(§2.5).
 */
export function parseSnapshotProvider(snapshot: unknown): Provider | null {
  if (typeof snapshot !== 'object' || snapshot === null) return null
  return parseProvider((snapshot as Record<string, unknown>).provider)
}

/** `[시작, 끝]` 초 — 0 이상 정수이고 끝 > 시작일 때만(`[0, 0]`은 아님). */
const secondsRangeSchema = z
  .tuple([z.number().int().nonnegative(), z.number().int().nonnegative()])
  .refine(([start, end]) => end > start)

/** 링크 한 항목(§3.4 표 3). 길이·구간 칸 하나가 틀려도 항목을 버리지 않고 `null`로 둔다. */
const titleLinkFieldsSchema = z.looseObject({
  provider: z.string(),
  videoId: z.string(),
  url: z.string(),
  runtimeSec: z.number().int().positive().nullable().catch(null),
  openingSec: secondsRangeSchema.nullable().catch(null),
  recapSec: secondsRangeSchema.nullable().catch(null),
})

export interface TitleLink {
  provider: Provider
  videoId: string
  url: string
  runtimeSec: number | null
  openingSec: [number, number] | null
  recapSec: [number, number] | null
}

/**
 * 링크 하나를 읽는다. 모르는 OTT·그 OTT 코드 식이 아닌 코드·그 OTT 주소가 아닌 주소면 항목을 버린다
 * (`null`).
 */
function parseTitleLink(raw: unknown): TitleLink | null {
  const parsed = titleLinkFieldsSchema.safeParse(raw)
  if (!parsed.success) return null
  const { videoId, url, runtimeSec, openingSec, recapSec } = parsed.data
  const provider = parseProvider(parsed.data.provider)
  if (provider === null || !isVideoIdOf(provider, videoId)) return null
  if (providerOf(url) !== provider) return null
  return { provider, videoId, url, runtimeSec, openingSec, recapSec }
}

/**
 * 회차 `links`(SPEC-FDH-409-extension §3.4 표 3). 키가 없으면(옛 서버) `undefined` — 넷플릭스 방만 옛
 * 칸으로 링크를 만든다(§2.5). 버릴 항목은 걸러 내고 작품 전체는 버리지 않는다.
 */
const titleLinksSchema = z
  .array(z.unknown())
  .transform((links) =>
    links.flatMap((raw) => {
      const link = parseTitleLink(raw)
      return link === null ? [] : [link]
    }),
  )
  .optional()
  .catch(undefined)

/** `GET /v1/cowatch/titles/{cowatchTitleId}`(계약 6-1)에서 쓰는 칸만. */
export const titleEpisodesSchema = z.looseObject({
  seasons: z.array(
    z.looseObject({
      number: z.number().int(),
      episodes: z.array(
        z.looseObject({
          cowatchEpisodeId: z.number().int(),
          number: z.number().int(),
          netflixVideoId: z.string().nullable(),
          netflixUrl: z.string().nullable(),
          urlStatus: z.string(),
          /** 옛 칸 — `links`가 없을 때 넷플릭스 방 대체의 길이에만(§3.4 표 3). */
          runtimeSec: z.number().int().nullable().optional().catch(null),
          links: titleLinksSchema,
        }),
      ),
    }),
  ),
})

export type TitleEpisodes = z.infer<typeof titleEpisodesSchema>

/** 작품 조회 응답을 검사한다. 맞지 않으면 `null`(엔진에는 `onTitle(null)`). */
export function parseTitleEpisodes(raw: unknown): TitleEpisodes | null {
  const parsed = titleEpisodesSchema.safeParse(raw)
  return parsed.success ? parsed.data : null
}

// ── OTT 탭 메시지 소비 검사(§3.4, 이름·칸은 ARCH-FDH-234 §5.6 · SPEC-FDH-409-extension §3.4 표 1) ──

/** 두 OTT 코드 식의 합 — 탭 쪽 `player-messages.ts`와 같다. 옛 키 `netflixVideoId`는 받지 않는다. */
const videoIdSchema = z.string().regex(VIDEO_ID_PATTERN)

/**
 * 탭 → 패널 중 엔진이 받는 넷. `player/ready`는 골격 통로가 `onReady`로만 주므로 여기 없다.
 * 모르는 칸은 버린다(칸은 더하기만 함). `durationMs`는 양의 정수만 받는다.
 */
export const tabToPanelSchema = z.discriminatedUnion('type', [
  z.object({
    type: z.literal('player/state'),
    videoId: videoIdSchema,
    positionMs: z.number().int().nonnegative(),
    durationMs: z.number().int().positive(),
    paused: z.boolean(),
    ended: z.boolean(),
    seeking: z.boolean(),
    buffering: z.boolean(),
    adPlaying: z.boolean().optional(),
    /**
     * TVING 페이지 구간 초(SPEC-FDH-409-extension §3.4 표 1 · SD-36). 표 3 `openingSec`과 같은 검사식이고,
     * 틀리면 그 칸만 버린다 — `player/state` 전체는 버리지 않는다.
     */
    pageOpeningSec: secondsRangeSchema.optional().catch(undefined),
    pageRecapSec: secondsRangeSchema.optional().catch(undefined),
  }),
  z.object({ type: z.literal('player/lost') }),
  z.object({
    type: z.literal('player/blocked'),
    input: z.enum(['pointer', 'key']),
  }),
  /** 막은 넷플릭스 「다음 화」 버튼 누름(§2 「다음 화」, SD-38). */
  z.object({ type: z.literal('player/next-pressed') }),
  /** 넷플릭스 오프닝·요약 건너뛰기 버튼 누름(SPEC-FDH-376). 방장 보고 중이면 다음 `seek` 보고에 싣는다. */
  z.object({
    type: z.literal('player/skip-pressed'),
    kind: z.enum(['intro', 'recap']),
  }),
])

export type TabToPanel = z.infer<typeof tabToPanelSchema>

/** `PlayerChannel.onMessage`로 온 값을 검사한다. 모양이 맞지 않으면 `null`(버림). */
export function parseTabMessage(msg: unknown): TabToPanel | null {
  const parsed = tabToPanelSchema.safeParse(msg)
  return parsed.success ? parsed.data : null
}
