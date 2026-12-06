import { z } from 'zod'

/**
 * 어드민 인증 스키마 (SPEC-FDH-133-auth-fe §3 · 계약 정본은 ARCH-FDH-133 §5).
 *
 * 응답은 전부 여기를 지난다 — 서버가 계약과 다르게 주면 조용히 깨지는 대신 즉시 throw 한다
 * (`frontend/conventions.md` §5).
 */

/**
 * 로그인 200과 세션 조회 200이 같은 모양이라 스키마도 하나다(ARCH §5).
 *
 * `expiresAt`은 **ISO-8601 UTC**이고 남은 시간 계산의 유일한 입력이다(ARCH §6 D-4).
 * 오프셋 표기(`+09:00`)를 받지 않는 것은 의도다 — 계약이 UTC로 못 박혀 있어, 다른 표기가
 * 오면 표시가 아홉 시간 어긋난 채 도는 대신 여기서 멈춘다.
 */
export const adminSessionSchema = z.object({
  accountId: z.string(),
  expiresAt: z.iso.datetime(),
})

export type AdminSession = z.infer<typeof adminSessionSchema>

/** `POST /auth/login` 요청 본문(ARCH §5). 값 검증은 서버 몫이고 여기는 모양만 잡는다. */
export const loginRequestSchema = z.object({
  id: z.string(),
  password: z.string(),
})

export type LoginRequest = z.infer<typeof loginRequestSchema>

/**
 * RFC 9457 ProblemDetail 중 **FE가 보는 것은 `type` 슬러그 하나**다(SPEC §3.3).
 *
 * 나머지 필드를 통과시키는 것은 서버가 카탈로그를 늘려도 파싱이 깨지지 않게 하려는 것이다.
 * ⚠ `detail`은 진단용 영문이라 화면에 그리지 않는다(SPEC-FDH-133-auth-be §3.2).
 */
export const problemDetailSchema = z.looseObject({
  type: z.string(),
})
