import { beforeEach, describe, expect, it } from 'vitest'
import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { formatTimestamp } from '@/lib/format-timestamp'
import { resetRevealMocks } from '@/mocks/reveal-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 활동 기록 탭의 셋째 서브 탭 「공개 회차」 — 저장·자동값으로·고정 풀림 변경을 한 쪽 20개로
 * 보인다(SPEC 케이스 25). 목 말뭉치는 작품 12의 변경 23건이다.
 */

const TAB_PATH = '/anime/12/activities'

describe('<RevealActivityPanel />', () => {
  beforeEach(() => {
    resetRevealMocks()
  })

  it('셋째 서브 탭에서 변경 종류·이전 → 새·자동 행위자·새 표기를 보이고 쪽을 옮긴다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: TAB_PATH })

    const tabs = screen.getByRole('tablist', { name: '활동 기록 서브 탭' })
    expect(
      within(tabs)
        .getAllByRole('tab')
        .map((tab) => tab.textContent),
    ).toStrictEqual(['명령 기록', '상태 전이', '공개 회차'])

    await user.click(within(tabs).getByRole('tab', { name: '공개 회차' }))

    const table = await screen.findByRole('table', {
      name: '공개 회차 변경 목록',
    })
    const rows = within(table).getAllByRole('row').slice(1)
    expect(rows).toHaveLength(20)
    expect(
      rows.slice(0, 2).map((row) =>
        within(row)
          .getAllByRole('cell')
          .map((cell) => cell.textContent),
      ),
    ).toStrictEqual([
      [
        formatTimestamp('2026-10-12T03:00:00Z'),
        'roster:헬메포',
        '자동값으로',
        '3화 → 3화',
        'admin-example4',
        '자동값이 맞음',
      ],
      [
        formatTimestamp('2026-10-12T02:00:00Z'),
        'Tashigi',
        '고정 풀림',
        '1화 → 11화',
        '자동',
        '새 표기 Tashigi-chan',
      ],
    ])
    expect(within(rows[2]).getByText('저장')).toBeInTheDocument()
    expect(
      screen.getByText('1–20 / 23건 · 변경 시각 내림차순'),
    ).toBeInTheDocument()
    expect(
      within(tabs).getByRole('tab', { name: '공개 회차 23' }),
    ).toHaveAttribute('aria-selected', 'true')

    await user.click(screen.getByRole('button', { name: '2페이지' }))

    expect(
      await screen.findByText('21–23 / 23건 · 변경 시각 내림차순'),
    ).toBeInTheDocument()
  })

  it('변경이 없는 작품은 「기록 없음」이다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: '/anime/21/activities' })

    await user.click(screen.getByRole('tab', { name: '공개 회차' }))

    expect(await screen.findByText('기록 없음')).toHaveAttribute(
      'role',
      'status',
    )
  })
})
