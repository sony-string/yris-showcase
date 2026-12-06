import { z } from 'zod'

/**
 * 계정 상태(ARCH §4 `account` · `chrome.storage.session`). 백그라운드만 쓴다(LD-1).
 *
 * `uid`(JWT `sub`)는 회원(`signed-in`)과 비회원(`guest`)일 때만 있고 나머지 셋은 `null`이다.
 * 비회원은 웹에서 만든 비회원 쿠키로 받은 토큰의 번호다 — 회원 번호와 겹치지 않는다.
 *
 * 확장 `src/schemas/account.ts`를 복사했다 — 웹 채팅 화면은 세션 저장소의 토큰에서 이 모양을 만든다
 * (`lib/cowatch/account.ts`, SPEC-FDH-344-chat-web §3.1).
 */
export const accountStateSchema = z.enum([
  'signed-in',
  'guest',
  'signed-out',
  'reconsent-required',
  'unreachable',
])

export const accountSchema = z.union([
  z.strictObject({ state: z.literal('signed-in'), uid: z.string().min(1) }),
  z.strictObject({ state: z.literal('guest'), uid: z.string().min(1) }),
  z.strictObject({
    state: accountStateSchema.exclude(['signed-in', 'guest']),
    uid: z.null(),
  }),
])

export type AccountState = z.infer<typeof accountStateSchema>
export type Account = z.infer<typeof accountSchema>
/** 토큰을 받는 상태 — 회원과 비회원. */
export type IdentifiedState = 'signed-in' | 'guest'
/** 토큰을 받지 못하는 상태. */
export type UnavailableState = Exclude<AccountState, IdentifiedState>

/** 회원 또는 비회원인가 — 같이보기 방에 들어가고 채팅할 수 있는 상태다. */
export function hasIdentity(state: string): state is IdentifiedState {
  return state === 'signed-in' || state === 'guest'
}
