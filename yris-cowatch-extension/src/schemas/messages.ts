import { z } from 'zod'
import { VIDEO_ID_PATTERN } from '@/lib/ott/providers'
import { accountStateSchema } from '@/schemas/account'

/**
 * 확장 메시지 스키마(SPEC-FDH-234-ext-shell §3.4 · ARCH §5.1·§5.5).
 *
 * 외부 메시지(웹 → 확장)는 모양만 여기 두고 처리기는 ext-handoff(FDH-271)다. 내부 메시지는
 * `auth/get-token` 하나만 골격 몫이고, `room/*`·`tab/revert` 다섯은 ext-handoff가 이 파일에 더한다.
 */

/**
 * 웹·확장 규약 번호(LD-7). 메시지 코드와 함께 배포돼야 해서 환경 변수로 떼지 않는다.
 *
 * 2 — 비회원을 아는 확장(비회원 쿠키로 토큰을 받아 넘겨받은 방에 비회원으로 들어간다). 웹은 비회원을 넘길
 * 때만 2 이상을 요구하고 회원은 1로도 넘긴다. 받는 메시지 모양은 1과 같다(필드를 더하기만 함).
 *
 * 3 — TVING을 아는 확장(ARCH-FDH-409 LD-17). 웹은 TVING 방에서만 3 이상을 요구하고 넷플릭스 방은
 * 그대로다. 받는 메시지 모양은 2와 같다(`open-room.ottUrl`에 TVING 주소가 올 수 있음).
 *
 * 4 — 쿠팡플레이를 아는 확장(cowatch-extension#66 계약 §8). 웹은 쿠팡플레이 방에서만 4 이상을 요구한다.
 * 받는 메시지 모양은 3과 같다(`open-room.ottUrl`에 쿠팡플레이 주소가 올 수 있음).
 */
export const PROTOCOL_VERSION = 4

// ── 외부 메시지(ARCH §5.1, 계약 4-3 + SD-8) ──
// 웹이 보내는 요청 셋은 `looseObject`다 — 규약은 필드를 더하기만 하고 받는 쪽은 모르는 필드를
// 무시한다(SD-8). 엄격하게 받으면 웹이 필드 하나만 더해도 메시지가 통째로 버려지고, 웹은 응답을
// 기다리지 않아(`open-room`) 그 사실을 모른다. 확장이 만드는 응답은 그대로 `strictObject`다.

export const pingRequestSchema = z.looseObject({ type: z.literal('ping') })

export const pingResponseSchema = z.strictObject({
  installed: z.literal(true),
  protocolVersion: z.number().int(),
})

export const openRoomRequestSchema = z.looseObject({
  type: z.literal('open-room'),
  roomId: z.string().min(1),
  /** 생성 직후엔 웹이 OTT 주소를 몰라 `null`이다(ARCH §5.1). 넷플릭스·TVING·쿠팡플레이 재생 화면 주소. */
  ottUrl: z.string().nullable(),
})

export const requestUpdateRequestSchema = z.looseObject({
  type: z.literal('request-update'),
})

export const requestUpdateResponseSchema = z.strictObject({
  status: z.enum(['update_available', 'no_update', 'throttled']),
})

export const externalRequestSchema = z.discriminatedUnion('type', [
  pingRequestSchema,
  openRoomRequestSchema,
  requestUpdateRequestSchema,
])

export type ExternalRequest = z.infer<typeof externalRequestSchema>
export type PingResponse = z.infer<typeof pingResponseSchema>
export type RequestUpdateResponse = z.infer<typeof requestUpdateResponseSchema>

// ── 내부 메시지(ARCH §5.5) ──

/** `rejected`는 401을 받은 AT — 저장된 AT가 그 값일 때만 새로 받는다. */
export const getTokenRequestSchema = z.strictObject({
  type: z.literal('auth/get-token'),
  rejected: z.string().min(1).optional(),
})

/** 토큰은 회원·비회원 모두 `accessToken` 하나로 준다 — 어느 쪽인지는 계정 상태가 알린다. */
export const getTokenResponseSchema = z.union([
  z.strictObject({ accessToken: z.string().min(1) }),
  z.strictObject({ state: accountStateSchema.exclude(['signed-in', 'guest']) }),
])

export type GetTokenRequest = z.infer<typeof getTokenRequestSchema>
export type GetTokenResponse = z.infer<typeof getTokenResponseSchema>

// ── 패널 포트(ARCH §5.3 패널 열림·닫힘) ──

/** 패널이 백그라운드 포트 `panel`을 열고 처음 보내는 창 ID. */
export const PANEL_PORT_NAME = 'panel'

export const panelOpenMessageSchema = z.strictObject({
  type: z.literal('panel/open'),
  windowId: z.number().int(),
})

// ── 내부 메시지: 방 짝(ARCH §5.5, 정본 SPEC-FDH-234-ext-handoff §3.2) ──
// 처리기는 백그라운드 ext-handoff(`lib/handoff/room-pairs.ts`) 하나다. `room/*`은 확장 페이지만,
// `tab/revert`는 OTT 탭 스크립트만 보낼 수 있다(지금은 넷플릭스 탭만 보낸다).

/** 회차 열기·「다시 찾기」(LD-11). 주소는 처리기가 OTT 주소인지 본다(`providerOf`). */
export const roomOpenTabRequestSchema = z.strictObject({
  type: z.literal('room/open-tab'),
  roomId: z.string().min(1),
  url: z.string(),
})

export const roomOpenTabResponseSchema = z.union([
  z.strictObject({ tabId: z.number().int() }),
  z.strictObject({ error: z.literal('invalid-url') }),
])

/** 그 탭과 짝지은 방(LD-4). 패널이 자기가 붙은 탭으로 묻는다. */
export const roomCurrentRequestSchema = z.strictObject({
  type: z.literal('room/current'),
  tabId: z.number().int(),
})

export const roomCurrentResponseSchema = z.string().min(1).nullable()

/** 두 짝 기록에서 그 방을 지운다. 응답은 없다. */
export const roomForgetRequestSchema = z.strictObject({
  type: z.literal('room/forget'),
  roomId: z.string().min(1),
})

/** 그 방과 짝지은 OTT 탭(SD-22). */
export const roomTabRequestSchema = z.strictObject({
  type: z.literal('room/tab'),
  roomId: z.string().min(1),
})

export const roomTabResponseSchema = z
  .strictObject({ tabId: z.number().int() })
  .nullable()

/**
 * 같은 페이지 안에서 바뀐 회차 코드를 원래 코드로 되돌린다(LD-13). 응답은 없다. 처리기가 보낸 탭 OTT의
 * 코드 식으로 다시 본다(SPEC-FDH-409-extension §3.4 표 2).
 */
export const tabRevertRequestSchema = z.strictObject({
  type: z.literal('tab/revert'),
  videoId: z.string().regex(VIDEO_ID_PATTERN),
})

export const roomRequestSchema = z.discriminatedUnion('type', [
  roomOpenTabRequestSchema,
  roomCurrentRequestSchema,
  roomForgetRequestSchema,
  roomTabRequestSchema,
  tabRevertRequestSchema,
])

export type RoomRequest = z.infer<typeof roomRequestSchema>
export type RoomOpenTabRequest = z.infer<typeof roomOpenTabRequestSchema>
export type RoomOpenTabResponse = z.infer<typeof roomOpenTabResponseSchema>
export type RoomCurrentRequest = z.infer<typeof roomCurrentRequestSchema>
export type RoomTabResponse = z.infer<typeof roomTabResponseSchema>
