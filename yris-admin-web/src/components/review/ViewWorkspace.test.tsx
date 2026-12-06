import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it } from 'vitest'
import { resetReviewMocks } from '@/mocks/review-handlers'
import { renderAppWithSession } from '@/test/test-utils'

beforeEach(() => {
  resetReviewMocks()
})

describe('<ViewWorkspace />', () => {
  it('과거 판을 보다가 명령 적재 창에서 값 교정을 고르면 대표 판으로 돌아와 대표 판 카드를 지목한다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: '/anime/12/blocks/views' })
    await screen.findByText('기록소 개방')
    const history = await screen.findByRole('region', { name: '판 이력' })
    const preview = screen.getByRole('region', { name: '블록 프리뷰' })
    await user.click(
      await within(history).findByRole('button', { name: 'v5 판 보기' }),
    )
    await within(preview).findByText('기록소 접근')

    await user.click(screen.getByRole('button', { name: '블록 재생성 (R)' }))
    const composer = await screen.findByRole('dialog')
    await user.click(within(composer).getByRole('radio', { name: /값 교정/ }))
    await waitFor(() =>
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument(),
    )

    expect(
      within(preview).queryByText(/과거 판 열람 중/),
    ).not.toBeInTheDocument()
    expect(
      within(preview).queryByRole('button', {
        name: '기록소 접근 — 값 교정 대상 선택',
      }),
    ).not.toBeInTheDocument()
    await user.click(
      within(preview).getByRole('button', {
        name: '누락된 좌표 — 값 교정 대상 선택',
      }),
    )
    const dialog = await screen.findByRole('dialog')
    expect(within(dialog).getByLabelText('새 값')).toHaveValue('누락된 좌표')
  })
})
