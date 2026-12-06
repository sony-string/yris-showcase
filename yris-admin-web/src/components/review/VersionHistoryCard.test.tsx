import { http, HttpResponse } from 'msw'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it } from 'vitest'
import { resetReviewMocks } from '@/mocks/review-handlers'
import { server } from '@/mocks/server'
import { renderAppWithSession } from '@/test/test-utils'

beforeEach(() => {
  resetReviewMocks()
})

/**
 * 12화·KO 회차별 요약(대표 v6 · 과거 판 v5·v4)이 다 선 뒤의 두 영역.
 *
 * 상세가 오기 전에는 프리뷰 자리에 같은 이름의 자리표시 카드가 서므로, 본문이 실제로 그려진
 * 뒤에 영역을 잡아야 한다 — 먼저 잡으면 갈려 나간 자리표시를 들고 있게 된다.
 */
async function openEpisodeSummary() {
  await renderAppWithSession({ initialPath: '/anime/12/blocks/views' })
  await screen.findByText('기록소 개방')
  const card = await screen.findByRole('region', { name: '판 이력' })
  await within(card).findByRole('button', { name: 'v6 판 보기' })
  return { card, preview: screen.getByRole('region', { name: '블록 프리뷰' }) }
}

describe('<VersionHistoryCard />', () => {
  it('판을 누르면 프리뷰가 그 판의 본문을 블록으로 그린다', async () => {
    const user = userEvent.setup()
    const { card, preview } = await openEpisodeSummary()

    await user.click(within(card).getByRole('button', { name: 'v5 판 보기' }))

    // 판 이력 카드가 아니라 메인 프리뷰가 그 판의 카드로 다시 선다.
    expect(await within(preview).findByText('기록소 접근')).toBeInTheDocument()
    expect(within(preview).getByText('v5 판의 서술.')).toBeInTheDocument()
    expect(within(preview).queryByText('기록소 개방')).not.toBeInTheDocument()
  })

  it('과거 판을 보는 동안 열람 알림이 서고 대표 판으로 돌아올 수 있다', async () => {
    const user = userEvent.setup()
    const { card, preview } = await openEpisodeSummary()

    await user.click(within(card).getByRole('button', { name: 'v5 판 보기' }))

    expect(
      await within(preview).findByText(
        '과거 판 열람 중 — v5(approved)은 대표 판이 아닙니다. 검수 판단·조작은 대표 판 v6 기준입니다.',
      ),
    ).toBeInTheDocument()

    await user.click(
      within(preview).getByRole('button', { name: '대표 판 보기' }),
    )

    expect(within(preview).getByText('기록소 개방')).toBeInTheDocument()
    expect(
      within(preview).queryByText(/과거 판 열람 중/),
    ).not.toBeInTheDocument()
  })

  it('대표 판 행을 다시 누르면 대표 판으로 돌아온다', async () => {
    const user = userEvent.setup()
    const { card, preview } = await openEpisodeSummary()
    await user.click(within(card).getByRole('button', { name: 'v4 판 보기' }))
    expect(await within(preview).findByText('항로 추적')).toBeInTheDocument()

    await user.click(within(card).getByRole('button', { name: 'v6 판 보기' }))

    expect(within(preview).getByText('기록소 개방')).toBeInTheDocument()
  })

  it('보는 중 배지는 대표 배지와 따로 움직인다', async () => {
    const user = userEvent.setup()
    const { card } = await openEpisodeSummary()
    const activeRow = within(card).getByRole('button', { name: 'v6 판 보기' })
    expect(activeRow).toHaveTextContent('대표')
    expect(activeRow).toHaveTextContent('보는 중')

    await user.click(within(card).getByRole('button', { name: 'v5 판 보기' }))

    expect(activeRow).toHaveTextContent('대표')
    expect(activeRow).not.toHaveTextContent('보는 중')
    expect(
      within(card).getByRole('button', { name: 'v5 판 보기' }),
    ).toHaveTextContent('보는 중')
  })

  it('프리뷰 머리는 지금 보는 판 번호를 밝힌다', async () => {
    const user = userEvent.setup()
    const { card, preview } = await openEpisodeSummary()
    expect(within(preview).getByText('대표 판 v6')).toBeInTheDocument()

    await user.click(within(card).getByRole('button', { name: 'v5 판 보기' }))

    expect(within(preview).getByText('과거 판 v5')).toBeInTheDocument()
  })

  it('원본 JSON 전환도 지금 보는 판을 가리킨다', async () => {
    const user = userEvent.setup()
    const { card, preview } = await openEpisodeSummary()
    await user.click(within(card).getByRole('button', { name: 'v5 판 보기' }))
    await within(preview).findByText('기록소 접근')

    await user.click(within(preview).getByRole('button', { name: '원본 JSON' }))

    expect(
      within(preview).getByText(/이번 회차 요약 \(v5\)/),
    ).toBeInTheDocument()
  })

  it('승인하면 판 이력의 판 상태도 함께 바뀐다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({
      initialPath: '/anime/12/blocks/views?block=clue-board',
    })
    const card = await screen.findByRole('region', { name: '판 이력' })
    expect(await within(card).findByText('validated')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: '승인 (A)' }))

    // 승인은 활성 판의 상태 열을 바꾼다 — 판 이력을 다시 읽지 않으면 배지가 옛 상태로 남는다.
    await waitFor(() =>
      expect(within(card).getByText('approved')).toBeInTheDocument(),
    )
  })

  it('대표 지정은 판 이력과 상세를 다시 읽는다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({
      initialPath: '/anime/12/blocks/views?block=character-graph',
    })
    const card = await screen.findByRole('region', { name: '판 이력' })

    await user.click(
      await within(card).findByRole('button', { name: 'v2 이 버전을 대표로' }),
    )

    await waitFor(() =>
      expect(
        within(card).queryByRole('button', { name: 'v2 이 버전을 대표로' }),
      ).not.toBeInTheDocument(),
    )
    expect(
      within(card).getByRole('button', { name: 'v3 이 버전을 대표로' }),
    ).toBeInTheDocument()
  })

  it('대표 판이 게시 중이면 대표 지정이 잠기고 사유가 선다', async () => {
    await renderAppWithSession({
      initialPath: '/anime/12/blocks/views?block=music-releases',
    })
    const card = await screen.findByRole('region', { name: '판 이력' })

    expect(
      await within(card).findByRole('button', { name: 'v1 이 버전을 대표로' }),
    ).toBeDisabled()
    expect(
      within(card).getByText('게시 중 — 되돌리기·내림은 게시 탭에서'),
    ).toBeInTheDocument()
  })

  it('재생성 신판이 대표면 배지와 직전 판 복귀를 함께 그린다', async () => {
    await renderAppWithSession({
      initialPath: '/anime/12/blocks/views?block=character-graph',
    })
    const card = await screen.findByRole('region', { name: '판 이력' })

    expect(
      await within(card).findByText(
        '재생성 산출(미승인) — 직전 판 v2은 계속 게시 중',
      ),
    ).toBeInTheDocument()
    expect(
      within(card).getByRole('button', { name: '직전 판 v2으로 복귀' }),
    ).toBeInTheDocument()
  })

  it('판 이력만 실패하면 그 영역만 오류로 서고 판정 조작은 그대로 산다', async () => {
    server.use(
      http.get(
        '*/v1/views/:viewKey/versions',
        () => new HttpResponse(null, { status: 500 }),
      ),
    )
    await renderAppWithSession({
      initialPath: '/anime/12/blocks/views?block=clue-board',
    })
    const card = await screen.findByRole('region', { name: '판 이력' })

    expect(
      await within(card).findByRole('button', { name: '판 이력 다시 시도' }),
    ).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '승인 (A)' })).toBeEnabled()
  })
})
