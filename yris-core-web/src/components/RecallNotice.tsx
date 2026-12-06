import { useEffect, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { formatRechargeIn } from '@/lib/recall-duration'
import type { RecallNoticeKind } from '@/lib/recall-chat'

interface RecallNoticeProps {
  kind: RecallNoticeKind
  resetsAt?: string | null
  onResend?: () => void
  /** 후보 확인 중 — 알림은 남기고 [다시 보내기]만 잠근다(§2.8 4). */
  isResendDisabled?: boolean
}

const MESSAGE_KEYS = {
  reconnecting: 'recall.notice.reconnecting',
  failed: 'recall.notice.failed',
  failedFinal: 'recall.notice.failed',
  timedOut: 'recall.notice.timedOut',
  expired: 'recall.notice.expired',
  otherAccount: 'recall.notice.otherAccount',
  quotaExhausted: 'recall.notice.quotaExhausted',
} as const satisfies Record<RecallNoticeKind, string>

/**
 * 입력창 바로 위 한 줄 상태 알림 (Figma `FDH112/StatusNotice` 7변형 · SPEC-FDH-112-web §5.1).
 *
 * [다시 보내기]는 서버 실패·시간 초과에만 있다(`onResend`). 「서버 실패(다시 보내기 없음)」
 * (`failedFinal`)은 같은 문구에 버튼만 없다. 한도 소진의 {t}는 1분마다 다시 그린다(§2.3 4).
 */
export function RecallNotice({
  kind,
  resetsAt,
  onResend,
  isResendDisabled = false,
}: RecallNoticeProps) {
  const { t } = useTranslation()
  const now = useMinuteClock(kind === 'quotaExhausted')
  const hasResend =
    onResend !== undefined && (kind === 'failed' || kind === 'timedOut')
  const message =
    kind === 'quotaExhausted'
      ? t(MESSAGE_KEYS[kind], {
          t: resetsAt ? formatRechargeIn(resetsAt, now, t) : '',
        })
      : t(MESSAGE_KEYS[kind])

  return (
    <div
      role="status"
      data-notice={kind}
      className="bg-muted text-primary flex items-center justify-between gap-3 rounded-lg px-3 py-2 text-base"
    >
      <p>{message}</p>
      {hasResend && (
        <button
          type="button"
          disabled={isResendDisabled}
          onClick={onResend}
          className="border-border bg-surface shrink-0 rounded-full border px-3 py-1 text-sm font-medium disabled:opacity-40"
        >
          {t('recall.resend')}
        </button>
      )}
    </div>
  )
}

/** 1분마다 바뀌는 현재 시각 — 켜져 있을 때만 타이머를 돈다. */
function useMinuteClock(enabled: boolean): number {
  const [now, setNow] = useState(() => Date.now())
  useEffect(() => {
    if (!enabled) return
    const timer = setInterval(() => setNow(Date.now()), 60_000)
    return () => clearInterval(timer)
  }, [enabled])
  return enabled ? now : 0
}
