import { z } from 'zod'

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
 *
 * 확장 `src/sync/engine/schemas.ts`에서 받는 상태 검사만 복사했다(SPEC-FDH-344-chat-web §3.1) — 작품 조회와
 * 넷플릭스 탭 메시지 검사는 웹 채팅 화면이 쓰지 않는다.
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
  // 방장이 누른 넷플릭스 건너뛰기(SPEC-FDH-376 §3) — 모르는 값이어도 방송을 버리지 않고 줄 만들기가 거른다.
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
