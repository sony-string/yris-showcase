import { z } from 'zod'

/**
 * 방 상태가 읽는 스냅샷 칸과 방 알림(SPEC-FDH-234-ext-room §3.4 · 계약 4-1·4-4 FDH-253 PR #176판).
 *
 * 골격 `roomSnapshotSchema`와 같은 판단으로 `looseObject`만 쓰고 §5.1이 읽는 칸만 검사한다.
 * 봉투의 `eventId`·`roomId`·`at`은 ext-connection이 거르고 나눠 주므로 여기서는 읽지 않는다.
 */

/** 식별 코드 — `#` 없는 숫자 6자리(계약 2-3). */
const nicknameCodeSchema = z.string().regex(/^[0-9]{6}$/)

/** 참여자 줄. `isHost`는 발행 시점 값이라 읽지 않는다 — 방장은 방 상태로 가린다(계약 4-4). */
export const memberSchema = z.looseObject({
  userId: z.string().min(1),
  nickname: z.string().nullable(),
  nicknameCode: nicknameCodeSchema.nullable(),
})

export type Member = z.infer<typeof memberSchema>

const hostSchema = z.looseObject({
  userId: z.string().min(1),
  nickname: z.string().nullable(),
  nicknameCode: nicknameCodeSchema.nullable(),
})

/**
 * 곧 끝남 마감 시각 — 확장으로 보는 회원이 0명이 되어 방이 끝나기를 기다리는 동안 서버가 스냅샷과 참여자
 * 변화분에 싣고 풀리면 지운다(envelope `at`과 같은 시각 형식, 없으면 null). **필드 이름은 여기 한 곳**이다.
 * 모양이 틀려도 스냅샷·변화분을 버리지 않게 무엇이든 받고 `closingAtOf`가 가린다.
 */
const CLOSING_AT = 'closingAt'
const closingAtShape = { [CLOSING_AT]: z.unknown().optional() }

/** 마감 시각 — 문자열이면 그 값, null이면 없음, 칸이 없거나 모양이 틀리면 `undefined`(모름). */
export function closingAtOf(container: {
  [CLOSING_AT]?: unknown
}): string | null | undefined {
  const value = container[CLOSING_AT]
  if (typeof value === 'string') return value
  return value === null ? null : undefined
}

/** 스냅샷(계약 4-1)에서 방 상태가 읽는 칸. `hostVersion`·`members`·`memberVersion`은 null 가능. */
export const roomStateSnapshotSchema = z.looseObject({
  ...closingAtShape,
  roomId: z.string().min(1),
  status: z.enum(['LIVE', 'ENDED']),
  host: hostSchema,
  hostVersion: z.number().int().nullable(),
  members: z.array(memberSchema).nullable(),
  memberVersion: z.number().int().nullable(),
  episodeRange: z.looseObject({
    start: z.looseObject({ cowatchEpisodeId: z.number().int() }),
  }),
})

export type RoomStateSnapshot = z.infer<typeof roomStateSnapshotSchema>

/** 참여자 변화분 — 버전이 가진 값 + 1이어야 적용(계약 4-4). */
export const viewerCountEventSchema = z.looseObject({
  type: z.literal('room.viewer-count'),
  payload: z.looseObject({
    ...closingAtShape,
    memberVersion: z.number().int(),
    hostUserId: z.string().min(1),
    hostVersion: z.number().int(),
    joined: z.array(memberSchema),
    left: z.array(z.string().min(1)),
  }),
})

export const hostChangedEventSchema = z.looseObject({
  type: z.literal('room.host-changed'),
  payload: z.looseObject({
    host: hostSchema,
    hostVersion: z.number().int(),
  }),
})

export const memberKickedEventSchema = z.looseObject({
  type: z.literal('room.member-kicked'),
  payload: z.looseObject({ userId: z.string().min(1) }),
})

/**
 * `reason`은 비회원의 끝난 화면만 쓴다 — 회원이 모두 나가 끝났으면(`EMPTY_TIMEOUT`) 그 사유를 알린다. 회원
 * 화면은 사유와 상관없이 같은 문구다.
 */
export const roomEndedEventSchema = z.looseObject({
  type: z.literal('room.ended'),
  payload: z.looseObject({ reason: z.string().nullable() }),
})

export const youWereKickedEventSchema = z.looseObject({
  type: z.literal('you-were-kicked'),
  payload: z.looseObject({}),
})

export const roomEventSchema = z.discriminatedUnion('type', [
  viewerCountEventSchema,
  hostChangedEventSchema,
  memberKickedEventSchema,
  roomEndedEventSchema,
  youWereKickedEventSchema,
])

export type RoomEvent = z.infer<typeof roomEventSchema>
export type ViewerCountPayload = z.infer<
  typeof viewerCountEventSchema
>['payload']
export type HostChangedPayload = z.infer<
  typeof hostChangedEventSchema
>['payload']

/** 내보내기 오류 본문(계약 1-3 ProblemDetail) — `type` 슬러그만 읽는다. */
export const problemSlugSchema = z.looseObject({ type: z.string() })
