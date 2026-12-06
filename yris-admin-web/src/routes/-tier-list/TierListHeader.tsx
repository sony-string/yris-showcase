import type { ReactNode } from 'react'
import { Link } from '@tanstack/react-router'
import { useQuery } from '@tanstack/react-query'
import {
  tierPendingChatReportCountQueryOptions,
  tierPendingReportCountQueryOptions,
} from '@/api/tier-list'
import { PageHeading } from '../-cowatch-titles/ui'
import { TIER_MESSAGES } from './messages'

const TAB_CLASS =
  '-mb-px flex items-center gap-1.5 border-b-2 px-3.5 py-2.5 text-[14px]'

/**
 * 네 탭이 같이 쓰는 머리 — h1 · 탭마다 다른 설명 · 탭 링크(SPEC-FDH-392-admin-web §2 메뉴와 탭).
 *
 * 활성 탭의 원천은 주소다. 「작품」(`/contents/tier-list`)은 다른 세 탭의 접두라 정확히 일치할 때만 켠다.
 * 「신고」 숫자는 댓글·채팅의 처리 대기 묶음 수(`pendingTotal`)를 더한 값이고 0이면 숨긴다.
 */
export function TierListHeader({
  description,
  aside,
}: {
  description: string
  aside?: ReactNode
}) {
  const commentPending = useQuery(tierPendingReportCountQueryOptions())
  const chatPending = useQuery(tierPendingChatReportCountQueryOptions())
  const pendingCount = (commentPending.data ?? 0) + (chatPending.data ?? 0)

  return (
    <>
      <PageHeading
        title={TIER_MESSAGES.title}
        description={description}
        aside={aside}
      />
      <nav
        aria-label="티어리스트 설정 메뉴"
        className="border-border flex gap-1 border-b"
      >
        <TabLink to="/contents/tier-list" exact>
          작품
        </TabLink>
        <TabLink to="/contents/tier-list/boards">티어표</TabLink>
        <TabLink to="/contents/tier-list/comments">댓글</TabLink>
        <TabLink to="/contents/tier-list/reports">
          신고
          {/* 숫자는 그림이고 이름은 「신고 처리 대기 n건」이다 — 공백 글자가 없으면 「신고처리」로 붙는다. */}
          {pendingCount > 0 && (
            <>
              {' '}
              <span
                aria-hidden
                className="bg-red-vivid text-on-accent rounded-full px-[7px] py-px text-[11px] leading-[16px] font-bold"
              >
                {pendingCount}
              </span>
              <span className="sr-only">{`처리 대기 ${pendingCount}건`}</span>
            </>
          )}
        </TabLink>
      </nav>
    </>
  )
}

function TabLink({
  to,
  exact = false,
  children,
}: {
  to:
    | '/contents/tier-list'
    | '/contents/tier-list/boards'
    | '/contents/tier-list/comments'
    | '/contents/tier-list/reports'
  exact?: boolean
  children: ReactNode
}) {
  return (
    <Link
      to={to}
      activeOptions={{ exact, includeSearch: false }}
      className={TAB_CLASS}
      // 활성·비활성 색을 한 요소에 함께 걸지 않는다 — 특정성이 같아 유틸리티 정렬 순서가 승패를 정한다.
      activeProps={{ className: 'border-brand-coral text-primary font-bold' }}
      inactiveProps={{ className: 'text-secondary border-transparent' }}
    >
      {children}
    </Link>
  )
}
