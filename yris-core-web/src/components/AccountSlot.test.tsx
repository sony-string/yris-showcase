import { afterEach, describe, expect, it, vi } from 'vitest'
import { screen, within } from '@testing-library/react'
import { renderWithProviders } from '@/test/test-utils'
import { AccountSlot } from '@/components/AccountSlot'

/**
 * 계정 슬롯 — SPEC-FDH-26-shell §4 케이스 7·8·9.
 *
 * 이 슬라이스가 지는 것은 **자리·삽입 계약·생존**뿐이다. 슬롯 내용의 3상태 렌더·AuthModal·
 * `GET /v1/users/me` 소비는 FDH-28 이관분이라 여기서 검증하지 않는다(SPEC §1 FR-5 경계).
 * 예약 치수의 실제 값과 시프트 0은 jsdom이 계산하지 못해 E2E 케이스 7b가 진다.
 */
describe('<AccountSlot />', () => {
  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('주입한 노드가 슬롯 위치에 그대로 렌더된다', () => {
    renderWithProviders(
      <AccountSlot>
        <button type="button">주입된 계정 영역</button>
      </AccountSlot>,
    )

    const slot = screen.getByTestId('account-slot')

    expect(
      within(slot).getByRole('button', { name: '주입된 계정 영역' }),
    ).toBeVisible()
    expect(
      within(slot).queryByTestId('account-slot-placeholder'),
    ).not.toBeInTheDocument()
  })

  it('슬롯 내용이 주입되지 않으면 중립 placeholder가 자리를 지킨다', () => {
    renderWithProviders(<AccountSlot />)

    const slot = screen.getByTestId('account-slot')
    const placeholder = within(slot).getByTestId('account-slot-placeholder')

    expect(placeholder).toBeInTheDocument()
    // 중립 = 읽히는 내용이 없다. 보조기술에 빈 자리를 읽히지 않는다.
    expect(placeholder).toHaveAttribute('aria-hidden', 'true')
    expect(slot).toHaveTextContent(/^$/)
  })

  it('슬롯 내용이 렌더 중 예외를 던져도 셸이 죽지 않고 슬롯만 비운다', () => {
    // React 에러바운더리는 포획한 예외를 console.error로 남긴다 — 테스트 출력만 조용히 한다.
    vi.spyOn(console, 'error').mockImplementation(() => {})

    function FailingAccountContent(): never {
      throw new Error('users/me 조회 실패')
    }

    renderWithProviders(
      <AccountSlot>
        <FailingAccountContent />
      </AccountSlot>,
    )

    const slot = screen.getByTestId('account-slot')

    expect(slot).toBeInTheDocument()
    expect(
      within(slot).getByTestId('account-slot-placeholder'),
    ).toBeInTheDocument()
  })
})
