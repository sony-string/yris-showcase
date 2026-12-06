import { createContext, use, useCallback, useRef, useState } from 'react'
import type { SnackbarMessage } from '@/components/Snackbar'

export type KurumiNotice = Pick<SnackbarMessage, 'text' | 'tone'>

export type NotifyKurumi = (notice: KurumiNotice) => void

/** 이벤트 하나에 알림 막대 하나 — 공유·신고·삭제가 같은 막대를 쓴다. 알림마다 새 번호를 준다. */
export function useKurumiSnackbar() {
  const [message, setMessage] = useState<SnackbarMessage | null>(null)
  const serialRef = useRef(0)

  const notify = useCallback<NotifyKurumi>((notice) => {
    serialRef.current += 1
    setMessage({ id: serialRef.current, ...notice })
  }, [])
  const dismiss = useCallback(() => setMessage(null), [])

  return { message, notify, dismiss }
}

/**
 * 알림 막대에 알리는 길 — 막대는 화면들을 감싸는 틀(`event.kurumi.tsx`)이 하나 들고, 각 화면은 이 값으로 알린다.
 * 화면을 옮겨 가도 막대가 같은 자리에 남아, 공유한 뒤 「처음으로」 가도 알림이 끊기지 않는다.
 */
export const KurumiNotifyContext = createContext<NotifyKurumi>(() => {})

export function useKurumiNotify(): NotifyKurumi {
  return use(KurumiNotifyContext)
}
