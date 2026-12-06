import { render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import { ComposerLaunchRow } from './ComposerLaunchRow'

describe('<ComposerLaunchRow />', () => {
  it('값 교정을 닫아 둔 블록에서는 입구가 비활성이고 정본 통로를 안내한다', () => {
    render(
      <ComposerLaunchRow
        areShortcutsEnabled
        isPicking={false}
        correctionDisabledReason="삽입곡 값은 곡 저장(삽입곡 링크 탭)에서 고칩니다 — 이 화면의 값 교정은 다음 수집이 되돌리므로 닫아 두었습니다"
        onOpen={vi.fn()}
        onTogglePicking={vi.fn()}
      />,
    )

    expect(screen.getByRole('button', { name: '값 교정' })).toBeDisabled()
    expect(
      screen.getByText(/삽입곡 값은 곡 저장\(삽입곡 링크 탭\)에서 고칩니다/),
    ).toBeInTheDocument()
  })

  it('보통 블록에서는 값 교정 입구가 열려 있다', () => {
    render(
      <ComposerLaunchRow
        areShortcutsEnabled
        isPicking={false}
        onOpen={vi.fn()}
        onTogglePicking={vi.fn()}
      />,
    )

    expect(screen.getByRole('button', { name: '값 교정' })).toBeEnabled()
    expect(screen.queryByText(/삽입곡 값은 곡 저장/)).not.toBeInTheDocument()
  })

  it('원어 뷰에서는 재번역 입구가 비활성이고 번역 탭을 안내한다', () => {
    render(
      <ComposerLaunchRow
        areShortcutsEnabled
        isPicking={false}
        retranslateDisabledReason="원어 판은 재번역 대상이 아닙니다 — 번역 탭(KO)에서 적재합니다"
        onOpen={vi.fn()}
        onTogglePicking={vi.fn()}
      />,
    )

    expect(screen.getByRole('button', { name: '재번역' })).toBeDisabled()
    expect(screen.getByRole('button', { name: '값 교정' })).toBeEnabled()
    expect(
      screen.getByText(/원어 판은 재번역 대상이 아닙니다/),
    ).toBeInTheDocument()
  })
})
