import type { ReactNode } from 'react'
import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'

/**
 * 상단 네비 4슬롯 — 메인 · 애니 가이드 · 같이보기 · 이벤트.
 *
 * Figma `Header`(node `17:2`) 정합 — 라벨 아래 2px `active-indicator`가 붙고, 활성 항목만
 * 채워지며 레이블 웨이트가 Bold로 바뀐다.
 *
 * 모바일에서도 **DOM은 한 벌**이고 CSS로만 접는다(결정 2026-07-25) — 드로어용 링크를 따로 두면
 * 같은 이름의 링크가 두 개가 되어 `getByRole`이 깨진다.
 *
 * '같이보기'는 같이보기 화면으로 가는 `<Link>` 하나뿐이다. 준비중 배너·알림 신청 CTA는 메인
 * 화면의 몫이라 셸 chrome에 올리지 않는다.
 */

interface NavigationBarProps {
  /** 모바일에서 햄버거로 펼쳤는지. `md` 이상에서는 이 값과 무관하게 항상 펼쳐진다. */
  isOpen?: boolean
  /** 이벤트 목록에 NEW를 켠 카드가 있는지 — 「이벤트」 칸에 N 배지를 단다. 조회 전·실패면 `false`다. */
  hasNewEvent?: boolean
  /** 칸을 누를 때 — 모바일에서 펼친 메뉴를 접는다. */
  onItemClick?: () => void
}

export function NavigationBar({
  isOpen = false,
  hasNewEvent = false,
  onItemClick,
}: NavigationBarProps) {
  const { t } = useTranslation()

  // 영어 칸 이름(「Watch together」 등)은 한국어보다 길어 4칸이 되면서 md~xl 폭에서 오른쪽 그룹(검색·언어·계정)을
  // 침범한다 — 그 구간의 영어만 칸 사이를 좁힌다. 한국어는 시안 간격 그대로다.
  // 모바일에서 펼친 메뉴는 본문 위에 얹히므로 본문이 쓰는 층(가이드 머리의 하트·공유·오류 신고 줄 z-10, 목차 단추·챗봇
  // 시트 z-30)보다 위에 선다. 대화 상자·알림 막대(z-50)는 메뉴를 덮는다.
  return (
    <nav
      className={`${isOpen ? 'flex' : 'hidden'} bg-surface border-border absolute inset-x-0 top-full z-40 flex-col gap-4 border-b px-4 py-4 md:static md:z-auto md:flex md:flex-row md:items-center md:gap-6 md:border-0 md:bg-transparent md:px-0 md:py-0 md:[&:lang(en)]:gap-4 xl:[&:lang(en)]:gap-6`}
    >
      <Link to="/" activeOptions={{ exact: true }} onClick={onItemClick}>
        {({ isActive }) => (
          <NavSlotLabel isActive={isActive}>{t('nav.main')}</NavSlotLabel>
        )}
      </Link>
      {/* FDH-27 목록 등장으로 메인 앵커에서 /anime 경로로 승격(ARCH-FDH-26 §3 FR-5 승격 조건). */}
      <Link to="/anime" onClick={onItemClick}>
        {({ isActive }) => (
          <NavSlotLabel isActive={isActive}>{t('nav.animeGuide')}</NavSlotLabel>
        )}
      </Link>
      <Link to="/cowatch" onClick={onItemClick}>
        {({ isActive }) => (
          <NavSlotLabel isActive={isActive}>{t('nav.cowatch')}</NavSlotLabel>
        )}
      </Link>
      {/* 이벤트 목록(#179). 그 아래 화면(티어표 `/event/tierlists`)에서도 활성이다 — 학생회·쿠루미·시청 유형 화면은
          머리줄 자체가 없다. N 배지는 정보라 글자 대신 링크 이름이 알린다(배지 글자는 낭독에서 뺀다). */}
      <Link
        to="/event"
        aria-label={hasNewEvent ? t('nav.eventsNew') : undefined}
        onClick={onItemClick}
      >
        {({ isActive }) => (
          <NavSlotLabel
            isActive={isActive}
            badge={hasNewEvent ? t('nav.newBadge') : null}
          >
            {t('nav.events')}
          </NavSlotLabel>
        )}
      </Link>
    </nav>
  )
}

/**
 * 칸 라벨 + 활성 밑줄. `badge`(N)는 PC에서 글자 오른쪽 위에 떠서 밑줄 폭·칸 폭에 끼어들지 않고, 햄버거로 펼친
 * 세로 목록에서는 글자 바로 옆에 선다.
 */
function NavSlotLabel({
  isActive,
  badge = null,
  children,
}: {
  isActive: boolean
  badge?: string | null
  children: ReactNode
}) {
  return (
    <span className="flex flex-col items-center gap-1">
      <span className="relative flex items-center gap-1.5">
        <span
          className={`text-lg whitespace-nowrap ${isActive ? 'text-primary font-bold' : 'text-secondary font-medium'}`}
        >
          {children}
        </span>
        {badge !== null && (
          <span
            aria-hidden="true"
            className="bg-list-badge-new text-on-list-badge-new flex size-4 shrink-0 items-center justify-center rounded-full text-[10px] leading-none font-bold md:absolute md:-top-1.5 md:-right-4.5"
          >
            {badge}
          </span>
        )}
      </span>
      <span
        aria-hidden="true"
        className={`h-0.5 w-full ${isActive ? 'bg-primary' : 'bg-transparent'}`}
      />
    </span>
  )
}
