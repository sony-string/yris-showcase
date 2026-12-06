import type { MouseEvent, ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { browser } from 'wxt/browser'
import { useLanguage } from '@/hooks/use-language'
import { env } from '@/lib/env'

/** 웹 정책 문서 경로 — core-web `src/lib/policies.ts` `POLICY_ROUTES`와 같다. */
const POLICY_PATHS = {
  terms: '/policies/terms',
  privacy: '/policies/privacy-policy',
} as const

/** 12px · 줄높이 18px · Medium · 보조 글자 색. */
const TEXT = 'text-secondary text-[12px] leading-[18px] font-medium'

/**
 * 이용약관 · 개인정보처리방침 링크 줄 — 채팅 설정 패널의 언어 선택란 아래와 방 밖 화면(`HandoffScreen` ·
 * P29) 맨 끝에 둔다. 주소는 웹 정책 문서에 지금 패널 언어를 `?lang=`으로 붙인 것이다(웹이 들어올 때 읽는다).
 * 패널 언어를 바꾸면 주소도 따라 바뀐다.
 */
export function PolicyLinks({ className = '' }: { className?: string }) {
  const { t } = useTranslation()
  const { language } = useLanguage()

  return (
    <nav
      aria-label={t('panel.policy.label')}
      className={`flex flex-wrap items-center gap-1.5 ${className}`}
    >
      <PolicyLink
        href={`${env.webBaseUrl}${POLICY_PATHS.terms}?lang=${language}`}
      >
        {t('panel.policy.terms')}
      </PolicyLink>
      <span aria-hidden="true" className={TEXT}>
        ·
      </span>
      <PolicyLink
        href={`${env.webBaseUrl}${POLICY_PATHS.privacy}?lang=${language}`}
      >
        {t('panel.policy.privacy')}
      </PolicyLink>
    </nav>
  )
}

/**
 * 링크 하나 — 화면 읽기 프로그램에 링크로 읽히게 `<a href>`로 두고, 누르면 패널의 다른 웹 이동과 같이
 * `tabs.create`로 새 탭을 연다(`lib/handoff/web-lobby.ts`). 패널과 넷플릭스 탭은 그대로 둔다.
 * 포커스 테두리는 같은 화면의 Astryx 버튼과 같은 2px `color/accent`다.
 */
function PolicyLink({ href, children }: { href: string; children: ReactNode }) {
  function handleClick(event: MouseEvent<HTMLAnchorElement>) {
    event.preventDefault()
    void Promise.resolve(browser.tabs.create({ url: href })).catch(() => {})
  }

  return (
    <a
      href={href}
      target="_blank"
      rel="noreferrer"
      onClick={handleClick}
      className={`${TEXT} focus-visible:outline-accent-bg rounded-[4px] decoration-1 underline-offset-[3px] hover:underline focus-visible:underline focus-visible:outline-2 focus-visible:outline-offset-2`}
    >
      {children}
    </a>
  )
}
