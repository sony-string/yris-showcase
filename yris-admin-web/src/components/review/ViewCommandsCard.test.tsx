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

async function openSeasonSummary() {
  const rendered = await renderAppWithSession({
    initialPath: '/anime/12/blocks/views?block=season-summary',
  })
  await screen.findByText('12:12:ko:season-summary')
  return rendered
}

describe('<ViewCommandsCard />', () => {
  it('그 뷰 대상 미소화 명령을 행으로 나열하고 승인 자격을 막는 사유를 밝힌다', async () => {
    await openSeasonSummary()
    const card = await screen.findByRole('region', {
      name: '이 뷰의 미소화 명령',
    })

    expect(within(card).getAllByText('소화 대기')).toHaveLength(2)
    expect(
      within(card).getByText(
        '미소화 명령 2건 — 소화되거나 취소되어야 승인할 수 있습니다',
      ),
    ).toBeInTheDocument()
  })

  it('행별 취소는 사유를 받고 목록을 최신화한다', async () => {
    const user = userEvent.setup()
    await openSeasonSummary()
    const card = await screen.findByRole('region', {
      name: '이 뷰의 미소화 명령',
    })

    await user.click(
      within(card).getByRole('button', {
        name: '값 교정 · 12화 · KO · 시즌별 요약 취소',
      }),
    )
    const dialog = await screen.findByRole('dialog')
    await user.type(within(dialog).getByRole('textbox'), '오적재')
    await user.click(within(dialog).getByRole('button', { name: '취소 요청' }))

    await waitFor(() =>
      expect(within(card).getAllByText('소화 대기')).toHaveLength(1),
    )
  })

  it('이미 소화된 명령의 취소는 안내와 함께 목록을 최신화한다', async () => {
    const user = userEvent.setup()
    server.use(
      http.post('*/v1/commands/:commandId/cancel', () =>
        HttpResponse.json(
          { type: 'command-consumed', status: 409 },
          { status: 409 },
        ),
      ),
    )
    await openSeasonSummary()
    const card = await screen.findByRole('region', {
      name: '이 뷰의 미소화 명령',
    })

    await user.click(
      within(card).getByRole('button', {
        name: '재번역 · 12화 · KO · 시즌별 요약 취소',
      }),
    )
    const dialog = await screen.findByRole('dialog')
    await user.type(within(dialog).getByRole('textbox'), '오적재')
    await user.click(within(dialog).getByRole('button', { name: '취소 요청' }))

    expect(
      await within(card).findByText(
        '이미 반영된 명령입니다 — 되돌리려면 반대 방향 교정을 새로 적재하세요',
      ),
    ).toBeInTheDocument()
    expect(within(card).getAllByText('소화 대기')).toHaveLength(2)
  })

  it('미소화 명령이 없으면 그 사실만 말한다', async () => {
    await renderAppWithSession({
      initialPath: '/anime/12/blocks/views?block=clue-board',
    })
    const card = await screen.findByRole('region', {
      name: '이 뷰의 미소화 명령',
    })

    expect(
      await within(card).findByText('미소화 명령이 없습니다'),
    ).toBeInTheDocument()
  })
})
