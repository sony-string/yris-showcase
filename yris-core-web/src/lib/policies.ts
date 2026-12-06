import type { PolicySlug } from '@/schemas/policies'

/**
 * 정책 문서의 표시 메타 — **표시명은 서버가 아니라 i18n 번들이 소유한다**(§9).
 *
 * 서버는 본문·버전·발행일만 준다. 푸터·동의 모달 링크·페이지 제목이 같은 키를 공유하므로
 * 이름을 세 군데에 적어 두지 않는다.
 */
export const POLICY_NAME_KEYS = {
  'privacy-policy': 'policy.privacy.name',
  terms: 'policy.terms.name',
} as const satisfies Record<PolicySlug, string>

/** 라우트 경로(§3.1). 새 탭 링크는 타입 체크되는 `<Link>`를 못 쓰므로 이 표를 참조한다. */
export const POLICY_ROUTES = {
  'privacy-policy': '/policies/privacy-policy',
  terms: '/policies/terms',
} as const satisfies Record<PolicySlug, string>
