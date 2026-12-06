import type { ReactElement, ReactNode } from 'react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import {
  RouterProvider,
  createMemoryHistory,
  createRouter,
} from '@tanstack/react-router'
import { act, render } from '@testing-library/react'
import { ConfirmProvider } from '@/components/confirm/ConfirmProvider'
import { routeTree } from '@/routeTree.gen'
import { createMockSession, setMockSession } from '@/mocks/handlers'
import { setSessionEndTarget } from '@/lib/session-end'
import type { AdminSession } from '@/schemas/auth'

/**
 * 셸 통합 테스트 공용 래퍼 (SPEC-FDH-131-shell §4 · testing.md §3).
 *
 * 검증은 유닛 테스트만 쓴다 — **새로고침은 해당 URL에서 라우터를 새로 만들어 렌더하는 것으로
 * 대신한다.** 활성 표시의 원천이 현재 URL 하나뿐이라 그 경로가 실제 새로고침과 같은 입력을 만든다.
 */

/** 셸 테스트가 인증 전제로 쓰는 계정 — MSW 목 계정과 같은 값이다. */
export const TEST_ACCOUNT_ID = 'admin-example'

export function createTestQueryClient(): QueryClient {
  return new QueryClient({
    // 전역 기본값(`lib/query-client.ts`)을 그대로 비춘다 — `staleTime` 60초가 가드의 캐시
    // 통과 구간을 만드는 값이라, 테스트가 0으로 달라지면 그 구간이 검증되지 않는다.
    defaultOptions: {
      queries: { staleTime: 60_000, retry: false },
      mutations: { retry: false },
    },
  })
}

interface RenderAppOptions {
  /** 진입 경로. 기본은 루트 — `/anime`로 리다이렉트된다. */
  initialPath?: string
  /**
   * 목 서버가 들고 있을 세션. 기본은 **비로그인**이라 가드가 `/login`으로 보낸다.
   * 값을 주는 것은 "쿠키가 살아 있다"에 해당하고, 캐시는 비운 채 두므로 가드의 세션 조회가
   * 실제로 나간다 — 새로고침과 같은 입력이다(ARCH-FDH-133 §9).
   */
  session?: AdminSession | null
}

/** 실제 라우트 트리(`routeTree.gen`)를 메모리 히스토리로 띄운다. */
export async function renderApp({
  initialPath = '/',
  session = null,
}: RenderAppOptions = {}) {
  setMockSession(session)

  const queryClient = createTestQueryClient()
  const router = createRouter({
    routeTree,
    context: { queryClient },
    history: createMemoryHistory({ initialEntries: [initialPath] }),
  })

  // 세션 종료는 라우터·QueryClient를 모듈 밖에서 받는다 — 등록하지 않으면 로그아웃·401이
  // 아무 데도 가지 않는다(`lib/session-end.ts`).
  setSessionEndTarget({ queryClient, router })

  // 첫 매치 해석이 끝나기 전에는 RouterProvider가 아무것도 그리지 않는다.
  // 여기서 기다려야 호출부가 `await` 한 뒤 곧바로 동기 쿼리(`getByRole`)를 쓸 수 있다.
  await router.load()

  const result = render(
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )

  // 라우터는 마운트 직후 스스로 한 번 더 load 한다(`Transitioner`). 그 사이클까지 흘려보낸다.
  await act(async () => {
    await router.load()
  })

  return { ...result, router, queryClient }
}

/**
 * 세션이 있는 상태로 렌더한다 — 인증이 전제인 화면(셸 전체)이 쓰는 경로다.
 *
 * 가드가 들어간 뒤로 `renderApp()` 기본값은 비로그인이라 보호 경로가 전부 `/login`으로
 * 튕긴다. 셸 테스트가 검증하는 것(활성 표시·404·워드마크·그룹 순서)은 그대로이고
 * **전제만 이 함수로 바뀐다**(SPEC-FDH-133-auth-fe §3.7).
 */
export async function renderAppWithSession(options: RenderAppOptions = {}) {
  return renderApp({
    ...options,
    session: options.session ?? createMockSession(TEST_ACCOUNT_ID),
  })
}

/** 라우터가 필요 없는 순수 컴포넌트용 — QueryClient만 씌운다. */
export function renderWithProviders(ui: ReactElement) {
  const queryClient = createTestQueryClient()

  function Wrapper({ children }: { children: ReactNode }) {
    // 루트 셸과 같은 provider 구성 — 확인 모달을 쓰는 컴포넌트가 단독 렌더에서도 서게.
    return (
      <QueryClientProvider client={queryClient}>
        <ConfirmProvider>{children}</ConfirmProvider>
      </QueryClientProvider>
    )
  }

  return { ...render(ui, { wrapper: Wrapper }), queryClient }
}
