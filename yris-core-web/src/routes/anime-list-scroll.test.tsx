import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { act, screen } from '@testing-library/react'
import { renderApp } from '@/test/test-utils'

/**
 * 작품 목록 스크롤 깊이 — 페이지 길이의 25·50·75·100%가 화면에 들어오면 `anime_list_scroll`을 단계마다 한 번
 * 보낸다(트래킹 플랜 `yris-docs/story/fdh-115-seo-ga-세팅/seo-analytics-setup.md` §5 작품 목록).
 *
 * jsdom은 레이아웃이 없어 페이지 높이와 스크롤 위치를 직접 놓고 스크롤 이벤트를 낸다. 화면 높이는 jsdom
 * 기본값 768px이고 페이지 높이를 4,000px로 둔다. 화면 아래 끝이 1,000·2,000·3,000·4,000px에 닿으면 각
 * 단계다 — 스크롤 위치로는 232·1,232·2,232·3,232px이다.
 */

const PAGE_HEIGHT = 4_000

beforeEach(() => {
  setPageHeight(PAGE_HEIGHT)
})

afterEach(() => {
  setScrollY(0)
  setPageHeight(0)
})

function setPageHeight(height: number) {
  Object.defineProperty(document.documentElement, 'scrollHeight', {
    value: height,
    configurable: true,
  })
}

function setScrollY(y: number) {
  Object.defineProperty(window, 'scrollY', { value: y, configurable: true })
}

/** 사용자가 휠로 굴려 움직인 스크롤. */
function scrollTo(y: number) {
  act(() => {
    window.dispatchEvent(new WheelEvent('wheel'))
    setScrollY(y)
    window.dispatchEvent(new Event('scroll'))
  })
}

/** 사용자 입력 없이 움직인 스크롤 — 뒤로 가기의 스크롤 복원. */
function restoreScrollTo(y: number) {
  act(() => {
    setScrollY(y)
    window.dispatchEvent(new Event('scroll'))
  })
}

function sentPercents(): unknown[] {
  return (window.dataLayer ?? []).flatMap((entry) =>
    typeof entry === 'object' &&
    entry !== null &&
    'event' in entry &&
    entry.event === 'anime_list_scroll' &&
    'event_params' in entry
      ? [(entry.event_params as { percent_scrolled: unknown }).percent_scrolled]
      : [],
  )
}

async function openList() {
  await renderApp({ initialPath: '/anime' })
  await screen.findAllByRole('article')
}

describe('작품 목록 스크롤 깊이', () => {
  it('목록을 내려 페이지의 25·50·75·100%가 화면에 들어오면 단계마다 한 번 보낸다', async () => {
    await openList()

    scrollTo(300)
    expect(sentPercents()).toEqual([25])

    scrollTo(1_300)
    scrollTo(0)
    scrollTo(1_300)
    expect(sentPercents()).toEqual([25, 50])

    scrollTo(3_232)
    expect(sentPercents()).toEqual([25, 50, 75, 100])
  })

  it('한 번에 멀리 내리면 지나친 단계도 함께 보낸다', async () => {
    await openList()

    scrollTo(2_300)

    expect(sentPercents()).toEqual([25, 50, 75])
  })

  it('끝에서 1px 모자란 자리도 끝까지 내린 것으로 본다', async () => {
    await openList()

    scrollTo(3_231)

    expect(sentPercents()).toEqual([25, 50, 75, 100])
  })

  it('사용자가 움직이지 않은 스크롤(뒤로 가기의 스크롤 복원)은 세지 않는다', async () => {
    await openList()

    restoreScrollTo(3_232)

    expect(sentPercents()).toEqual([])
  })
})
