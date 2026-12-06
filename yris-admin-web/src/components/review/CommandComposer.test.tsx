import { http, HttpResponse } from 'msw'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { resetReviewMocks } from '@/mocks/review-handlers'
import { server } from '@/mocks/server'
import { renderAppWithSession } from '@/test/test-utils'
import { CommandComposer } from './CommandComposer'

beforeEach(() => {
  resetReviewMocks()
})

describe('<CommandComposer />', () => {
  it('유형을 바꾸면 수리 지침 자리가 유형을 따라간다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: '/anime/12/blocks/views' })
    await screen.findByText('12:12:ko:episode-summary')

    await user.click(screen.getByRole('button', { name: '블록 재생성 (R)' }))
    const dialog = await screen.findByRole('dialog')
    expect(
      within(dialog).getByLabelText('수리 지침 (필수)'),
    ).toBeInTheDocument()

    await user.click(within(dialog).getByRole('radio', { name: /재번역/ }))

    expect(
      within(dialog).getByLabelText('수리 지침 (필수)'),
    ).toBeInTheDocument()
  })

  it('유형에서 값 교정을 고르면 폼이 닫히고 지목 모드로 넘어간다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: '/anime/12/blocks/views' })
    await screen.findByText('12:12:ko:episode-summary')
    await user.click(screen.getByRole('button', { name: '블록 재생성 (R)' }))
    const dialog = await screen.findByRole('dialog')

    await user.click(within(dialog).getByRole('radio', { name: /값 교정/ }))

    await waitFor(() =>
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument(),
    )
    expect(
      screen.getByText('프리뷰에서 고칠 카드를 클릭하세요.'),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: '지목 취소' }),
    ).toBeInTheDocument()
  })

  it('사유 없이 적재하면 사유를 요구한다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: '/anime/12/blocks/views' })
    await screen.findByText('12:12:ko:episode-summary')
    await user.click(screen.getByRole('button', { name: '블록 재생성 (R)' }))
    const dialog = await screen.findByRole('dialog')

    await user.click(within(dialog).getByRole('button', { name: '명령 적재' }))

    expect(
      await within(dialog).findByText('사유를 입력해야 합니다'),
    ).toBeInTheDocument()
  })

  it('재생성형은 수리 지침 없이 적재하면 지침을 요구한다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: '/anime/12/blocks/views' })
    await screen.findByText('12:12:ko:episode-summary')
    await user.click(screen.getByRole('button', { name: '블록 재생성 (R)' }))
    const dialog = await screen.findByRole('dialog')
    await user.type(within(dialog).getByLabelText('사유 (필수)'), '서술 오류')

    await user.click(within(dialog).getByRole('button', { name: '명령 적재' }))

    expect(
      await within(dialog).findByText('수리 지침을 입력해야 합니다'),
    ).toBeInTheDocument()
    expect(screen.queryByText(/명령이 쌓였습니다/)).not.toBeInTheDocument()
  })

  it('적재에 성공하면 안내와 함께 그 뷰 명령 목록이 최신화된다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: '/anime/12/blocks/views' })
    await screen.findByText('12:12:ko:episode-summary')
    await user.click(screen.getByRole('button', { name: '블록 재생성 (R)' }))
    const dialog = await screen.findByRole('dialog')
    await user.type(
      within(dialog).getByLabelText('수리 지침 (필수)'),
      '2화 사건을 1화로 적었다 — 회차 좌표를 바로잡을 것',
    )
    await user.type(within(dialog).getByLabelText('사유 (필수)'), '서술 오류')

    await user.click(within(dialog).getByRole('button', { name: '명령 적재' }))

    expect(
      await screen.findByText(
        '명령이 쌓였습니다 — 반영은 증분 잡이 소화할 때 이뤄집니다',
      ),
    ).toBeInTheDocument()
    const commands = await screen.findByRole('region', {
      name: '이 뷰의 미소화 명령',
    })
    expect(await within(commands).findByText(/블록 재생성/)).toBeInTheDocument()
  })

  it('승인 취소는 확인을 한 번 거치고 곧바로 재생성 적재 폼으로 이어진다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({
      initialPath: '/anime/12/blocks/views?block=world-memo',
    })
    await screen.findByText('12:12:ko:world-memo')

    await user.click(screen.getByRole('button', { name: '승인 취소' }))
    const confirmDialog = await screen.findByRole('dialog')
    expect(
      within(confirmDialog).getByText(
        '승인을 취소하면 검수 전으로 내려갑니다 — 이어서 재생성 명령을 적재하세요',
      ),
    ).toBeInTheDocument()
    await user.click(
      within(confirmDialog).getByRole('button', { name: '승인 취소' }),
    )

    const composer = await screen.findByRole('dialog')
    expect(
      within(composer).getByRole('radio', { name: /블록 재생성/ }),
    ).toBeChecked()
  })

  it('게시본이 나간 뒤의 승인 취소는 내림으로 안내한다', async () => {
    const user = userEvent.setup()
    server.use(
      http.post('*/v1/views/promote', () =>
        HttpResponse.json(
          { type: 'transition-conflict', status: 409 },
          { status: 409 },
        ),
      ),
    )
    await renderAppWithSession({
      initialPath: '/anime/12/blocks/views?block=world-memo',
    })
    await screen.findByText('12:12:ko:world-memo')

    await user.click(screen.getByRole('button', { name: '승인 취소' }))
    const confirmDialog = await screen.findByRole('dialog')
    await user.click(
      within(confirmDialog).getByRole('button', { name: '승인 취소' }),
    )

    expect(
      await screen.findByText('게시본이 이미 나갔습니다 — 내림은 게시 탭에서'),
    ).toBeInTheDocument()
  })
})

describe('<CommandComposer /> 값 교정을 닫아 둔 블록', () => {
  it('유형 선택지에서 값 교정을 빼고 정본 통로를 안내한다', () => {
    render(
      <CommandComposer
        viewKey="12:12:ko:music-releases"
        initialCommandType="block_regen"
        isSubmitting={false}
        correctionDisabledReason="삽입곡 값은 곡 저장(삽입곡 링크 탭)에서 고칩니다 — 이 화면의 값 교정은 다음 수집이 되돌리므로 닫아 두었습니다"
        onSubmit={vi.fn()}
        onRequestCardPick={vi.fn()}
        onClose={vi.fn()}
      />,
    )
    const dialog = screen.getByRole('dialog')

    expect(
      within(dialog).queryByRole('radio', { name: /값 교정/ }),
    ).not.toBeInTheDocument()
    expect(
      within(dialog).getByRole('radio', { name: /블록 재생성/ }),
    ).toBeInTheDocument()
    expect(
      within(dialog).getByText(
        /삽입곡 값은 곡 저장\(삽입곡 링크 탭\)에서 고칩니다/,
      ),
    ).toBeInTheDocument()
  })

  it('원어 뷰에서는 유형 선택지에서 재번역을 뺀다', () => {
    render(
      <CommandComposer
        viewKey="12:12:en:episode-summary"
        initialCommandType="block_regen"
        isSubmitting={false}
        retranslateDisabledReason="원어 판은 재번역 대상이 아닙니다 — 번역 탭(KO)에서 적재합니다"
        onSubmit={vi.fn()}
        onRequestCardPick={vi.fn()}
        onClose={vi.fn()}
      />,
    )
    const dialog = screen.getByRole('dialog')

    expect(
      within(dialog).queryByRole('radio', { name: /재번역/ }),
    ).not.toBeInTheDocument()
    expect(
      within(dialog).getByRole('radio', { name: /값 교정/ }),
    ).toBeInTheDocument()
  })

  it('블록 재생성을 고르면 재생성 지침으로는 카드를 지우거나 더할 수 없다고 안내한다', () => {
    render(
      <CommandComposer
        viewKey="12:12:en:ability-table"
        initialCommandType="block_regen"
        isSubmitting={false}
        onSubmit={vi.fn()}
        onRequestCardPick={vi.fn()}
        onClose={vi.fn()}
      />,
    )

    expect(
      within(screen.getByRole('dialog')).getByText(
        /블록 재생성 지침으로는 카드를 지우거나 더할 수 없습니다/,
      ),
    ).toBeInTheDocument()
  })
})
