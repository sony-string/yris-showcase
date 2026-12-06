import { describe, expect, it } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createRoute } from '@tanstack/react-router'
import { renderApp, renderRouteTree } from '@/test/test-utils'
import { Route as RootRoute } from '@/routes/__root'
import ko from '@/locales/ko.json'

/**
 * 공통 셸 통합 테스트 — SPEC-FDH-26-shell §4 케이스 1·2·3·4·5·6·10·11·18.
 *
 * **문구 자체는 검증하지 않는다**(사용자 지시 2026-07-25) — 접근 가능 이름은 번들 값을 참조한다.
 *
 * 치수·시프트·뷰포트 분기는 jsdom이 계산하지 않으므로 E2E가 진다(케이스 7b·17 — `e2e/shell.spec.ts`).
 * 그래서 네비 3슬롯은 `toBeVisible`이 아니라 **DOM 존재**로 단언한다 — 모바일에서 이 링크들은
 * 햄버거 뒤로 접히지만 DOM에서 사라지지는 않는다(같은 `<nav>`를 CSS로만 접는다 · Figma 실측 정합).
 */
describe('<RootLayout />', () => {
  it('임의 경로에서 헤더·상단 네비 3슬롯·푸터가 렌더된다', async () => {
    await renderApp({ initialPath: '/' })

    const header = screen.getByRole('banner')
    const navigation = within(header).getByRole('navigation')

    expect(within(header).getByRole('link', { name: 'YRIS' })).toBeVisible()
    expect(within(header).getByTestId('account-slot')).toBeInTheDocument()
    expect(
      within(header).getByRole('searchbox', {
        name: ko['nav.searchPlaceholder'],
      }),
    ).toBeInTheDocument()
    expect(
      within(header).getByRole('combobox', { name: ko['nav.language'] }),
    ).toBeInTheDocument()

    expect(
      within(navigation).getByRole('link', { name: ko['nav.main'] }),
    ).toBeInTheDocument()
    expect(
      within(navigation).getByRole('link', { name: ko['nav.animeGuide'] }),
    ).toBeInTheDocument()
    expect(
      within(navigation).getByRole('link', { name: ko['nav.cowatch'] }),
    ).toBeInTheDocument()

    expect(screen.getByRole('contentinfo')).toBeVisible()
  })

  it('서비스명이 YRIS로 표기된다', async () => {
    await renderApp({ initialPath: '/' })

    const header = screen.getByRole('banner')

    expect(within(header).getByRole('link', { name: 'YRIS' })).toBeVisible()
    expect(within(header).queryByText('SomaWatch')).not.toBeInTheDocument()
  })

  // 워드마크가 갈 곳은 SPEC에 없다 — 헤더는 랜딩, 푸터는 메인(사용자 지시 2026-10-16).
  // 헤더에서 메인으로 가는 길은 네비 「메인」 슬롯이 남아 있다.
  it('헤더의 로고·서비스명을 누르면 랜딩으로 이동한다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/anime' })

    const header = screen.getByRole('banner')
    await user.click(within(header).getByRole('link', { name: 'YRIS' }))

    await waitFor(() => {
      expect(router.state.location.pathname).toBe('/landing')
    })
  })

  it('랜딩을 한 번 연 브라우저는 헤더 로고를 눌러도 랜딩이 아니라 메인으로 간다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/landing' })
    await router.navigate({ to: '/anime' })

    const header = screen.getByRole('banner')
    await user.click(within(header).getByRole('link', { name: 'YRIS' }))

    await waitFor(() => {
      expect(router.state.location.pathname).toBe('/')
    })
  })

  it('푸터의 로고·서비스명을 누르면 메인으로 이동한다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/anime' })

    const footer = screen.getByRole('contentinfo')
    await user.click(within(footer).getByRole('link', { name: 'YRIS' }))

    await waitFor(() => {
      expect(router.state.location.pathname).toBe('/')
    })
  })

  // FDH-27 목록 등장으로 앵커에서 /anime 경로로 승격(ARCH-FDH-26 §3 FR-5 승격 조건).
  it('네비 애니 가이드를 클릭하면 작품 목록 경로로 이동한다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/' })

    await user.click(screen.getByRole('link', { name: ko['nav.animeGuide'] }))

    await waitFor(() => {
      expect(router.state.location.pathname).toBe('/anime')
    })
  })

  it('헤더 검색창을 제출하면 검색어가 ?q=로 실려 작품 목록으로 라우팅된다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/' })

    await user.type(
      screen.getByRole('searchbox', { name: ko['nav.searchPlaceholder'] }),
      '진격의 거인{Enter}',
    )

    await waitFor(() => {
      expect(router.state.location.pathname).toBe('/anime')
    })
    // FDH-27이 ?q= 스키마를 확정해 종전 STUB(검색어 미전달)을 회수했다(SPEC-FDH-27-list #42).
    expect(router.state.location.search).toEqual({ q: '진격의 거인' })
  })

  it('검색어 없이 검색 버튼만 눌러도 작품 목록으로 라우팅된다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/' })

    // 모바일에서는 입력창이 접히고 이 버튼만 남는다 — 그때도 진입점은 성립해야 한다(FR-9).
    await user.click(
      screen.getByRole('button', { name: ko['nav.searchSubmit'] }),
    )

    await waitFor(() => {
      expect(router.state.location.pathname).toBe('/anime')
    })
    // 빈 검색어면 q를 붙이지 않는다(SPEC-FDH-27-list #41).
    expect(router.state.location.search).toEqual({})
  })

  it('네비 같이보기 목록을 클릭하면 같이보기 경로로 이동한다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/' })

    await user.click(screen.getByRole('link', { name: ko['nav.cowatch'] }))

    await waitFor(() => {
      expect(router.state.location.pathname).toBe('/cowatch')
    })
  })

  it('헤더 우측에 계정 슬롯 컨테이너가 상단 네비보다 뒤에 존재한다', async () => {
    await renderApp({ initialPath: '/' })

    const header = screen.getByRole('banner')
    const navigation = within(header).getByRole('navigation')
    const accountSlot = within(header).getByTestId('account-slot')

    // 헤더 우측 = DOM 순서상 네비 뒤. 실제 치수·정렬은 E2E 케이스 7b가 진다.
    expect(
      navigation.compareDocumentPosition(accountSlot) &
        Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy()
  })

  it('존재하지 않는 경로에서 404 화면과 복귀 링크가 셸 안에 표시된다', async () => {
    await renderApp({ initialPath: '/존재하지-않는-경로' })

    expect(
      await screen.findByRole('heading', { name: ko['error.notFound.title'] }),
    ).toBeVisible()

    const main = screen.getByRole('main')
    expect(
      within(main).getByRole('link', { name: ko['error.notFound.toMain'] }),
    ).toBeVisible()
    expect(
      within(main).getByRole('link', { name: ko['error.notFound.toGuide'] }),
    ).toBeVisible()

    // 셸이 살아 있어야 US-2.2의 "돌아갈 경로"가 성립한다.
    expect(screen.getByRole('banner')).toBeVisible()
    expect(screen.getByRole('contentinfo')).toBeVisible()
  })

  it('/event/student-council에서도 사이트 헤더·푸터가 없다', async () => {
    await renderApp({ initialPath: '/event/student-council' })

    expect(screen.queryByRole('banner')).not.toBeInTheDocument()
    expect(screen.queryByRole('contentinfo')).not.toBeInTheDocument()
  })

  it('이벤트가 아닌 화면은 헤더·푸터와 본문 폭이 그대로다', async () => {
    await renderApp({ initialPath: '/anime' })

    expect(screen.getByRole('banner')).toBeVisible()
    expect(screen.getByRole('contentinfo')).toBeVisible()
    expect(screen.getByRole('main')).toHaveClass('max-w-360', 'px-4')
  })

  // 티어표(FDH-392)는 `/event/` 아래에 있지만 이벤트 화면이 아니다 — develop처럼 헤더·푸터·본문 폭이 그대로다.
  it('/event/tierlists 티어표 목록은 사이트 헤더·푸터와 본문 폭이 그대로다', async () => {
    await renderApp({ initialPath: '/event/tierlists' })

    expect(screen.getByRole('banner')).toBeVisible()
    expect(screen.getByRole('contentinfo')).toBeVisible()
    expect(screen.getByRole('main')).toHaveClass('max-w-360', 'px-4')
  })

  it('/event/tierlists/$boardId 티어표 화면도 사이트 헤더·푸터와 본문 폭이 그대로다', async () => {
    await renderApp({ initialPath: '/event/tierlists/t_missing' })

    expect(screen.getByRole('banner')).toBeVisible()
    expect(screen.getByRole('contentinfo')).toBeVisible()
    expect(screen.getByRole('main')).toHaveClass('max-w-360', 'px-4')
  })

  it('/event/ 아래라도 맞는 라우트가 없으면 404 화면이 셸 안에 뜬다', async () => {
    await renderApp({ initialPath: '/event/없는-이벤트' })

    expect(
      await screen.findByRole('heading', { name: ko['error.notFound.title'] }),
    ).toBeVisible()
    expect(screen.getByRole('banner')).toBeVisible()
    expect(screen.getByRole('contentinfo')).toBeVisible()
  })

  it('하위 라우트 렌더 예외를 errorComponent가 포획해 복구 화면을 남긴다', async () => {
    const throwingRoute = createRoute({
      getParentRoute: () => RootRoute,
      path: '/렌더-예외',
      component: function ThrowingPage(): never {
        throw new Error('테스트용 렌더 예외')
      },
    })

    await renderRouteTree(RootRoute.addChildren([throwingRoute]), {
      initialPath: '/렌더-예외',
    })

    expect(
      await screen.findByRole('heading', { name: ko['error.boundary.title'] }),
    ).toBeVisible()
    expect(
      screen.getByRole('button', { name: ko['error.boundary.retry'] }),
    ).toBeVisible()
    expect(
      screen.getByRole('link', { name: ko['error.boundary.toHome'] }),
    ).toBeVisible()

    // 앱 전체 크래시가 아니라 셸과 함께 남는다(NFR-4).
    expect(screen.getByRole('banner')).toBeVisible()
    expect(screen.getByRole('contentinfo')).toBeVisible()
  })

  it('셸 chrome에 같이보기 기능 표면이 노출되지 않는다', async () => {
    await renderApp({ initialPath: '/' })

    const chrome = [screen.getByRole('banner'), screen.getByRole('contentinfo')]
    // 기능 표면의 존재 여부를 보는 것이지 문구를 보는 것이 아니다 — US-4.4·SC-5 가드.
    const forbidden = ['준비중', '알림 신청', '인기방', '참여자']

    for (const region of chrome) {
      for (const text of forbidden) {
        expect(region).not.toHaveTextContent(text)
      }
    }
  })

  it('이벤트 화면 아래 주소(/event/kurumi/…)도 헤더·푸터를 그리지 않고 본문이 창을 그대로 쓴다', async () => {
    // 이벤트 화면의 하위 주소까지 같은 규칙인지 보려고, 실제 트리에 없는 시험용 라우트를 단다.
    // `addChildren`은 루트 라우트의 자식을 바꿔 끼우므로 실제 트리(`renderApp`)를 쓰는 테스트보다 뒤에 둔다.
    const sampleEventRoute = createRoute({
      getParentRoute: () => RootRoute,
      path: '/event/kurumi/sample',
      component: () => <p>시험 이벤트 본문</p>,
    })

    await renderRouteTree(RootRoute.addChildren([sampleEventRoute]), {
      initialPath: '/event/kurumi/sample',
    })

    expect(screen.getByText('시험 이벤트 본문')).toBeVisible()
    expect(screen.queryByRole('banner')).not.toBeInTheDocument()
    expect(screen.queryByRole('contentinfo')).not.toBeInTheDocument()
    // 폭·여백을 걷는다 — 다른 화면의 본문 최대 폭·좌우 여백이 걸리지 않는다.
    expect(screen.getByRole('main')).not.toHaveClass('max-w-360', 'px-4')
  })
})

describe('모바일 햄버거 메뉴', () => {
  /** 햄버거 단추 — 새 이벤트가 있으면 이름에 「새 이벤트 있음」이 붙는다. */
  function menuButton() {
    return within(screen.getByRole('banner')).getByRole('button', {
      name: new RegExp(`^${ko['nav.menu']}`),
    })
  }

  it('펼친 메뉴에서 같이보기를 누르면 같이보기로 가고 메뉴가 접힌다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/' })

    await user.click(menuButton())
    expect(menuButton()).toHaveAttribute('aria-expanded', 'true')
    await user.click(screen.getByRole('link', { name: ko['nav.cowatch'] }))

    await waitFor(() => {
      expect(router.state.location.pathname).toBe('/cowatch')
    })
    expect(menuButton()).toHaveAttribute('aria-expanded', 'false')
  })

  it('지금 보고 있는 페이지 항목을 눌러 주소가 그대로여도 메뉴가 접힌다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/' })

    await user.click(menuButton())
    await user.click(screen.getByRole('link', { name: ko['nav.main'] }))

    expect(router.state.location.pathname).toBe('/')
    expect(menuButton()).toHaveAttribute('aria-expanded', 'false')
  })

  it('메뉴 밖의 길(뒤로 가기·다른 링크)로 주소가 바뀌어도 메뉴가 접힌다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/' })

    await user.click(menuButton())
    await act(() => router.navigate({ to: '/anime' }))

    expect(menuButton()).toHaveAttribute('aria-expanded', 'false')
  })
})
