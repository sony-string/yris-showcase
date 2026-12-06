import { act, renderHook, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { afterEach, describe, expect, it } from 'vitest'
import { server } from '@/mocks/server'
import { setIntersecting } from '@/test/intersection-observer'
import { renderApp } from '@/test/test-utils'
import { LANDING_NARROW_QUERY, LANDING_TOUCH_QUERY } from '@/lib/landing-layout'
import { useLandingMobile } from './-landing/use-landing-mobile'

/**
 * 랜딩(/landing) 모바일 구성 — 영상 싱크 확장을 쓸 수 없는 기기(좁은 화면·터치 전용)는 가이드만 앞세우고,
 * 같이보기는 맨 끝 카드로 미룬다. PC 구성은 다른 랜딩 테스트가 진다.
 */

/** setup.ts 스텁은 전 쿼리 미매치(=PC) — 모바일 케이스만 이 오버라이드를 쓴다. */
function overrideMatchMedia(matcher: (query: string) => boolean) {
  window.matchMedia = (query: string): MediaQueryList =>
    ({
      matches: matcher(query),
      media: query,
      onchange: null,
      addEventListener: () => {},
      removeEventListener: () => {},
      addListener: () => {},
      removeListener: () => {},
      dispatchEvent: () => false,
    }) as MediaQueryList
}

function asNarrowScreen() {
  overrideMatchMedia((query) => query === LANDING_NARROW_QUERY)
}

afterEach(() => {
  overrideMatchMedia(() => false)
})

function region(id: string): HTMLElement {
  const found = within(screen.getByRole('main'))
    .getAllByRole('region')
    .find((element) => element.id === id)
  if (found === undefined) throw new Error(`#${id} 영역이 없다`)
  return found
}

/** 데이터 영역에 들어간 그 이름의 이벤트 매개변수 — 들어간 순서대로. */
function eventsNamed(name: string): unknown[] {
  return (window.dataLayer ?? []).flatMap((entry) =>
    typeof entry === 'object' &&
    entry !== null &&
    'event' in entry &&
    entry.event === name &&
    'event_params' in entry
      ? [entry.event_params]
      : [],
  )
}

function sectionOrder(): string[] {
  return [
    ...screen.getByRole('main').querySelectorAll('[data-page="landing"] > *'),
  ].map((element) => element.id)
}

describe('랜딩 모바일 판정', () => {
  it('768px 미만의 좁은 화면이면 모바일이다', () => {
    overrideMatchMedia((query) => query === LANDING_NARROW_QUERY)
    const { result } = renderHook(() => useLandingMobile())
    expect(result.current).toBe(true)
  })

  it('넓은 화면이라도 마우스 없이 터치로만 쓰는 기기(태블릿)면 모바일이다', () => {
    overrideMatchMedia((query) => query === LANDING_TOUCH_QUERY)
    const { result } = renderHook(() => useLandingMobile())
    expect(result.current).toBe(true)
  })

  it('넓은 화면에 마우스가 있으면 PC다', () => {
    const { result } = renderHook(() => useLandingMobile())
    expect(result.current).toBe(false)
  })
})

describe('랜딩(/landing) 모바일 구성', () => {
  it('표지 → 01 가이드 챕터 → 마무리 → 같이보기 카드 순서로 서고, PC의 같이보기 챕터(플레이어 데모·스토어 링크)는 없다', async () => {
    asNarrowScreen()
    await renderApp({ initialPath: '/landing' })

    expect(sectionOrder()).toEqual(['hero', 'guide', 'closing', 'cowatch'])
    expect(document.getElementById('cowatch-panel')).not.toBeInTheDocument()
    expect(
      screen.queryByRole('link', { name: /PC 크롬에 확장 설치/ }),
    ).not.toBeInTheDocument()
  })

  it('표지 제목은 가이드만 말하고, 문은 01 가이드 하나와 그 아래 「애니메이션 같이보기」 한 줄(맨 끝 카드로 내려가는 링크)이다', async () => {
    asNarrowScreen()
    await renderApp({ initialPath: '/landing' })

    const hero = region('hero')
    expect(
      within(hero).getByRole('heading', {
        level: 1,
        name: /^헷갈릴 땐 가이드,\s+본 데까지만 스포 없이$/,
      }),
    ).toBeInTheDocument()
    const doors = within(hero).getAllByRole('article')
    expect(doors).toHaveLength(1)
    expect(doors[0]).toHaveAccessibleName('가이드')
    expect(
      within(hero).getByRole('link', { name: '가이드 둘러보기' }),
    ).toHaveAttribute('href', '/anime')
    expect(
      within(hero).getByRole('link', {
        name: '애니메이션 같이보기',
      }),
    ).toHaveAttribute('href', '/landing#cowatch')
  })

  it('마무리는 작품을 고르는 제목 아래 가이드 갈래 하나만 서고, 버튼은 「가이드 둘러보기」다', async () => {
    asNarrowScreen()
    await renderApp({ initialPath: '/landing' })

    const closing = region('closing')
    expect(
      within(closing).getByRole('heading', {
        level: 2,
        name: /^어떤 작품부터\s+볼까요\?$/,
      }),
    ).toBeInTheDocument()
    const choices = within(closing).getAllByRole('article')
    expect(choices).toHaveLength(1)
    expect(choices[0]).toHaveAccessibleName('가이드')
    expect(
      within(closing).getAllByRole('link', { name: '가이드 둘러보기' }),
    ).toHaveLength(1)
    expect(closing).not.toHaveTextContent('같이보기')
  })

  it('맨 끝 같이보기 카드는 02 같이보기 문을 두고, 버튼은 로비로 가는 「같이보기 둘러보기」 하나다 — PC 크롬 안내·모바일 채팅 참여 안내 문장은 없다', async () => {
    asNarrowScreen()
    await renderApp({ initialPath: '/landing' })

    const cowatch = region('cowatch')
    expect(cowatch).toHaveAccessibleName('같이보기')
    expect(cowatch).not.toHaveTextContent('PC 크롬')
    const card = within(cowatch).getByRole('article', { name: '같이보기' })
    expect(within(card).getAllByRole('link')).toHaveLength(1)
    expect(
      within(card).getByRole('link', { name: '같이보기 둘러보기' }),
    ).toHaveAttribute('href', '/cowatch')
    expect(card).not.toHaveTextContent('모바일에서는 채팅으로 참여할 수 있어요')
    expect(card).toHaveTextContent('* 넷플릭스·TVING·쿠팡플레이를 지원해요.')
    // 페이지 끝 그림이라 표지 그림처럼 먼저 받지 않는다.
    const still = card.querySelector('img[src*="image.tmdb.org"]')
    expect(still).toHaveAttribute('loading', 'lazy')
  })

  it('같이보기 작품 목록은 부르지 않는다 — 모바일 마무리에는 같이보기 줄이 없다', async () => {
    let titleCalls = 0
    server.use(
      http.get('*/v1/cowatch/titles', () => {
        titleCalls += 1
        return HttpResponse.json({ items: [], page: 1, size: 20, total: 0 })
      }),
    )
    asNarrowScreen()
    await renderApp({ initialPath: '/landing' })
    await screen.findByRole('heading', { name: /^어떤 작품부터/ })

    expect(titleCalls).toBe(0)
  })

  it('터치 전용 태블릿도 모바일 구성을 그린다', async () => {
    overrideMatchMedia((query) => query === LANDING_TOUCH_QUERY)
    await renderApp({ initialPath: '/landing' })

    expect(sectionOrder()).toEqual(['hero', 'guide', 'closing', 'cowatch'])
  })

  it('네 섹션 도달을 그대로 세고, 같이보기 카드 버튼은 모바일 보너스 버튼(bonus_cowatch)으로 센다', async () => {
    const user = userEvent.setup()
    asNarrowScreen()
    await renderApp({ initialPath: '/landing' })

    act(() => setIntersecting(true))
    const views = eventsNamed('landing_section_view')
    expect(views).toHaveLength(4)
    expect(views).toEqual(
      expect.arrayContaining([
        { section: 'hero', anime_id: 6, layout: 'mobile' },
        { section: 'guide', anime_id: 6, layout: 'mobile' },
        { section: 'closing', anime_id: 6, layout: 'mobile' },
        { section: 'cowatch', anime_id: 6, layout: 'mobile' },
      ]),
    )

    await user.click(
      within(region('cowatch')).getByRole('link', {
        name: '같이보기 둘러보기',
      }),
    )
    expect(eventsNamed('landing_cta_click')).toEqual([
      { cta_id: 'bonus_cowatch', layout: 'mobile' },
    ])
  })

  it('표지의 「애니메이션 같이보기」 띠를 누르면 hero_cowatch_note로 센다', async () => {
    const user = userEvent.setup()
    asNarrowScreen()
    await renderApp({ initialPath: '/landing' })

    await user.click(
      within(region('hero')).getByRole('link', {
        name: /애니메이션 같이보기/,
      }),
    )

    expect(eventsNamed('landing_cta_click')).toEqual([
      { cta_id: 'hero_cowatch_note', layout: 'mobile' },
    ])
  })
})
