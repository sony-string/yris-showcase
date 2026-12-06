import { z } from 'zod'
import { policySlugSchema } from '@/schemas/policies'

/**
 * 인증 계약의 Zod 경계 (SPEC-FDH-28-auth-fe §3.6 · 짝: `api/auth.ts`).
 *
 * 성공 응답·요청 본문은 전부 `strictObject`다 — 여분 필드가 조용히 통과하면 계약 드리프트를
 * 놓친다. 예외는 오류 봉투 하나뿐이고 그 이유는 `schemas/problem-detail.ts`에 적혀 있다.
 */

/** `POST /auth/refresh` 200 — AT는 **응답 바디로만** 온다(auth.md — 리다이렉트 URL에 싣지 않는다). */
export const refreshResponseSchema = z.strictObject({
  accessToken: z.string().min(1),
})

/**
 * `POST /auth/guest` 요청 본문 — 비회원 쿠키가 없을 때만 싣는다. 쿠키가 있으면 본문 없이 보내 같은
 * 비회원으로 다시 받는다. 「만 14세 이상이에요」를 확인한 사람만 새 비회원이 된다.
 */
export const guestStartSchema = z.strictObject({
  ageConfirmed: z.literal(true),
})

/** `POST /auth/guest` 200 — 비회원 AT도 응답 바디로만 온다. 신원은 비회원 쿠키가 든다. */
export const guestTokenResponseSchema = z.strictObject({
  accessToken: z.string().min(1),
})

/** 동의 1건 — `version`은 각 정책 문서 조회 응답의 `version`을 그대로 되돌려주는 값이다(§2). */
export const consentSchema = z.strictObject({
  policySlug: policySlugSchema,
  version: z.number().int().positive(),
})

/**
 * 가입 본문의 프로필 — **생년월일 하나다**(SPEC-FDH-128-fe §3.5 · ARCH §6 D-11).
 *
 * 닉네임·성별·국가는 가입 트랜잭션이 채우고(발급 이름·`ZZ`·`OTHER`) 사용자 입력은 퍼널 2/2가
 * 프로필 저장 계약으로 보낸다. 두 계약이 같은 형식을 쓰던 시절의 `profileFormSchema`는 그래서
 * 없어졌다(SD-26 · SD-27).
 */
export const signupProfileSchema = z.strictObject({
  birthDate: z.iso.date(),
})

/**
 * `POST /auth/signup` 요청 본문.
 *
 * **`lang` 필드가 없다** — 동의 이력에 표시 언어를 기록하지 않기로 확정됐다(ARCH §4 ⑦ ·
 * `user_policy_consent.lang` 제거). 표시 언어가 무엇이든 본문은 같다.
 */
export const signupSubmissionSchema = z.strictObject({
  consents: z.array(consentSchema).min(1),
  profile: signupProfileSchema,
})

export type SignupSubmission = z.infer<typeof signupSubmissionSchema>

/** `POST /auth/reconsent` 요청 본문 — 개정분 동의만 담는다(프로필 없음 — ARCH §5). */
export const reconsentSubmissionSchema = z.strictObject({
  consents: z.array(consentSchema).min(1),
})

export type ReconsentSubmission = z.infer<typeof reconsentSubmissionSchema>

/**
 * 오류 봉투에서 `type` 슬러그만 — 같이보기 채팅 화면의 복사한 코드(`lib/cowatch/chat/kick.ts`)가 읽는다.
 * 확장 `src/schemas/auth.ts`를 복사한 것이다. 웹 공용 래퍼의 봉투는 `schemas/problem-detail.ts`다.
 */
export const problemSchema = z.looseObject({ type: z.string() })

/**
 * AT 본문에서 읽는 칸 — 같이보기 채팅 화면이 만료 시각과 `uid`(`sub`)를 얻는 데만 쓴다(검증 없이 읽음 —
 * 서명 검증은 서버 몫, `lib/cowatch/jwt.ts`). 시각은 초 단위. 확장 `src/schemas/auth.ts`를 복사한 것이다.
 */
export const accessTokenClaimsSchema = z.looseObject({
  sub: z.string().min(1),
  iat: z.number(),
  exp: z.number(),
})

export type AccessTokenClaims = z.infer<typeof accessTokenClaimsSchema>
