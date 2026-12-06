import { http, HttpResponse } from 'msw'
import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it } from 'vitest'
import { resetReviewMocks } from '@/mocks/review-handlers'
import { server } from '@/mocks/server'
import { renderAppWithSession } from '@/test/test-utils'

beforeEach(() => {
  resetReviewMocks()
})

/** 계약이 종류를 늘린 상황 — 목 픽스처가 아니라 이 파일만의 응답으로 세운다. */
const UNKNOWN_BLOCK_DETAIL = {
  status: 'validated',
  payload: { view: { note: '외전 메모 — 렌더러가 아직 없는 블록이다.' } },
  payloadLen: 64,
  signals: {},
  gate1Passed: true,
  gate2Passed: true,
  reasons: {},
  quality: { decision: 'pass', stopReason: 'pass', findings: [] },
  maskTokenCount: 0,
  maskedSurfaces: [],
  pendingCommandCount: 0,
  quarantineConfirmedBy: null,
  quarantineConfirmedAt: null,
  generatedTraceUrl: null,
  cardTargets: [],
  adminEdited: false,
}

describe('<ViewPreview />', () => {
  it('격리 뷰의 프리뷰에는 갈래별 배너가 선다 — 규격 불합격은 미게시 문면', async () => {
    await renderAppWithSession({
      initialPath: '/anime/12/blocks/views?block=ability-table',
    })
    await screen.findByText('12:12:ko:ability-table')
    const preview = screen.getByRole('region', { name: '블록 프리뷰' })

    expect(
      within(preview).getByText('격리 시점 본문 — 게시 대상에서 제외됩니다'),
    ).toBeInTheDocument()
  })

  it('필러 배지 갈래 격리는 본문이 온전하다는 배너를 단다', async () => {
    await renderAppWithSession({
      initialPath: '/anime/12/blocks/views?boundary=11&block=world-memo',
    })
    await screen.findByText('12:11:ko:world-memo')
    const preview = screen.getByRole('region', { name: '블록 프리뷰' })

    expect(
      within(preview).getByText(
        '격리 상태 — 필러 회차 배지 산출 문제, 본문은 온전합니다. 게시 대상에서 제외됩니다',
      ),
    ).toBeInTheDocument()
  })

  it('받은 payload를 카드로 세우고 같은 값으로 원본 JSON을 전환한다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: '/anime/12/blocks/views' })
    await screen.findByText('12:12:ko:episode-summary')
    const preview = screen.getByRole('region', { name: '블록 프리뷰' })
    expect(within(preview).getByText('기록소 개방')).toBeInTheDocument()
    expect(within(preview).getByText('EPISODE SUMMARY')).toBeInTheDocument()
    expect(within(preview).getByText('이번 회차 요약')).toBeInTheDocument()

    await user.click(within(preview).getByRole('button', { name: '원본 JSON' }))

    expect(within(preview).getByText(/"summaryBase"/)).toBeInTheDocument()
    expect(within(preview).queryByText('기록소 개방')).not.toBeInTheDocument()

    await user.click(within(preview).getByRole('button', { name: '프리뷰' }))

    expect(within(preview).getByText('기록소 개방')).toBeInTheDocument()
  })

  it('아는 10종 밖 블록은 슬러그와 원본 JSON으로 선다', async () => {
    server.use(
      http.get('*/v1/anime/:animeId/views', () =>
        HttpResponse.json({
          maxBoundary: 12,
          items: [
            {
              viewKey: '12:12:ko:spinoff-notes',
              blockType: 'spinoff-notes',
              status: 'validated',
              signalCount: 0,
              isBatchApprovable: false,
            },
          ],
        }),
      ),
      http.get('*/v1/views/:viewKey', () =>
        HttpResponse.json(UNKNOWN_BLOCK_DETAIL),
      ),
    )
    await renderAppWithSession({
      initialPath: '/anime/12/blocks/views?block=spinoff-notes',
    })
    await screen.findByText('12:12:ko:spinoff-notes')
    const preview = screen.getByRole('region', { name: '블록 프리뷰' })

    expect(within(preview).getByText('spinoff-notes')).toBeInTheDocument()
    expect(
      within(preview).getByText(/렌더러가 없어 원본 JSON으로 세웁니다/),
    ).toBeInTheDocument()
    expect(within(preview).getByText(/"외전 메모/)).toBeInTheDocument()
  })

  it('지목 행이 없는 블록도 카드마다 값 교정 대상이 되고 그 카드의 모든 칸으로 열린다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({
      initialPath: '/anime/12/blocks/views?block=timeline',
    })
    await screen.findByText('12:12:ko:timeline')
    const preview = screen.getByRole('region', { name: '블록 프리뷰' })

    await user.click(screen.getByRole('button', { name: '값 교정' }))
    await user.click(
      within(preview).getByRole('button', {
        name: '잔광 해석 — 값 교정 대상 선택',
      }),
    )

    const dialog = await screen.findByRole('dialog')
    expect(within(dialog).getByText('timeline.1')).toBeInTheDocument()
    expect(within(dialog).getByLabelText('새 값')).toHaveValue('잔광 해석')
  })

  it('보강 뒤에도 고칠 카드가 없는 뷰에서는 값 교정 입구가 닫히고 그 이유가 선다', async () => {
    server.use(
      http.get('*/v1/anime/:animeId/views', () =>
        HttpResponse.json({
          maxBoundary: 12,
          items: [
            {
              viewKey: '12:12:ko:spinoff-notes',
              blockType: 'spinoff-notes',
              status: 'validated',
              signalCount: 0,
              isBatchApprovable: false,
            },
          ],
        }),
      ),
      http.get('*/v1/views/:viewKey', () =>
        HttpResponse.json(UNKNOWN_BLOCK_DETAIL),
      ),
    )
    await renderAppWithSession({
      initialPath: '/anime/12/blocks/views?block=spinoff-notes',
    })
    await screen.findByText('12:12:ko:spinoff-notes')

    expect(screen.getByRole('button', { name: '값 교정' })).toBeDisabled()
    expect(
      screen.getByText(/이 뷰에는 값 교정으로 고칠 수 있는 카드가 없습니다/),
    ).toBeInTheDocument()
  })

  it('과거 판을 고르면 지목 모드가 풀리고 과거 판 카드는 교정 대상이 아니다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: '/anime/12/blocks/views' })
    await screen.findByText('기록소 개방')
    const history = await screen.findByRole('region', { name: '판 이력' })
    const preview = screen.getByRole('region', { name: '블록 프리뷰' })
    await user.click(screen.getByRole('button', { name: '값 교정' }))

    await user.click(
      await within(history).findByRole('button', { name: 'v5 판 보기' }),
    )

    expect(await within(preview).findByText('기록소 접근')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '값 교정' })).toBeInTheDocument()
    expect(
      within(preview).queryAllByRole('button', { name: /값 교정 대상 선택/ }),
    ).toHaveLength(0)
  })

  it('평시 프리뷰에는 교정 표시가 하나도 서지 않는다', async () => {
    await renderAppWithSession({ initialPath: '/anime/12/blocks/views' })
    await screen.findByText('12:12:ko:episode-summary')
    const preview = screen.getByRole('region', { name: '블록 프리뷰' })

    expect(
      within(preview).queryAllByRole('button', { name: /값 교정 대상 선택/ }),
    ).toHaveLength(0)
  })

  it('값 교정을 누르면 지목 모드가 서고 지목 취소로 풀린다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: '/anime/12/blocks/views' })
    await screen.findByText('12:12:ko:episode-summary')
    const preview = screen.getByRole('region', { name: '블록 프리뷰' })

    await user.click(screen.getByRole('button', { name: '값 교정' }))

    expect(
      screen.getByText('프리뷰에서 고칠 카드를 클릭하세요.'),
    ).toBeInTheDocument()
    // 요약 카드 3장 + 리드 문장 — 계약이 행을 내지 않은 리드도 본문 최상위 자리로 클릭을 받는다.
    expect(
      within(preview).getAllByRole('button', { name: /값 교정 대상 선택/ }),
    ).toHaveLength(4)

    await user.click(screen.getByRole('button', { name: '지목 취소' }))

    expect(
      within(preview).queryAllByRole('button', { name: /값 교정 대상 선택/ }),
    ).toHaveLength(0)
  })

  it('지목 모드는 Esc로도 풀린다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: '/anime/12/blocks/views' })
    await screen.findByText('12:12:ko:episode-summary')
    const preview = screen.getByRole('region', { name: '블록 프리뷰' })
    await user.click(screen.getByRole('button', { name: '값 교정' }))

    await user.keyboard('{Escape}')

    expect(screen.getByRole('button', { name: '값 교정' })).toBeInTheDocument()
    expect(
      within(preview).queryAllByRole('button', { name: /값 교정 대상 선택/ }),
    ).toHaveLength(0)
  })
})
