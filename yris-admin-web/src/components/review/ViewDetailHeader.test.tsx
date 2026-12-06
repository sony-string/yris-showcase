import { screen, within } from '@testing-library/react'
import { beforeEach, describe, expect, it } from 'vitest'
import { resetReviewMocks } from '@/mocks/review-handlers'
import { renderAppWithSession } from '@/test/test-utils'

beforeEach(() => {
  resetReviewMocks()
})

describe('<ViewDetailHeader />', () => {
  it('검역을 푼 이력은 헤더에 정체 표시 스탬프로 남는다', async () => {
    // 해제되면 검역 섹션이 사라지므로 이 줄이 유일한 이력 표면이다.
    await renderAppWithSession({
      initialPath: '/anime/12/blocks/views?block=world-memo',
    })
    await screen.findByText('12:12:ko:world-memo')
    const header = screen.getByRole('region', { name: '뷰 식별' })

    expect(
      within(header).getByText(/미래 내용 누출 검역 해제 · 김민우 · /),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('region', { name: '검역 판정' }),
    ).not.toBeInTheDocument()
  })

  it('해제 이력이 없는 뷰에는 스탬프가 서지 않는다', async () => {
    await renderAppWithSession({
      initialPath: '/anime/12/blocks/views?block=clue-board',
    })
    await screen.findByText('12:12:ko:clue-board')
    const header = screen.getByRole('region', { name: '뷰 식별' })

    expect(
      within(header).queryByText(/미래 내용 누출 검역 해제/),
    ).not.toBeInTheDocument()
  })
})
