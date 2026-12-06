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

describe('<ReviewVerdictPanel />', () => {
  it('어긋난 것만 항목으로 서고 통과한 게이트는 그리지 않는다', async () => {
    await renderAppWithSession({ initialPath: '/anime/12/blocks/views' })
    const panel = await screen.findByRole('region', { name: '검수 판단' })

    expect(within(panel).getByText('번역·요약 품질 지적')).toBeInTheDocument()
    expect(within(panel).getByText('임시 이름 표기')).toBeInTheDocument()
    expect(
      within(panel).queryByText('구조 검사 미통과'),
    ).not.toBeInTheDocument()
    expect(within(panel).getByText('걸린 것 2건')).toBeInTheDocument()
  })

  it('원어 판이 검증 상태가 아니면 승인이 잠기고 원어 사유가 선다', async () => {
    await renderAppWithSession({
      initialPath: '/anime/12/blocks/views?boundary=11&block=clue-board',
    })
    await screen.findByText('12:11:ko:clue-board')
    const panel = screen.getByRole('region', { name: '검수 판단' })

    expect(within(panel).getByRole('button', { name: /^승인/ })).toBeDisabled()
    expect(
      within(panel).getByText(
        /원어 판이 검증 상태가 아닙니다 — 원어 탭에서 먼저 처리하세요/,
      ),
    ).toBeInTheDocument()
  })

  it('근거류는 접혀 있다가 「지적된 대목 보기」로 펼친다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({
      initialPath: '/anime/12/blocks/views?block=deduction-board',
    })
    await screen.findByText('12:12:ko:deduction-board')
    const panel = screen.getByRole('region', { name: '검수 판단' })
    const fold = within(panel).getByText('지적된 대목 보기')
    const details = fold.closest('details')

    expect(details).not.toBeNull()
    expect(details).not.toHaveAttribute('open')
    expect(within(panel).getByText('근거 없는 추정이 섞였다')).not.toBeVisible()

    await user.click(fold)

    expect(details).toHaveAttribute('open')
    expect(within(panel).getByText('근거 없는 추정이 섞였다')).toBeVisible()
  })

  it('걸린 것이 없으면 한 줄로 끝난다', async () => {
    await renderAppWithSession({
      initialPath: '/anime/12/blocks/views?block=clue-board',
    })
    const panel = await screen.findByRole('region', { name: '검수 판단' })

    expect(
      within(panel).getByText('검수 판단에 걸린 항목이 없습니다'),
    ).toBeInTheDocument()
  })

  it('하네스 카드는 수리 요약으로 서고 지적 목록은 싣지 않는다', async () => {
    // 하네스 사유의 지적은 마지막 수리 라운드 기록이라 반려된 수리판의 것일 수 있다 —
    // 지적 네 자리는 품질 카드(quality.findings) 한 자리에서만 그린다.
    await renderAppWithSession({ initialPath: '/anime/12/blocks/views' })
    const panel = await screen.findByRole('region', { name: '검수 판단' })

    expect(
      within(panel).getByText(
        '수리를 시도했지만 개선되지 않아 중단했다 · 자동 수리 2회 시도, 반영 안 됨',
      ),
    ).toBeInTheDocument()
    expect(within(panel).queryByText('기준')).not.toBeInTheDocument()
  })

  it('지적 네 자리는 품질 카드에서 서고 결손 자리는 문구로 드러난다', async () => {
    await renderAppWithSession({
      initialPath: '/anime/12/blocks/views?block=deduction-board',
    })
    const panel = await screen.findByRole('region', { name: '검수 판단' })

    expect(within(panel).getAllByText('기준')).toHaveLength(1)
    expect(within(panel).getByText('수리 지침')).toBeInTheDocument()
    expect(
      within(panel).getByText('중단 사유 · 재생성 라운드 상한 도달'),
    ).toBeInTheDocument()
  })

  it('가려진 이름은 프리뷰에서 짚고 참고 축으로 한 번 더 세운다', async () => {
    await renderAppWithSession({ initialPath: '/anime/12/blocks/views' })
    await screen.findByText('12:12:ko:episode-summary')
    const panel = screen.getByRole('region', { name: '검수 판단' })

    expect(screen.getAllByLabelText('이름 가림 자리')).toHaveLength(2)
    expect(
      within(panel).getByText('참고 · 가려진 이름 2개'),
    ).toBeInTheDocument()
    expect(
      within(panel).getByText(/대상 · 블랙 록 · 서던 크로스/),
    ).toBeInTheDocument()
  })

  it('사람 수정본은 상세 머리와 판 행 두 곳에 정체 표시로 붙는다', async () => {
    await renderAppWithSession({ initialPath: '/anime/12/blocks/views' })
    await screen.findByText('12:12:ko:episode-summary')

    expect(await screen.findAllByText('사람 수정본')).toHaveLength(2)
  })

  it('항목이 서 있으면 확인 체크 전까지 승인이 비활성이다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: '/anime/12/blocks/views' })
    await screen.findByText('12:12:ko:episode-summary')

    expect(screen.getByRole('button', { name: '승인 (A)' })).toBeDisabled()

    await user.click(
      screen.getByRole('checkbox', { name: '위 2건을 확인했습니다' }),
    )

    expect(screen.getByRole('button', { name: '승인 (A)' })).toBeEnabled()
  })

  it('격리는 확인 체크로 넘길 수 없다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({
      initialPath: '/anime/12/blocks/views?block=ability-table',
    })
    await screen.findByText('12:12:ko:ability-table')

    await user.click(
      screen.getByRole('checkbox', { name: '위 1건을 확인했습니다' }),
    )

    expect(screen.getByRole('button', { name: '승인 (A)' })).toBeDisabled()
    expect(
      screen.getByText(/검역·격리는 확인 체크로 넘길 수 없습니다/),
    ).toBeInTheDocument()
  })

  it('승인이 성공해도 그 블록에 머물고 상태만 다시 읽는다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: '/anime/12/blocks/views' })
    await screen.findByText('12:12:ko:episode-summary')
    await user.click(
      screen.getByRole('checkbox', { name: '위 2건을 확인했습니다' }),
    )

    await user.click(screen.getByRole('button', { name: '승인 (A)' }))

    const header = await screen.findByRole('region', { name: '뷰 식별' })
    await waitFor(() =>
      expect(within(header).getByText('approved')).toBeInTheDocument(),
    )
    expect(
      within(header).getByText('12:12:ko:episode-summary'),
    ).toBeInTheDocument()
  })

  it('일괄 승인은 자격 있는 대상 목록을 보이고 한 번의 호출로 올린다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: '/anime/12/blocks/views' })
    await screen.findByText('12:12:ko:episode-summary')

    await user.click(
      screen.getByRole('button', { name: '12화 · KO 일괄 승인 (4건)' }),
    )
    const dialog = await screen.findByRole('dialog')
    expect(within(dialog).getByText('인물 관계도')).toBeInTheDocument()

    await user.click(
      within(dialog).getByRole('button', { name: '4건 일괄 승인' }),
    )

    expect(
      await screen.findByRole('button', { name: '12화 · KO 일괄 승인 (0건)' }),
    ).toBeInTheDocument()
  })

  it('일괄 승인이 무효화되면 안내 후 목록·상세를 다시 읽는다', async () => {
    const user = userEvent.setup()
    server.use(
      http.post('*/v1/views/promote', () =>
        HttpResponse.json(
          { type: 'transition-conflict', status: 409 },
          { status: 409 },
        ),
      ),
    )
    await renderAppWithSession({ initialPath: '/anime/12/blocks/views' })
    await screen.findByText('12:12:ko:episode-summary')

    await user.click(
      screen.getByRole('button', { name: '12화 · KO 일괄 승인 (4건)' }),
    )
    const dialog = await screen.findByRole('dialog')
    await user.click(
      within(dialog).getByRole('button', { name: '4건 일괄 승인' }),
    )

    expect(
      await screen.findByText(
        '일괄 승인이 무효화됐습니다 — 자격을 다시 확인하세요',
      ),
    ).toBeInTheDocument()
    await waitFor(() =>
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument(),
    )
  })
})
