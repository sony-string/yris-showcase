import { z } from 'zod'

/**
 * 콜백 착지 search param — **모달 표시 상태의 정본**이다 (SPEC-FDH-28-auth-fe §3.1 · §5).
 *
 * 진입로가 둘(OAuth 콜백 302 / refresh 403)인데 **같은 param으로 수렴**하므로 모달을 여는
 * 조건이 한 군데에만 산다. 새로고침해도 티켓 쿠키 수명(10분) 안에서는 같은 모달이 복원된다
 * (케이스 43).
 *
 * 소유 라우트는 `__root`다 — 403 재동의 게이트는 어느 라우트에서든 터질 수 있고, 그때
 * "현재 라우트에 param만 얹는" 이동이 성립해야 한다. `/` 전용으로 두면 정책 문서 페이지에서
 * 막힌 요청이 모달을 띄우지 못한다.
 */
export const authSearchSchema = z.object({
  // `catch(undefined)`가 핵심이다 — 주소창에서 사람이 고칠 수 있는 값이라 위조·오타가 정상
  // 입력이다. 알 수 없는 값은 모달 없음으로 떨어진다(§3.1).
  auth: z
    .enum(['consent_required', 'reconsent_required', 'error'])
    .optional()
    .catch(undefined),
  // 콤마 조인 슬러그. 개별 값 검증은 `parsePolicySlugs`가 한다(§3.1 — 여기서 배열로 쪼개면
  // URL 왕복에서 형태가 바뀌어 `replace` navigate가 무한 루프를 만든다).
  policies: z.string().optional().catch(undefined),
})

export type AuthSearch = z.infer<typeof authSearchSchema>
