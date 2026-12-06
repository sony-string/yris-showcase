import { Component, Suspense } from 'react'
import type { ReactNode } from 'react'
import { Link, useParams } from '@tanstack/react-router'
import { useSuspenseQuery } from '@tanstack/react-query'
import { Skeleton } from '@astryxdesign/core'
import { animeHeaderQueryOptions } from '@/api/anime'
import { WORKSPACE_TABS } from '@/lib/workspace-tabs'

/**
 * 작품 워크스페이스 공통 탭바 (SPEC-FDH-134-workspace-nav §3 · ARCH-FDH-134 LD-1).
 *
 * `작품 메뉴` 라벨 · 작품 제목 · 탭 14개로 이뤄진다. 레이아웃 라우트가 한 번만 마운트하고
 * 탭 전환은 `<Outlet/>` 자식만 바꾸므로, 이 컴포넌트는 전환 중에 자리를 옮기거나 사라지지
 * 않는다(NFR-2).
 *
 * 조형은 Figma `Navigation - 작품 검수 탭`(960:1862) 실측이고, 탭의 개수·순서·이름은
 * `PRD-FDH-134 §4`가 정본이다(SD-7 — 시안은 9개다).
 *
 * 상태를 갖지 않는다. 활성 표시의 유일한 원천은 현재 URL이고 그 판정은 라우터가 한다 —
 * URL을 직접 파싱하거나 클릭 이력을 두지 않는다.
 */
export function WorkspaceTabs() {
  const { animeId } = useParams({ from: '/anime/$animeId' })

  return (
    <header className="flex shrink-0 items-center gap-6">
      {/* `min-w`는 제목 자리 3상태가 흔한 값에서 같은 폭을 쓰게 하는 바닥이다 — 없으면 로딩
          스켈레톤 폭과 확정 제목 폭이 달라 제목이 도착하는 순간 탭바가 가로로 밀린다
          (SPEC §3 37·38이 세로축에 못 박은 것과 같은 이유다). 96px은 1440 실측에서
          «탭바 961 + 간격 24»를 빼고 남는 111px 예산 안이라, 이 자리 때문에 1440에서
          가로 스크롤이 생기지 않는다(§8 22). 그보다 긴 제목·오류 문구는 그대로 늘어나고
          그때는 탭바가 줄어 스크롤된다 — 그 구간은 LD-4가 이미 허용한 동작이다. */}
      <div className="flex min-w-[96px] shrink-0 flex-col gap-1">
        <span className="text-brand-coral text-[11px] font-bold tracking-[0.4px]">
          작품 메뉴
        </span>
        {/* 작품이 바뀌면 경계를 새로 세운다 — 없으면 이전 작품의 실패 상태를 물고 온다. */}
        <TitleSlot key={animeId} animeId={Number(animeId)} />
      </div>

      {/* 잘리면 가로로 민다(LD-4). 접기·숨김·줄바꿈이 없어야 마지막 탭까지 손이 닿는다(NFR-1).
          폭은 늘리지 않는다 — 기본 flex 아이템이라 내용만큼 선다(1440 실측 961px · 가용 1096).
          창이 좁아지면 `min-w-0`이 허용한 만큼 줄어든 뒤 그 안에서 스크롤된다.
          시안 높이 54는 안쪽(=탭 38 + 패딩 8×2)이고 테두리 1px 두 줄이 그 바깥에 붙어
          실제 바깥 높이는 56이다. `min-h`인 것은 자리를 차지하는 스크롤바가 붙는 환경에서
          고정 높이면 그 스크롤바가 잘려 «밀 수 있다»는 단서가 사라지기 때문이다(§8 27·28). */}
      <nav
        aria-label="작품 워크스페이스 탭"
        className="border-border bg-surface flex min-h-[54px] min-w-0 items-center gap-1 overflow-x-auto rounded-lg border p-2"
      >
        {WORKSPACE_TABS.map((tab) => (
          <Link
            key={tab.to}
            to={tab.to}
            params={{ animeId }}
            className="flex h-[38px] shrink-0 items-center rounded-md px-3.5 text-[13px] font-bold whitespace-nowrap"
            // 활성·비활성 색을 한 요소에 함께 걸지 않는다 — 특정성이 같아 유틸리티 정렬
            // 순서가 승패를 정하고 활성 표시가 빠진다(`SPEC-FDH-131-shell §8` 실측).
            activeProps={{ className: 'bg-accent text-on-accent' }}
            inactiveProps={{ className: 'text-secondary' }}
          >
            {tab.label}
          </Link>
        ))}
      </nav>
    </header>
  )
}

/**
 * 제목 자리 — `로딩(스켈레톤)` → `확정` 또는 `오류` 셋 중 하나다.
 *
 * 에러 바운더리가 서스펜스 **바깥**이라야 조회 실패가 탭바까지 올라가지 않는다. 이 순서가
 * 뒤집히면 제목 하나 때문에 탭 14개가 함께 사라진다(FR-1 · §2 FR-4 4항).
 */
function TitleSlot({ animeId }: { animeId: number }) {
  return (
    <TitleErrorBoundary>
      <Suspense fallback={<TitleSkeleton />}>
        <WorkspaceTitle animeId={animeId} />
      </Suspense>
    </TitleErrorBoundary>
  )
}

/**
 * 레이아웃 `loader`가 걸어 둔 프리페치를 읽는다 — 여기서 새 요청이 나가는 것이 아니라
 * 같은 키(`['anime', animeId, 'header']`)의 결과를 기다린다.
 */
function WorkspaceTitle({ animeId }: { animeId: number }) {
  const { data } = useSuspenseQuery(animeHeaderQueryOptions(animeId))
  const titleKo = data.titleKo?.trim() ?? ''

  // 응답에 로마자·영문·원제가 실려 와도 대신 쓰지 않는다 — 폴백은 식별자 하나뿐이다
  // (SD-10 · SD-6). 공백만 있는 값은 없는 값과 같이 본다.
  return (
    <p className="text-primary text-[17px] leading-[22px] font-bold">
      {titleKo === '' ? `작품 #${animeId}` : titleKo}
    </p>
  )
}

/**
 * 로딩 자리. 스피너가 아니라 **확정 제목과 같은 높이의 스켈레톤**인 것이 요점이다 —
 * 높이가 다르면 제목이 채워지는 순간 탭바가 밀려 NFR-2가 깨진다.
 *
 * 폭은 정하지 않는다(`Skeleton` 기본 `100%`) — 위 `min-w-[96px]` 상자를 그대로 채워
 * 확정 제목과 같은 폭에서 출발한다. 폭을 따로 박으면 그 값이 상자와 어긋나 세로축에서
 * 막은 밀림이 가로축으로 되돌아온다.
 */
function TitleSkeleton() {
  return (
    <div role="status" aria-label="작품 제목 불러오는 중">
      <Skeleton height={22} radius={1} />
    </div>
  )
}

interface TitleErrorBoundaryState {
  hasError: boolean
}

/**
 * 제목 조회 실패를 이 자리에 가둔다 — 탭바와 탭 14개는 그대로 서 있고 이동도 계속 된다.
 *
 * 재시도 버튼을 두지 않는다. 헤더는 표시 전용이고(FR-9) 실패해도 막히는 것이 없어,
 * 재시도는 브라우저 새로고침에 맡긴다(§8 19·20).
 *
 * React 19에도 함수형 대체물이 없어 클래스로 둔다(`react-error-boundary` 미설치).
 */
class TitleErrorBoundary extends Component<
  { children: ReactNode },
  TitleErrorBoundaryState
> {
  state: TitleErrorBoundaryState = { hasError: false }

  static getDerivedStateFromError(): TitleErrorBoundaryState {
    return { hasError: true }
  }

  render(): ReactNode {
    if (this.state.hasError) {
      return (
        <p className="text-secondary text-[13px] leading-[22px]">
          제목을 불러오지 못했습니다
        </p>
      )
    }
    return this.props.children
  }
}
