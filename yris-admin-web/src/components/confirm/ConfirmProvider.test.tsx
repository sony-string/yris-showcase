import { describe, expect, it, vi } from 'vitest'
import { render, renderHook, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { ConfirmProvider } from './ConfirmProvider'
import { useConfirm } from './use-confirm'

/**
 * 공용 확인 모달 (SPEC-FDH-131-shell §4 케이스 8·9).
 *
 * 이번 스토리에는 사용처가 하나도 없다 — 첫 사용처가 붙을 때까지 이 두 케이스가 유일한
 * 검증 수단이다(§8).
 */

/** 버튼 하나로 `confirm()`을 부르고 확정된 값을 화면에 적는 최소 호출부. */
function ConfirmCaller({
  onAnswer,
  destructive = false,
}: {
  onAnswer: (answer: boolean) => void
  destructive?: boolean
}) {
  const confirm = useConfirm()

  return (
    <button
      type="button"
      onClick={async () => {
        onAnswer(await confirm({ title: '정말 삭제할까요?', destructive }))
      }}
    >
      열기
    </button>
  )
}

describe('공용 확인 모달', () => {
  it('확인을 클릭하면 true로 확정되고 모달이 닫힌다', async () => {
    const onAnswer = vi.fn()
    render(
      <ConfirmProvider>
        <ConfirmCaller onAnswer={onAnswer} />
      </ConfirmProvider>,
    )

    await userEvent.click(screen.getByRole('button', { name: '열기' }))
    expect(screen.getByText('정말 삭제할까요?')).toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: '확인' }))

    expect(onAnswer).toHaveBeenCalledWith(true)
    expect(screen.queryByText('정말 삭제할까요?')).not.toBeInTheDocument()
  })

  it('취소를 클릭하면 false로 확정되고 모달이 닫힌다', async () => {
    const onAnswer = vi.fn()
    render(
      <ConfirmProvider>
        <ConfirmCaller onAnswer={onAnswer} />
      </ConfirmProvider>,
    )

    await userEvent.click(screen.getByRole('button', { name: '열기' }))
    await userEvent.click(screen.getByRole('button', { name: '취소' }))

    expect(onAnswer).toHaveBeenCalledWith(false)
    expect(screen.queryByText('정말 삭제할까요?')).not.toBeInTheDocument()
  })

  it('provider 밖에서 useConfirm()을 호출하면 오류를 던진다', () => {
    // React가 렌더 예외를 콘솔로 다시 뱉는다 — 테스트 출력만 조용히 시킨다.
    const consoleError = vi.spyOn(console, 'error').mockImplementation(() => {})

    expect(() => renderHook(() => useConfirm())).toThrow(/ConfirmProvider/)

    consoleError.mockRestore()
  })
})
