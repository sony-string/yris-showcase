import { API_BASE_URL, apiRequest } from '@/lib/api-client'
import { browserNavigation } from '@/lib/navigation'
import { markSessionHint } from '@/lib/session-hint'
import { visitorIdHeaders } from '@/lib/visitor-id'
import {
  reconsentSubmissionSchema,
  signupSubmissionSchema,
  type ReconsentSubmission,
  type SignupSubmission,
} from '@/schemas/auth'

/**
 * 인증 엔드포인트의 소비부 (SPEC-FDH-28-auth-fe §3 · 짝: `schemas/auth.ts`).
 *
 * 요청 본문도 `parse()`를 지난다 — 응답만 검증하면 **우리가 잘못 만든 본문**은 서버의 400으로만
 * 드러나고, 그 400은 §3.4에서 "일시 오류"로 뭉개져 원인이 화면에 남지 않는다.
 *
 * `/auth/*`에는 방문자 번호 쿠키가 닿지 않는다 — 가입·재동의·로그아웃·탈퇴는 번호 사본을 헤더로
 * 실어 이용 기록이 같은 번호로 이어지게 한다(사본이 없으면 헤더 없이 보낸다).
 */

/**
 * OAuth 시작 — 302 리다이렉트 체인이라 **브라우저 전체 이동**이다(§2 · 케이스 2).
 *
 * fetch로 부르면 Google 인가 화면이 XHR 응답으로 돌아와 아무 일도 일어나지 않는다.
 *
 * 떠나기 전에 로그인 흔적을 남긴다(FDH-234 SD-33) — 돌아오면 RT 쿠키가 생겨 있는데, 흔적이 없으면
 * 돌아온 첫 부팅이 재발급을 건너뛰어 방금 로그인한 사람이 비로그인으로 보인다.
 */
export function startGoogleOAuth(): void {
  markSessionHint()
  browserNavigation.assign(`${API_BASE_URL}/auth/oauth/google`)
}

/**
 * 가입 확정 — 성공은 204이고 **AT는 오지 않는다**(FDH-103 §3.2). 호출부가 이어서 부팅 refresh를
 * 돌아 세션을 세운다(§5 제출 시퀀스 ①②③).
 *
 * 티켓 쿠키로 인증하므로 `auth: false`다 — Bearer도, 401·403 자동 복구도 붙이지 않는다.
 * 붙이면 동의 게이트가 자기 자신을 재귀 호출한다.
 */
export async function submitSignup(
  submission: SignupSubmission,
): Promise<void> {
  await apiRequest('/auth/signup', {
    method: 'POST',
    body: signupSubmissionSchema.parse(submission),
    headers: visitorIdHeaders(),
  })
}

/** 재동의 확정 — 개정분 동의만 담는다(프로필 없음 — ARCH §5). */
export async function submitReconsent(
  submission: ReconsentSubmission,
): Promise<void> {
  await apiRequest('/auth/reconsent', {
    method: 'POST',
    body: reconsentSubmissionSchema.parse(submission),
    headers: visitorIdHeaders(),
  })
}

/** 로그아웃 — RT 쿠키만 쓰는 멱등 경로라 서버는 항상 204다. */
export async function requestLogout(): Promise<void> {
  await apiRequest('/auth/logout', {
    method: 'POST',
    headers: visitorIdHeaders(),
  })
}

/** 탈퇴 — AT가 필요하다(soft-delete + 세션 종료를 서버가 한 트랜잭션으로 한다 — ARCH §6 D-1). */
export async function withdrawAccount(): Promise<void> {
  await apiRequest('/auth/me', {
    method: 'DELETE',
    auth: true,
    headers: visitorIdHeaders(),
  })
}
