import { createContext } from 'react'

/** 호출 규약의 정본은 ARCH-FDH-131 §6 ④다 — 여기서 항목을 늘리거나 이름을 바꾸지 않는다. */
export interface ConfirmOptions {
  title: string
  description?: string
  confirmLabel?: string
  cancelLabel?: string
  /** 되돌리기 어려운 조작이면 확인 버튼을 위험 표시 변형으로 렌더한다. */
  destructive?: boolean
}

export type ConfirmFn = (options: ConfirmOptions) => Promise<boolean>

/**
 * provider가 없을 때를 값으로 구분하려고 기본값을 `null`로 둔다 —
 * `useConfirm()`이 조용히 실패하지 않고 오류를 던지게 하는 근거다(SPEC §2 · 케이스 9).
 */
export const ConfirmContext = createContext<ConfirmFn | null>(null)
