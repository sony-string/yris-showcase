import { Fragment } from 'react'
import { useTranslation } from 'react-i18next'
import { POLICY_NAME_KEYS, POLICY_ROUTES } from '@/lib/policies'
import type { PolicySlug } from '@/schemas/policies'

/** 미리 보기로 거는 문서 — 개인정보 처리방침과 이용약관 둘 다. */
const POLICY_LINK_SLUGS = [
  'privacy-policy',
  'terms',
] as const satisfies readonly PolicySlug[]

/**
 * 정책 문서 두 개를 가운뎃점으로 이은 새 탭 링크 — 로그인 창 아래와 같이보기 비회원 참여의 나이 확인 옆에 건다.
 * 새 탭이라 떠 있는 창과 입력·체크가 그대로 남는다.
 */
export function PolicyLinks() {
  const { t } = useTranslation()

  return (
    <div className="flex items-center gap-2 text-sm">
      {POLICY_LINK_SLUGS.map((slug, index) => (
        <Fragment key={slug}>
          {index > 0 && (
            <span aria-hidden="true" className="text-secondary">
              ·
            </span>
          )}
          <a
            href={POLICY_ROUTES[slug]}
            target="_blank"
            rel="noopener"
            className="text-primary font-medium underline underline-offset-4"
          >
            {t(POLICY_NAME_KEYS[slug])}
          </a>
        </Fragment>
      ))}
    </div>
  )
}
