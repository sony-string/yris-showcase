import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it } from 'vitest'
import { resetReviewMocks } from '@/mocks/review-handlers'
import { renderAppWithSession } from '@/test/test-utils'

beforeEach(() => {
  resetReviewMocks()
})

describe('<QuarantineSection />', () => {
  it('검역 해제는 상태를 검증까지 올리고 상세를 다시 읽는다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({
      initialPath: '/anime/12/blocks/views?block=timeline',
    })
    await screen.findByText('12:12:ko:timeline')

    await user.click(screen.getByRole('button', { name: '검역 해제' }))

    const header = await screen.findByRole('region', { name: '뷰 식별' })
    await waitFor(() =>
      expect(within(header).getByText('validated')).toBeInTheDocument(),
    )
  })

  it('검역 유지 확인은 상태를 두고 확인자·시각만 남긴다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({
      initialPath: '/anime/12/blocks/views?block=timeline',
    })
    await screen.findByText('12:12:ko:timeline')

    await user.click(screen.getByRole('button', { name: '검역 유지' }))

    // 목이 박는 2026-08-14T05:30:00Z의 한국 시간 표기 — 스탬프 시각도 다른 시각과 같은 포맷을 지난다.
    expect(
      await screen.findByText(
        /검역 유지 확인 · 검수자 김민우 · 08\. 14\. 14:30/,
      ),
    ).toBeInTheDocument()
    const header = screen.getByRole('region', { name: '뷰 식별' })
    expect(within(header).getByText('draft')).toBeInTheDocument()
  })

  it('검역 뷰에는 유지 확인의 뜻 문면이 확인 전부터 선다', async () => {
    await renderAppWithSession({
      initialPath: '/anime/12/blocks/views?block=timeline',
    })
    await screen.findByText('12:12:ko:timeline')
    const section = screen.getByRole('region', { name: '검역 판정' })

    expect(
      within(section).getByText(
        '유지 확인은 판단 기록만 남깁니다 — 검역이 풀려야 승인 자격이 열립니다',
      ),
    ).toBeInTheDocument()
  })

  it('검역이 걸리지 않은 뷰에는 검역 판정 영역이 서지 않는다', async () => {
    await renderAppWithSession({
      initialPath: '/anime/12/blocks/views?block=clue-board',
    })
    await screen.findByText('12:12:ko:clue-board')

    expect(
      screen.queryByRole('region', { name: '검역 판정' }),
    ).not.toBeInTheDocument()
  })
})
