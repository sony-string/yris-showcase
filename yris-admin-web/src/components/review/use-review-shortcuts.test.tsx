import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { resetReviewMocks } from '@/mocks/review-handlers'
import { renderAppWithSession } from '@/test/test-utils'
import { SHORTCUTS_STORAGE_KEY } from './use-review-shortcuts'

beforeEach(() => {
  resetReviewMocks()
})

afterEach(() => {
  window.localStorage.removeItem(SHORTCUTS_STORAGE_KEY)
})

describe('useReviewShortcuts', () => {
  it('J와 K로 블록을 옮긴다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: '/anime/12/blocks/views' })
    await screen.findByText('12:12:ko:episode-summary')

    await user.keyboard('k')
    expect(
      await screen.findByText('12:12:ko:character-graph'),
    ).toBeInTheDocument()

    await user.keyboard('j')
    expect(
      await screen.findByText('12:12:ko:episode-summary'),
    ).toBeInTheDocument()
  })

  it('A로 승인하고 R로 적재 폼을 연다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({
      initialPath: '/anime/12/blocks/views?block=clue-board',
    })
    await screen.findByText('12:12:ko:clue-board')

    await user.keyboard('r')
    expect(await screen.findByRole('dialog')).toBeInTheDocument()

    await user.keyboard('{Escape}')
    await waitFor(() =>
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument(),
    )
    await user.keyboard('a')

    // 판 이력 카드도 함께 approved로 바뀌므로 뷰 식별 헤더로 좁혀 본다.
    const header = screen.getByRole('region', { name: '뷰 식별' })
    expect(await within(header).findByText('approved')).toBeInTheDocument()
  })

  it('막힌 판정에 단축키를 누르면 사유를 알린다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: '/anime/12/blocks/views' })
    await screen.findByText('12:12:ko:episode-summary')

    await user.keyboard('a')

    expect(
      await screen.findByText(
        '승인 불가 — 확인 체크 전에는 승인할 수 없습니다',
      ),
    ).toBeInTheDocument()
  })

  it('단축키를 끄면 키 안내가 꺼지고 다음 방문까지 유지된다', async () => {
    const user = userEvent.setup()
    const first = await renderAppWithSession({
      initialPath: '/anime/12/blocks/views',
    })
    await screen.findByText('12:12:ko:episode-summary')

    await user.click(screen.getByRole('switch', { name: '단축키' }))

    expect(screen.getByText('단축키 꺼짐')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '승인' })).toBeInTheDocument()
    first.unmount()

    await renderAppWithSession({ initialPath: '/anime/12/blocks/views' })
    await screen.findByText('12:12:ko:episode-summary')
    await user.keyboard('k')

    expect(screen.getByText('단축키 꺼짐')).toBeInTheDocument()
    expect(screen.getByText('12:12:ko:episode-summary')).toBeInTheDocument()
  })
})
