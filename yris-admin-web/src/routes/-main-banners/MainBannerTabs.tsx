import type { ReactNode } from 'react'
import { Link } from '@tanstack/react-router'

const TABS = [
  { to: '/main-banners', label: '배너' },
  { to: '/main-banners/order', label: '배너 순서 설정' },
] as const

interface MainBannerTabsProps {
  /** 탭 줄 오른쪽 — 목록은 「+ 새 배너」, 순서 설정은 같이보기 섹션 스위치. */
  actions: ReactNode
}

/**
 * 「메인 배너」 머리 — 제목과 두 화면(배너 · 배너 순서 설정)을 오가는 탭.
 *
 * 탭은 주소를 바꾸는 링크다. 활성 표시는 현재 주소로만 정한다(라우터 판정).
 */
export function MainBannerTabs({ actions }: MainBannerTabsProps) {
  return (
    <div className="flex flex-col gap-4">
      {/* 높이는 키 큰 쪽(순서 설정의 스위치 카드 68px)에 맞춘다 — 탭을 오갈 때 탭 줄이 들썩이지 않게. */}
      <div className="flex min-h-[68px] items-start justify-between gap-6">
        <div className="flex flex-col gap-1">
          <h1 className="text-primary text-[26px] font-bold">메인 배너</h1>
          <p className="text-secondary text-[13px]">
            메인 맨 위 캐러셀에 띄울 배너를 만들고, 한국어·영어 × PC·모바일 네
            칸에 넣어요.
          </p>
        </div>
        {actions}
      </div>
      <nav
        aria-label="메인 배너 메뉴"
        className="border-border flex gap-1 border-b"
      >
        {TABS.map((tab) => (
          <Link
            key={tab.to}
            to={tab.to}
            activeOptions={{ exact: true }}
            className="-mb-px border-b-2 px-[14px] py-[10px] text-[14px]"
            // 활성·비활성 색을 한 요소에 함께 걸지 않는다 — 특정성이 같아 정렬 순서가 승패를 정한다.
            activeProps={{ className: 'border-accent text-primary font-bold' }}
            inactiveProps={{ className: 'text-secondary border-transparent' }}
          >
            {tab.label}
          </Link>
        ))}
      </nav>
    </div>
  )
}
