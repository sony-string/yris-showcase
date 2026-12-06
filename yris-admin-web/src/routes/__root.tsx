import type { QueryClient } from '@tanstack/react-query'
import {
  Link,
  Outlet,
  createRootRouteWithContext,
  redirect,
  useRouterState,
} from '@tanstack/react-router'
import { TanStackRouterDevtools } from '@tanstack/react-router-devtools'
import { ReactQueryDevtools } from '@tanstack/react-query-devtools'
import { AdminSidebar } from '@/components/AdminSidebar'
import { ConfirmProvider } from '@/components/confirm/ConfirmProvider'
import { adminSessionQueryOptions } from '@/api/auth'
import { ApiError } from '@/lib/fetch-client'

interface RouterContext {
  queryClient: QueryClient
}

/**
 * 가드의 화이트리스트는 이 경로 하나다 — 나머지 전 경로가 보호 대상이라 후속 스토리
 * (FDH-135~147)는 라우트 파일만 더하면 자동으로 보호된다(ARCH-FDH-133 §3 성질 3).
 */
const LOGIN_PATH = '/login'

/** 셸 루트. `/`는 index 라우트가 첫 메뉴로 보낸다(SPEC-FDH-131-shell §2). */
const SHELL_ROOT_PATH = '/'

function isUnauthenticated(error: unknown): boolean {
  return error instanceof ApiError && error.status === 401
}

/**
 * 조회가 실패한 것이 아니라 **취소된** 경우.
 *
 * TanStack Query는 진행 중인 조회의 마지막 관측자가 떨어지면 그 조회를 취소한다. 이동이
 * 겹치는 순간에 실제로 나온다 — 취소는 결과를 모른다는 뜻이라 통과시키면 안 된다.
 */
function isCancelledLookup(error: unknown): boolean {
  return (
    error instanceof Error &&
    (error.name === 'CancelledError' || error.name === 'AbortError')
  )
}

export const Route = createRootRouteWithContext<RouterContext>()({
  beforeLoad: async ({ context, location }) => {
    if (location.pathname === LOGIN_PATH) {
      // 화이트리스트라 세션을 묻지 않는다 — 로그인 페이지 새로고침이 왕복을 만들지 않고,
      // 401 뒤 이 경로로 넘어올 때 조회가 한 번 더 나가지도 않는다(SPEC §8).
      // 캐시에 세션이 있다는 것은 로그인 상태로 이 경로에 왔다는 뜻이라 폼 대신 셸로
      // 되돌린다 — 가드는 양방향이다(ARCH §3 성질 4).
      if (context.queryClient.getQueryData(adminSessionQueryOptions.queryKey)) {
        throw redirect({ to: SHELL_ROOT_PATH })
      }
      return
    }

    try {
      // ⚠ await 다 — 조회가 끝나기 전에는 보호 페이지가 한 프레임도 그려지지 않는다
      // (US-2 AC2). 새로고침 땐 이 호출이 곧 세션 복원이다(쿠키는 살고 캐시만 비었다).
      await context.queryClient.ensureQueryData(adminSessionQueryOptions)
    } catch (error) {
      // 401은 "세션이 없다"는 확답이고, 취소는 "모른다"다. 닫힘이 기본이라 둘 다 로그인으로
      // 보낸다 — 확인되지 않은 세션으로 보호 페이지를 그리지 않는다(ARCH §1).
      if (isUnauthenticated(error) || isCancelledLookup(error)) {
        throw redirect({ to: LOGIN_PATH, search: { redirect: location.href } })
      }
      // 계약 위반(스키마 불일치)·네트워크 장애까지 삼키면 원인이 화면에서 사라지고
      // "로그인해도 안 되는 로그인 페이지"가 된다.
      throw error
    }
  },
  component: AdminShell,
  // 컨텐츠 슬롯 자리에 렌더되므로 골격을 다시 두르지 않는다 — 두르면 사이드바가 두 번 그려진다.
  notFoundComponent: NotFound,
})

/**
 * 전 화면 공통 셸 (SPEC-FDH-131-shell §2 · ARCH-FDH-131 §3).
 *
 * 후속 스토리는 자기 라우트 파일의 `Route.component`만 채운다 — 이 파일을 고치지 않는 것이
 * PRD SC-2다. 조형은 Figma `08.1A · 1440 · 어드민 셸 · 기본`(node 1586:356) 실측이다.
 * FDH-133의 가드·골격 분기는 그 SC-2의 **의도된 예외**다(ARCH-FDH-133 §7).
 */
function AdminShell() {
  // 판정 원천은 **현재 URL**이다 — 세션 유무로 가르면 조회 실패 구간에 사이드바가 깜빡인다.
  //
  // ⚠ 그 URL은 `location`이 아니라 `resolvedLocation`이다. `location`은 이동을 시작하는
  // 순간 새 경로로 바뀌어 가드가 아직 세션을 묻는 중인데도 사이드바가 먼저 마운트된다.
  // 그러면 세션 패널의 쿼리 관측자가 붙었다 곧바로 떨어지고, TanStack Query가 관측자를 잃은
  // **진행 중인 세션 조회를 취소**해 가드가 `CancelledError`를 받는다(실측 — 로그아웃 직후
  // 뒤로 가기에서 에러 화면이 떴다).
  const pathname = useRouterState({
    select: (state) => (state.resolvedLocation ?? state.location).pathname,
  })
  const isLoginRoute = pathname === LOGIN_PATH

  return (
    <ConfirmProvider>
      <div className="bg-body flex min-h-screen">
        {!isLoginRoute && <AdminSidebar />}

        <main
          className={
            isLoginRoute
              ? 'flex min-w-0 flex-1 flex-col items-center justify-center gap-2.5 px-6 py-12'
              : 'flex min-w-0 flex-1 flex-col gap-2.5 px-12 py-11'
          }
        >
          <Outlet />
        </main>
      </div>

      {import.meta.env.DEV && (
        <>
          {/* 기본 자리(bottom-left)가 사이드바 하단 세션 패널의 로그아웃 버튼을 정확히 덮어
              dev 서버에서 그 버튼을 누를 수 없다(실측). 배포본에는 없는 컴포넌트지만 이
              슬라이스의 검증 기준이 로컬 dev 서버라(ARCH §11) 자리를 옮긴다. */}
          <TanStackRouterDevtools position="top-right" />
          <ReactQueryDevtools initialIsOpen={false} />
        </>
      )}
    </ConfirmProvider>
  )
}

/** 어드민 웹에는 i18n을 두지 않으므로 문구를 코드에 직접 쓴다(§3). */
function NotFound() {
  return (
    <>
      <h1 className="text-primary text-[26px] font-bold">
        페이지를 찾을 수 없습니다
      </h1>
      <Link to="/anime" className="text-brand-coral text-[13px] underline">
        작품 대시보드로 이동
      </Link>
    </>
  )
}
