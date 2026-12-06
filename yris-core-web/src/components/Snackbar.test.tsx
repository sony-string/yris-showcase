import { act, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { useState } from 'react'
import {
  SNACKBAR_DURATION_MS,
  Snackbar,
  type SnackbarMessage,
} from '@/components/Snackbar'

function Harness({ initial }: { initial: SnackbarMessage }) {
  const [message, setMessage] = useState<SnackbarMessage | null>(initial)
  return <Snackbar message={message} onDismiss={() => setMessage(null)} />
}

const failure: SnackbarMessage = {
  id: 1,
  text: '저장하지 못했어요',
  actionLabel: '다시 시도',
  onAction: () => {},
}

describe('<Snackbar />', () => {
  afterEach(() => {
    vi.useRealTimers()
  })

  it('알림은 polite 고지 영역 안에 뜨고 약 6초 뒤 사라진다', () => {
    vi.useFakeTimers()
    render(<Harness initial={failure} />)
    expect(screen.getByRole('status')).toHaveTextContent('저장하지 못했어요')
    act(() => vi.advanceTimersByTime(SNACKBAR_DURATION_MS - 1))
    expect(screen.getByText('저장하지 못했어요')).toBeInTheDocument()
    act(() => vi.advanceTimersByTime(1))
    expect(screen.queryByText('저장하지 못했어요')).not.toBeInTheDocument()
  })

  it('마우스가 올라가 있는 동안은 사라지지 않고, 떠나면 남은 시간만큼 뒤에 사라진다', () => {
    vi.useFakeTimers()
    render(<Harness initial={failure} />)
    act(() => vi.advanceTimersByTime(2000))
    // 가짜 시계 위에서는 userEvent의 지연이 멈추므로 포인터 진입만 이벤트로 흉내 낸다
    fireEvent.mouseEnter(screen.getByText('저장하지 못했어요'))
    act(() => vi.advanceTimersByTime(SNACKBAR_DURATION_MS * 2))
    expect(screen.getByText('저장하지 못했어요')).toBeInTheDocument()
    fireEvent.mouseLeave(screen.getByText('저장하지 못했어요'))
    act(() => vi.advanceTimersByTime(SNACKBAR_DURATION_MS - 2000))
    expect(screen.queryByText('저장하지 못했어요')).not.toBeInTheDocument()
  })

  it('초점이 막대 안에 있는 동안은 사라지지 않는다', () => {
    vi.useFakeTimers()
    render(<Harness initial={failure} />)
    act(() => screen.getByRole('button', { name: '다시 시도' }).focus())
    act(() => vi.advanceTimersByTime(SNACKBAR_DURATION_MS * 2))
    expect(screen.getByText('저장하지 못했어요')).toBeInTheDocument()
  })
})
