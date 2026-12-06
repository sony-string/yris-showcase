import { describe, expect, it } from 'vitest'
import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MOCK_TIER_BOARD_ID } from '@/mocks/tier-list'
import { setIntersecting } from '@/test/intersection-observer'
import { setMatchingMediaQueries } from '@/test/match-media'
import { renderApp } from '@/test/test-utils'

/**
 * 티어표 보드의 설문 공지(GitHub #237) — 휴대폰은 머리줄 바로 아래 띠(아래는 미선정 칸, 위는 놓기 알림), PC는 왼쪽
 * 아래 카드. 작품을 끄는 동안은 둘 다 가린다. 끌기는 키보드(Space로 집고 Esc로 내려놓기)로 한다.
 */

const BOARD_PATH = `/event/tierlists/${MOCK_TIER_BOARD_ID}`

async function openBoard() {
  setIntersecting(true)
  const view = await renderApp({ initialPath: BOARD_PATH })
  await screen.findByRole('heading', {
    level: 1,
    name: '2026 가을 신작 내 맘대로 티어',
  })
  return view
}

function findNotice() {
  return screen.findByRole('complementary', { name: '공지' })
}

/** 줄에 놓인 작품(끌 수 있는 카드)을 키보드로 집는다. */
async function pickUp(user: ReturnType<typeof userEvent.setup>) {
  const [item] = screen.getAllByRole('button', { name: '장송의 프리렌' })
  item.focus()
  await user.keyboard('[Space]')
}

describe('티어표 보드 — 설문 공지', () => {
  it('휴대폰은 머리줄 바로 아래에 설문 공지 띠가 서고, 작품을 끄는 동안 띠를 가린다', async () => {
    setMatchingMediaQueries(['(pointer: coarse)'])
    const user = userEvent.setup()
    await openBoard()

    const band = await findNotice()
    expect(band).toHaveAttribute('data-notice-snackbar', 'band')
    const header = screen
      .getByRole('link', {
        name: '목록으로',
      })
      .closest('header')
    expect(header?.nextElementSibling?.contains(band)).toBe(true)

    await pickUp(user)
    expect(band.closest('[inert]')).not.toBeNull()

    await user.keyboard('{Escape}')
    expect(band.closest('[inert]')).toBeNull()
  })

  it('PC는 왼쪽 아래에 설문 공지 카드가 뜨고, 작품을 끄는 동안 숨는다', async () => {
    const user = userEvent.setup()
    await openBoard()

    expect(await findNotice()).toHaveAttribute(
      'data-notice-snackbar',
      'floating',
    )

    await pickUp(user)
    expect(
      screen.queryByRole('complementary', { name: '공지' }),
    ).not.toBeInTheDocument()

    await user.keyboard('{Escape}')
    expect(await findNotice()).toBeInTheDocument()
  })
})
