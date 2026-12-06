import { beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { resetFactMocks } from '@/mocks/fact-handlers'
import { resetReviewMocks } from '@/mocks/review-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 블록 뷰 ↔ 사실 목록 — 다시 만들어질 예정 표시·사실 보기 모드·블록 링크·원천 사실 고치기
 * 오류·방식 설명(SPEC 케이스 41~47).
 */

const preview = () => screen.getByRole('region', { name: '블록 프리뷰' })

async function openViews(query: string) {
  const app = await renderAppWithSession({
    initialPath: `/anime/12/blocks/views?${query}`,
  })
  // 상세가 서야 프리뷰 머리의 사실 보기 단추가 선다(그 전엔 같은 이름의 빈 자리만 있다).
  await screen.findByRole('region', { name: '뷰 식별' })
  return app
}

async function enterFactsMode() {
  await userEvent.click(
    within(preview()).getByRole('button', { name: '이 카드의 사실 보기' }),
  )
}

beforeEach(() => {
  resetReviewMocks()
  resetFactMocks()
})

describe('블록 뷰 — 다시 만들어질 예정', () => {
  it('다시 만들어질 뷰는 탭 이름 꼬리와 상세 배지·줄로 알리고 승인을 막지 않는다', async () => {
    await openViews('boundary=11&block=episode-summary')

    expect(
      screen.getByRole('button', {
        name: '회차별 요약 — 다음 증분 잡에서 다시 만들어짐',
      }),
    ).toBeInTheDocument()
    const header = screen.getByRole('region', { name: '뷰 식별' })
    expect(within(header).getByText('다시 만들어질 예정')).toBeInTheDocument()
    expect(header).toHaveTextContent(
      /사실 교정 반영됨\(10\. 19\. \d\d:00\) — 다음 증분 잡에서 이 뷰가 다시 만들어집니다/,
    )
    expect(screen.getByRole('button', { name: /^승인/ })).toBeEnabled()
  })

  it('다시 만들어질 예정이 아닌 뷰에는 아무 표시도 없다', async () => {
    await openViews('block=clue-board')

    expect(
      screen.getByRole('button', { name: '단서 정리' }),
    ).toBeInTheDocument()
    expect(screen.queryByText('다시 만들어질 예정')).not.toBeInTheDocument()
  })
})

describe('블록 뷰 — 사실 보기', () => {
  it('사실 보기 모드에서 카드를 누르면 그 카드 출처 대상의 사실 목록이 열린다', async () => {
    const { router } = await openViews('block=clue-board')

    await enterFactsMode()
    expect(
      within(preview()).getByText(
        '사실을 볼 카드를 누르세요 — 원천 사실을 지목할 수 없는 카드는 고를 수 없습니다',
      ),
    ).toBeInTheDocument()
    await userEvent.click(
      within(preview()).getByRole('link', {
        name: '등대의 잔광 — 사실 목록 열기',
      }),
    )

    await screen.findByRole('region', { name: '사실 목록' })
    expect(router.state.location.pathname).toBe('/anime/12/facts')
    expect(router.state.location.search).toMatchObject({
      block: 'clue-board',
      subject: ['clue-board-clue-0'],
    })
    expect(
      await screen.findByRole('region', { name: 'The basement key 대상' }),
    ).toBeInTheDocument()
  })

  it('합쳐진 카드는 출처 접기 키 둘을, 출처 없는 카드는 카드 접기 키를 싣고 지목할 수 없는 카드는 덮개가 없다', async () => {
    await openViews('block=episode-summary')
    await enterFactsMode()

    const merged = within(preview()).getByRole('link', {
      name: '누락된 좌표 — 사실 목록 열기',
    })
    const href = decodeURIComponent(merged.getAttribute('href') ?? '')
    expect(href).toContain('episode-summary-summaryBase-1')
    expect(href).toContain('episode-summary-summaryBase-1-alt')
    expect(
      within(preview()).queryByRole('link', {
        name: '다음 관측 — 사실 목록 열기',
      }),
    ).not.toBeInTheDocument()
  })

  it('인물 관계도는 사실 보기 모드에서 인물 카드를 펴고 출처 없는 카드는 카드 접기 키로 간다', async () => {
    await openViews('block=character-graph')
    await enterFactsMode()

    const link = within(preview()).getByRole('link', {
      name: '리안 — 사실 목록 열기',
    })
    expect(decodeURIComponent(link.getAttribute('href') ?? '')).toContain(
      'character-graph-characters-0',
    )
  })

  it('Esc를 누르면 사실 보기가 풀린다', async () => {
    await openViews('block=clue-board')
    await enterFactsMode()

    await userEvent.keyboard('{Escape}')

    expect(
      within(preview()).queryByRole('link', { name: /사실 목록 열기$/ }),
    ).not.toBeInTheDocument()
    expect(
      within(preview()).getByRole('button', { name: '이 카드의 사실 보기' }),
    ).toBeInTheDocument()
  })

  it('과거 판을 열면 사실 보기가 풀린다', async () => {
    await openViews('block=episode-summary')
    await enterFactsMode()
    const card = screen.getByRole('region', { name: /판 이력/ })

    await userEvent.click(
      await within(card).findByRole('button', { name: 'v5 판 보기' }),
    )

    expect(
      within(preview()).queryByRole('link', { name: /사실 목록 열기$/ }),
    ).not.toBeInTheDocument()
  })

  it('이 블록의 사실 목록 링크는 지금 블록을 실어 사실 목록으로 간다', async () => {
    await openViews('block=world-memo')

    expect(
      within(preview()).getByRole('link', { name: '이 블록의 사실 목록' }),
    ).toHaveAttribute('href', '/anime/12/facts?block=world-memo')
  })
})

describe('블록 뷰 — 원천 사실 고치기 오류·방식 설명', () => {
  async function submitSourceCorrection(title: string) {
    await openViews('block=clue-board')
    await userEvent.click(screen.getByRole('button', { name: '값 교정' }))
    await userEvent.click(
      within(preview()).getByRole('button', {
        name: `${title} — 값 교정 대상 선택`,
      }),
    )
    const dialog = await screen.findByRole('dialog')
    await userEvent.click(
      within(dialog).getByRole('radio', { name: '원천 사실 고치기' }),
    )
    await userEvent.clear(within(dialog).getByLabelText('새 값'))
    await userEvent.type(within(dialog).getByLabelText('새 값'), 'Fixed title')
    await userEvent.type(
      within(dialog).getByLabelText('사유 (필수)'),
      '원문 오기',
    )
    await userEvent.click(
      within(dialog).getByRole('button', { name: '원천 사실 교정 확인' }),
    )
    await userEvent.click(
      within(dialog).getByRole('button', { name: '확인하고 적재' }),
    )
    return dialog
  }

  it('원천 사실이 그사이 바뀌었으면 창 안에 알리고 고른 출처 키의 사실 목록으로 잇는다', async () => {
    const dialog = await submitSourceCorrection('지워진 해도')

    expect(
      await within(dialog).findByText(
        /이 카드의 원천 사실이 그사이 바뀌었습니다/,
      ),
    ).toBeInTheDocument()
    const link = within(dialog).getByRole('link', {
      name: '사실 목록에서 보기',
    })
    expect(decodeURIComponent(link.getAttribute('href') ?? '')).toContain(
      'clue-board-clue-1',
    )
    expect(screen.getByRole('dialog')).toBeInTheDocument()
  })

  it('같은 키 사실이 둘이면 대상 전체를 지우라고 안내한다', async () => {
    const dialog = await submitSourceCorrection('봉인의 조건')

    expect(
      await within(dialog).findByText(
        '같은 대상 키 사실이 한 회차에 둘 이상이라 여기서 고칠 수 없습니다 — 사실 목록에서 대상 전체를 지우세요',
      ),
    ).toBeInTheDocument()
  })

  it('원천 사실 고치기·카드 삭제 설명에 사실만 반영 문장이 든다', async () => {
    await openViews('block=clue-board')
    await userEvent.click(screen.getByRole('button', { name: '값 교정' }))
    await userEvent.click(
      within(preview()).getByRole('button', {
        name: '등대의 잔광 — 값 교정 대상 선택',
      }),
    )
    const dialog = await screen.findByRole('dialog')

    expect(
      within(dialog).getByText(
        /사실 목록의 「사실만 반영」으로 뷰는 그대로 두고 챗봇에 먼저 반영할 수 있습니다/,
      ),
    ).toBeInTheDocument()
    expect(
      within(dialog).getByText(
        /「사실만 반영」으로 챗봇에서 먼저 뺄 수 있습니다/,
      ),
    ).toBeInTheDocument()
    await waitFor(() => {
      expect(
        within(dialog).getByText(
          /「사실만 반영」도 이 명령은 처리하지 않습니다/,
        ),
      ).toBeInTheDocument()
    })
  })
})
