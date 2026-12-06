import { describe, expect, it } from 'vitest'
import { render, screen } from '@testing-library/react'
import {
  RouterProvider,
  createMemoryHistory,
  createRootRoute,
  createRoute,
  createRouter,
} from '@tanstack/react-router'
import { RoutePendingIndicator } from './RoutePendingIndicator'
import { i18n } from '@/lib/i18n'
import ko from '@/locales/ko.json'

/**
 * 라우터가 pending 구간에서 `defaultPendingComponent`를 실제로 렌더하는지 본다.
 * 프로덕션 라우터는 전체 routeTree를 끌고 오므로, 같은 옵션을 건 최소 라우터로 배선만 검증한다.
 */
function createPendingRouter() {
  const rootRoute = createRootRoute()
  const indexRoute = createRoute({
    getParentRoute: () => rootRoute,
    path: '/',
    // 끝나지 않는 로더 — pending 구간에 머무른다.
    loader: () => new Promise<void>(() => {}),
    component: () => <p>도착한 화면</p>,
  })

  return createRouter({
    routeTree: rootRoute.addChildren([indexRoute]),
    history: createMemoryHistory({ initialEntries: ['/'] }),
    defaultPendingComponent: RoutePendingIndicator,
    // 기본 1000ms 지연을 없애 pending UI를 즉시 관측한다.
    defaultPendingMs: 0,
  })
}

describe('라우터 레벨 로딩 인디케이터', () => {
  it('라우트 로더 프리페치가 pending이면 라우터 레벨 로딩 인디케이터가 노출된다', async () => {
    render(<RouterProvider router={createPendingRouter()} />)

    expect(await screen.findByRole('status')).toBeInTheDocument()
    expect(screen.queryByText('도착한 화면')).not.toBeInTheDocument()
  })

  it('로딩 인디케이터에 현재 표시 언어의 접근 가능 이름이 붙는다', async () => {
    // 문구 리터럴이 아니라 **번들 값**을 참조한다(Footer.test.tsx와 같은 정책) — 문구를 고쳐도
    // 테스트가 깨지지 않고, 검증 대상은 "어느 키가 접근 가능 이름이 되는가"다.
    await i18n.changeLanguage('ko')
    render(<RouterProvider router={createPendingRouter()} />)

    expect(
      await screen.findByRole('status', { name: ko['common.loading'] }),
    ).toBeInTheDocument()
  })
})
