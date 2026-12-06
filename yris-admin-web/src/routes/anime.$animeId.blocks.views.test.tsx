import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it } from 'vitest'
import { resetReviewMocks } from '@/mocks/review-handlers'
import { renderAppWithSession } from '@/test/test-utils'

beforeEach(() => {
  resetReviewMocks()
})

describe('<BlockReviewPage />', () => {
  it('축을 생략하고 들어오면 최대 경계·ko·첫 블록으로 착지한다', async () => {
    await renderAppWithSession({ initialPath: '/anime/12/blocks/views' })

    expect(
      await screen.findByText('12:12:ko:episode-summary'),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: '회차별 요약 — 신호 2건' }),
    ).toHaveAttribute('aria-current', 'true')
  })

  /** SPEC-FDH-371-admin-web 케이스 12 — 경계 고르기와 뷰 머리에 보이는 번호를 붙인다. */
  it('경계 고르기와 뷰 머리에 통산 경계와 사용자에게 보이는 번호를 함께 적는다', async () => {
    await renderAppWithSession({ initialPath: '/anime/12/blocks/views' })
    await screen.findByText('12:12:ko:episode-summary')

    expect(
      await within(screen.getByRole('region', { name: '뷰 식별' })).findByText(
        '경계 12화 · S1 · 12화',
      ),
    ).toBeInTheDocument()
    expect(
      within(screen.getByRole('region', { name: '검수 축' })).getAllByText(
        '12화까지 본 사용자 기준 · S1 · 12화',
      ),
    ).not.toHaveLength(0)
  })

  it('좌표를 실은 딥링크로 들어오면 그 뷰가 선택된 채 열린다', async () => {
    await renderAppWithSession({
      initialPath:
        '/anime/12/blocks/views?boundary=12&lang=ko&block=character-graph&unreviewedOnly=false',
    })

    expect(
      await screen.findByText('12:12:ko:character-graph'),
    ).toBeInTheDocument()
  })

  it('주소의 뷰가 없으면 목록은 서고 선택만 비운다', async () => {
    await renderAppWithSession({
      initialPath: '/anime/12/blocks/views?block=spinoff-notes',
    })

    expect(
      await screen.findByText('주소의 뷰를 찾지 못했습니다'),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: '단서 정리' }),
    ).toBeInTheDocument()
    expect(screen.queryByLabelText('검수 판단')).not.toBeInTheDocument()
  })

  it('탭을 옮기면 주소의 검색 파라미터가 따라 바뀐다', async () => {
    const user = userEvent.setup()
    const { router } = await renderAppWithSession({
      initialPath: '/anime/12/blocks/views',
    })
    await screen.findByText('12:12:ko:episode-summary')

    await user.click(screen.getByRole('button', { name: '시즌별 요약' }))

    expect(
      await screen.findByText('12:12:ko:season-summary'),
    ).toBeInTheDocument()
    expect(router.state.location.searchStr).toBe('?block=season-summary')
  })

  it('탭 배지는 서버가 실어 준 신호 수를 그대로 그린다', async () => {
    await renderAppWithSession({ initialPath: '/anime/12/blocks/views' })

    const tab = await screen.findByRole('button', {
      name: '회차별 요약 — 신호 2건',
    })
    expect(tab).toHaveTextContent('2')
  })

  it('미검수만 보기를 켜면 검수 대상 행만 남는다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: '/anime/12/blocks/views' })
    await screen.findByText('12:12:ko:episode-summary')

    await user.click(screen.getByRole('checkbox', { name: '미검수만 보기' }))

    // 승인·게시 이후 상태의 뷰는 목록에서 빠져 탭이 비활성으로 남는다.
    expect(
      await screen.findByRole('button', { name: '세계관 메모 — 뷰 없음' }),
    ).toBeDisabled()
    expect(
      screen.getByRole('button', { name: '삽입곡 정리 — 뷰 없음' }),
    ).toBeDisabled()
  })

  it('미검수만 보기를 켠 채 승인하면 필터에서 빠진 것을 밝히고 그 자리에서 필터를 끌 수 있다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({
      initialPath:
        '/anime/12/blocks/views?block=clue-board&unreviewedOnly=true',
    })
    await screen.findByText('12:12:ko:clue-board')

    await user.click(screen.getByRole('button', { name: '승인 (A)' }))

    // 승인된 뷰는 미검수 목록에서 빠진다 — 주소 오류 문구가 아니라 필터 문구가 선다.
    expect(
      await screen.findByText(/이 블록은 미검수 목록에서 빠졌습니다/),
    ).toBeInTheDocument()
    expect(
      screen.queryByText('주소의 뷰를 찾지 못했습니다'),
    ).not.toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: '미검수만 보기 끄기' }))

    expect(await screen.findByText('12:12:ko:clue-board')).toBeInTheDocument()
    const header = screen.getByRole('region', { name: '뷰 식별' })
    expect(within(header).getByText('approved')).toBeInTheDocument()
  })

  it('승인 이후 상태의 뷰는 읽기 전용이라 승인 취소만 열린다', async () => {
    await renderAppWithSession({
      initialPath: '/anime/12/blocks/views?block=world-memo',
    })
    await screen.findByText('12:12:ko:world-memo')

    expect(screen.getByRole('button', { name: '승인 (A)' })).toBeDisabled()
    expect(screen.getByRole('button', { name: '승인 취소' })).toBeEnabled()
  })

  it('회차를 옮기면 언어를 유지한 채 그 경계의 첫 블록에 착지한다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({
      initialPath: '/anime/12/blocks/views?block=season-summary',
    })
    await screen.findByText('12:12:ko:season-summary')

    await user.click(screen.getByRole('button', { name: '이전 회차' }))

    expect(
      await screen.findByText('12:11:ko:episode-summary'),
    ).toBeInTheDocument()
  })
})
