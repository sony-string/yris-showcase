import type { ReactNode } from 'react'
import { OUTLINE_BUTTON } from './controls'
import { REVEAL_MESSAGES } from './messages'

/** 목록 카드의 테두리 — 표와 상태 글줄이 같은 틀에 앉는다. */
export function TableCard({ children }: { children: ReactNode }) {
  return (
    <div className="border-border bg-surface overflow-hidden rounded-[14px] border">
      {children}
    </div>
  )
}

/** 읽는 중·빈 목록 글줄. 빈 목록은 상태 알림으로 읽힌다. */
export function ListMessage({
  message,
  isStatus = false,
}: {
  message: string
  isStatus?: boolean
}) {
  return (
    <TableCard>
      <p
        role={isStatus ? 'status' : undefined}
        className="text-secondary px-[22px] py-10 text-center text-[13px]"
      >
        {message}
      </p>
    </TableCard>
  )
}

/** 목록만 못 읽었을 때 — 이 자리에만 오류와 「다시 시도」를 둔다. */
export function ListError({ onRetry }: { onRetry: () => void }) {
  return (
    <TableCard>
      <div
        role="alert"
        className="flex flex-col items-center gap-3 px-[22px] py-10"
      >
        <p className="text-secondary text-[13px]">불러오지 못했습니다</p>
        <button
          type="button"
          className={OUTLINE_BUTTON}
          aria-label={`${REVEAL_MESSAGES.tableLabel} 다시 시도`}
          onClick={onRetry}
        >
          {REVEAL_MESSAGES.retry}
        </button>
      </div>
    </TableCard>
  )
}
