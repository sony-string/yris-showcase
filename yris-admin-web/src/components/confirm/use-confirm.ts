import { useContext } from 'react'
import { ConfirmContext } from './confirm-context'
import type { ConfirmFn } from './confirm-context'

/**
 * 되돌리기 어려운 조작 앞에 쓰는 예/아니오 모달을 연다(ARCH-FDH-131 §6 ④).
 *
 * 호출부는 열림 상태를 들지 않는다 — 돌아온 함수를 `await` 하면 사용자가 고른 값이 온다.
 * provider는 셸이 `__root.tsx`에 한 번만 깐다.
 */
export function useConfirm(): ConfirmFn {
  const confirm = useContext(ConfirmContext)

  if (!confirm) {
    throw new Error(
      'useConfirm()은 ConfirmProvider 안에서만 쓸 수 있습니다. __root.tsx의 provider 밖에서 호출됐습니다.',
    )
  }

  return confirm
}
