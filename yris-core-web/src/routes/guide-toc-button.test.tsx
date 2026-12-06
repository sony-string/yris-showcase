import { describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { setMatchingMediaQueries } from '@/test/match-media'
import { givenAnonymous, renderGuide } from '@/test/chat-page'
import { TRENDING_WIDE_QUERY } from '@/components/trending/TrendingRanking'
import ko from '@/locales/ko.json'

/**
 * 가이드 페이지 목차 버튼 (SPEC-FDH-401 §8 · §11 케이스 27~29).
 *
 * 넓은 화면(`(min-width: 1280px)`)에서는 왼쪽 목차 열 대신 목차 버튼이 서고, 누르면 목차 판이 펼쳐진다. 판은
 * 닫힌 동안에도 DOM에 있지만 보조 기술에서 빠져 있어 `navigation`으로 잡히지 않는다.
 */

function tocButton() {
  return screen.getByRole('button', {
    name: new RegExp(`^${ko['guide.toc.open']}`),
  })
}

function queryToc() {
  return screen.queryByRole('navigation', {
    name: ko['guide.toc.regionLabel'],
  })
}

async function openWideGuide() {
  setMatchingMediaQueries([TRENDING_WIDE_QUERY])
  givenAnonymous()
  const app = await renderGuide()
  const user = userEvent.setup()
  await user.click(tocButton())
  const toc = await screen.findByRole('navigation', {
    name: ko['guide.toc.regionLabel'],
  })
  return { ...app, user, links: within(toc).getAllByRole('link') }
}

describe('가이드 목차 버튼', () => {
  it('케이스 27 — 폭 1440이면 왼쪽 목차 열 없음 · 버튼에 첫 부분 이름 · 누르면 목차 펼침(aria-expanded=true)', async () => {
    setMatchingMediaQueries([TRENDING_WIDE_QUERY])
    givenAnonymous()
    await renderGuide()

    expect(queryToc()).not.toBeInTheDocument()
    expect(tocButton()).toHaveAttribute('aria-expanded', 'false')

    await userEvent.setup().click(tocButton())

    expect(tocButton()).toHaveAttribute('aria-expanded', 'true')
    const links = within(
      screen.getByRole('navigation', { name: ko['guide.toc.regionLabel'] }),
    ).getAllByRole('link')
    // 링크 이름은 번호(가림)를 뺀 블록 이름이다.
    const firstName = links[0].textContent?.replace(/^\d+/, '') ?? ''
    expect(tocButton()).toHaveAccessibleName(expect.stringContaining(firstName))
    expect(links[0]).toHaveAttribute('aria-current', 'true')
    // 열 때 초점은 지금 부분 항목으로 간다.
    expect(links[0]).toHaveFocus()
  })

  it('케이스 28 — 항목 클릭이면 닫히고 그 블록으로 간다', async () => {
    const { user, links, router } = await openWideGuide()

    await user.click(links[2])

    expect(tocButton()).toHaveAttribute('aria-expanded', 'false')
    expect(queryToc()).not.toBeInTheDocument()
    const target = links[2].getAttribute('href')?.slice(1)
    await waitFor(() => expect(router.state.location.hash).toBe(target))
  })

  it('케이스 28 — 바깥 클릭이면 닫힌다', async () => {
    const { user } = await openWideGuide()

    await user.click(screen.getByRole('heading', { level: 1 }))

    expect(tocButton()).toHaveAttribute('aria-expanded', 'false')
    expect(queryToc()).not.toBeInTheDocument()
  })

  it('케이스 28 — Esc면 닫히고 초점이 버튼으로 간다', async () => {
    const { user } = await openWideGuide()

    await user.keyboard('{Escape}')

    expect(tocButton()).toHaveAttribute('aria-expanded', 'false')
    expect(tocButton()).toHaveFocus()
  })

  it('케이스 29 — 폭 1024면 지금처럼 본문 위 목차 · 버튼 없음', async () => {
    givenAnonymous()
    await renderGuide()

    expect(queryToc()).toBeInTheDocument()
    expect(
      screen.queryByRole('button', {
        name: new RegExp(`^${ko['guide.toc.open']}`),
      }),
    ).not.toBeInTheDocument()
  })
})
