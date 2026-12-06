import { z } from 'zod'

/**
 * 재발급 계약의 Zod 경계(SPEC-FDH-234-ext-shell §3.4 · ARCH §5.4 `POST /auth/refresh`).
 * core-web `src/schemas/auth.ts`와 같이 성공 응답은 `strictObject`다.
 */

/** `POST /auth/refresh` 200 — AT는 응답 바디로만 온다. */
export const refreshResponseSchema = z.strictObject({
  accessToken: z.string().min(1),
})

/** 오류 봉투 — 분기는 `type` 슬러그만 본다. 확장 멤버가 늘어도 깨지지 않게 느슨하게 둔다. */
export const problemSchema = z.looseObject({ type: z.string() })

/**
 * AT 본문에서 읽는 칸(검증 없이 읽음 — 서명 검증은 서버 몫). 시각은 초 단위. `kind`는 회원 토큰이면 없거나
 * 시스템 계정 값이고, 비회원 토큰이면 `GUEST`다 — 어디에 실을지 가르는 데만 쓴다.
 */
export const accessTokenClaimsSchema = z.looseObject({
  sub: z.string().min(1),
  iat: z.number(),
  exp: z.number(),
  kind: z.string().optional(),
})

/** 저장된 AT(ARCH §4 `auth`). `expiresAt`은 받은 시각 + (`exp` − `iat`), 밀리초. */
export const storedAuthSchema = z.strictObject({
  accessToken: z.string().min(1),
  expiresAt: z.number(),
})

export type AccessTokenClaims = z.infer<typeof accessTokenClaimsSchema>
export type StoredAuth = z.infer<typeof storedAuthSchema>
