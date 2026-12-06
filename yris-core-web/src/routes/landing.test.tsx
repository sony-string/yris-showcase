import { describe, expect, it } from 'vitest'
import { screen, within } from '@testing-library/react'
import { renderApp } from '@/test/test-utils'
import { LANDING_ANCHORS } from './-landing/landing-anchors'

/**
 * 랜딩(/landing) 페이지 골격 — 셸 안에 페이지 제목 하나와 섹션 영역들이 순서대로 선다.
 *
 * 섹션마다의 내용·연출은 섹션 소유 파일의 테스트가 진다. 여기서는 문구를 단언하지 않는다.
 */
describe('랜딩(/landing)', () => {
  it('소개 페이지에 들어오면 셸의 헤더·푸터 안에 페이지 제목(h1)이 하나 선다', async () => {
    await renderApp({ initialPath: '/landing' })

    const main = screen.getByRole('main')

    expect(within(main).getAllByRole('heading', { level: 1 })).toHaveLength(1)
    expect(screen.getAllByRole('heading', { level: 1 })).toHaveLength(1)
    // 셸의 헤더·푸터는 본문 밖에 하나씩이다. 본문 안 목업의 <header>는 브라우저에서 banner가 아니지만
    // 테스트 라이브러리는 banner로 세므로 본문 밖 것만 센다.
    const outsideMain = (element: HTMLElement) => !main.contains(element)
    expect(screen.getAllByRole('banner').filter(outsideMain)).toHaveLength(1)
    expect(screen.getAllByRole('contentinfo').filter(outsideMain)).toHaveLength(
      1,
    )
  })

  it('히어로부터 클로징까지 섹션이 앵커 id를 단 이름 있는 영역으로 순서대로 렌더된다', async () => {
    await renderApp({ initialPath: '/landing' })

    const anchors: readonly string[] = LANDING_ANCHORS
    const sections = within(screen.getByRole('main'))
      .getAllByRole('region')
      .filter((region) => anchors.includes(region.id))

    expect(sections.map((section) => section.id)).toEqual(anchors)
    for (const section of sections) {
      expect(section).toHaveAccessibleName()
    }
  })

  it('페이지 어디에도 자주 묻는 질문(FAQ) 묶음이 없다', async () => {
    await renderApp({ initialPath: '/landing' })

    const main = screen.getByRole('main')
    expect(within(main).queryByText(/자주 묻는 질문/)).not.toBeInTheDocument()
    expect(
      within(main).queryByRole('group', { name: /자주 묻는 질문/ }),
    ).not.toBeInTheDocument()
  })

  it('화면 밖에 있어 아직 떠오르지 않은 섹션도 제목을 보조 기술이 읽는다', async () => {
    await renderApp({ initialPath: '/landing' })

    // jsdom의 IntersectionObserver 스텁은 처음에 「화면 밖」을 알린다 — 진입 연출 전 상태다.
    const guide = within(screen.getByRole('main'))
      .getAllByRole('region')
      .find((region) => region.id === 'guide')

    expect(guide).toBeDefined()
    expect(
      within(guide as HTMLElement).getByRole('heading', { level: 2 }),
    ).toBeInTheDocument()
  })
})
