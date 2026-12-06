import type { ReactElement, ReactNode } from 'react'
import type { AnyRoute } from '@tanstack/react-router'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import {
  RouterProvider,
  createMemoryHistory,
  createRouter,
} from '@tanstack/react-router'
import { act, render } from '@testing-library/react'
import { routeTree, type FileRoutesById } from '@/routeTree.gen'
import { i18n } from '@/lib/i18n'
import type { Language } from '@/lib/i18n'

/**
 * 페이지 통합 테스트 공용 래퍼 (SPEC-FDH-26-shell §7 태스크 2b · testing.md §3).
 *
 * 테스트마다 `QueryClient`를 새로 만들고(`retry: false`) 메모리 히스토리 라우터로 렌더한다.
 * 각 슬라이스가 제각기 래핑하지 않도록 이 파일 하나로 모은다.
 */

export function createTestQueryClient(): QueryClient {
  return new QueryClient({
    defaultOptions: {
      // 실패를 즉시 화면에 드러낸다 — 재시도는 테스트 시간만 늘린다.
      // staleTime은 운영 설정(lib/query-client.ts 60s)과 정렬한다 — 테스트만 0이면 ① loader
      // 프리페치 직후 mount 재조회가 겹쳐 "요청 1회" 계열 단언(SPEC-FDH-27-list #40)이 깨지고
      // ② "재클릭은 캐시를 재사용한다"류 케이스가 프로덕션에 없는 재요청을 본다.
      queries: { retry: false, gcTime: Infinity, staleTime: 60_000 },
      mutations: { retry: false },
    },
  })
}

interface RenderAppOptions {
  /** 진입 경로. 기본은 메인. */
  initialPath?: string
  /** 렌더 전 확정할 표시 언어. 기본은 한국어(문구 정본). */
  language?: Language
  /**
   * 마우스 올림 미리 불러오기 — 기본은 끈다. 앱 라우터(`router.tsx`)와 같이 `'intent'`로 켜야 링크에
   * 마우스만 올렸을 때의 요청을 볼 수 있다.
   */
  defaultPreload?: 'intent'
}

/**
 * 실제 라우트 트리(`routeTree.gen`)를 메모리 히스토리로 띄운다 — 셸 통합 테스트의 기본형.
 *
 * 라우터 인스턴스를 함께 돌려주므로 이동 결과(`state.location`)를 직접 단언할 수 있다.
 */
export async function renderApp(options: RenderAppOptions = {}) {
  return renderRouteTree(routeTree, options)
}

/**
 * 임의의 라우트 트리를 띄운다 — 실제 트리에 둘 수 없는 라우트(렌더 예외 유발 등)를
 * 테스트가 직접 조립할 때 쓴다.
 */
export async function renderRouteTree(
  routeTreeToMount: AnyRoute,
  { initialPath = '/', language = 'ko', defaultPreload }: RenderAppOptions = {},
) {
  await i18n.changeLanguage(language)

  const queryClient = createTestQueryClient()
  const router = createRouter({
    routeTree: routeTreeToMount,
    context: { queryClient },
    history: createMemoryHistory({ initialEntries: [initialPath] }),
    defaultPreload,
  })

  // 첫 매치 해석이 끝나기 전에는 RouterProvider가 아무것도 그리지 않는다.
  // 여기서 기다려야 호출부가 `await` 한 뒤 곧바로 동기 쿼리(`getByRole`)를 쓸 수 있다.
  await router.load()

  const result = render(
    <QueryClientProvider client={queryClient}>
      {/* 타입은 등록된 앱 라우터를 따르지만 런타임 트리는 테스트가 조립한 것이다. */}
      <RouterProvider router={router as never} />
    </QueryClientProvider>,
  )

  // 라우터는 마운트 직후 스스로 한 번 더 load 한다(`Transitioner`). 그 로드가 끝나면
  // `loadedAt`이 바뀌고, 그것이 라우터 에러바운더리의 reset 키라 에러 화면이 한 번 재생성된다.
  // 여기서 그 사이클까지 흘려보내야 테스트가 잡은 노드가 곧바로 교체되지 않는다.
  await act(async () => {
    await router.load()
  })

  return { ...result, router, queryClient }
}

/**
 * 라우트의 분할 청크를 미리 받아 둔다 — `beforeAll`에서 부른다.
 *
 * 라우트 컴포넌트는 코드 분할돼 처음 이동할 때 모듈을 변환·로드한다. 테스트 도중 다른 라우트로
 * 옮겨 가는 파일에서는 그 첫 로드가 파일 첫 테스트의 화면 대기(`findBy*` 1초) 안에 들어가, 기계가
 * 바쁘면 흐름 자체는 맞아도 시간 초과가 난다. 미리 받아 두면 어느 테스트든 같은 조건에서 잰다.
 */
export async function preloadRouteChunks(
  ...routeIds: (keyof FileRoutesById)[]
) {
  const router = createRouter({
    routeTree,
    context: { queryClient: createTestQueryClient() },
    history: createMemoryHistory(),
  })
  for (const id of routeIds) {
    await router.loadRouteChunk(router.routesById[id])
  }
}

/**
 * 같이보기 라우트(로비·방 주소·설치·PC 크롬 계열 아님·끝난 방 안내·채팅 화면) 청크를 미리 받는다 — 테스트 도중 이 라우트로
 * 옮겨 가는 파일이 `beforeAll`에서 부른다. 첫 로드가 파일 첫 테스트의 화면 대기 안에 들어가지 않게 한다.
 */
export async function preloadCowatchRoutes() {
  await preloadRouteChunks(
    '/cowatch',
    '/cowatch/rooms/$roomId',
    '/cowatch_/install',
    '/cowatch_/unsupported',
    '/cowatch_/ended',
    '/cowatch_/rooms/$roomId/chat',
  )
}

/** 라우터가 필요 없는 순수 컴포넌트용 — QueryClient만 씌운다. */
export function renderWithProviders(ui: ReactElement) {
  const queryClient = createTestQueryClient()

  function Wrapper({ children }: { children: ReactNode }) {
    return (
      <QueryClientProvider client={queryClient}>{children}</QueryClientProvider>
    )
  }

  return { ...render(ui, { wrapper: Wrapper }), queryClient }
}
