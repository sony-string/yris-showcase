import { Button } from '@astryxdesign/core'
import type { BoundaryPublishResult } from '@/schemas/publish'
import {
  PUBLISH_MESSAGES,
  failureReasonLabel,
  formatPublishFailure,
  formatPublishSuccess,
} from './messages'

interface PublishResultProps {
  result: BoundaryPublishResult
  isRetrying: boolean
  onRetry: () => void
}

/**
 * 게시 실행 결과 (FR-12 · SC-7 · US-3.3).
 *
 * ⚠ **성공·부분 실패를 가르는 것은 `failed[]`의 길이지 상태 코드가 아니다** — 부분 실패도
 * 200이다(SD-4). 그래서 이 컴포넌트가 받는 것은 오류가 아니라 200 응답 하나이고, 가름은
 * 아래 한 줄에서 끝난다.
 */
export function PublishResult({
  result,
  isRetrying,
  onRetry,
}: PublishResultProps) {
  if (result.failed.length === 0) {
    return (
      <p role="status" className="text-secondary text-[12.5px]">
        {formatPublishSuccess(result)}
      </p>
    )
  }

  return (
    <div
      role="alert"
      className="bg-brand-coral-tint border-brand-coral-soft flex items-start justify-between gap-4 rounded-[10px] border px-3 py-2.5"
    >
      <div className="min-w-0">
        <p className="text-brand-coral text-[12.5px] font-bold">
          {formatPublishFailure(result)}
        </p>
        <ul className="text-secondary mt-1 flex flex-col gap-0.5 text-[11.5px]">
          {result.failed.map((item) => (
            <li key={item.viewKey}>
              {/* 서버 영문 코드가 아니라 §3.5 문구로 옮긴다(§2 블록 16항). */}
              {`${item.viewKey} — ${failureReasonLabel(item.reason)}`}
            </li>
          ))}
        </ul>
        {result.publishedCeiling === null && (
          <p className="text-brand-coral mt-1 text-[11.5px]">
            {PUBLISH_MESSAGES.ceilingFailed}
          </p>
        )}
      </div>

      {/*
       * 재시도는 **같은 경계 게시를 그대로 다시 부르는 것**이다 — 실패분만 골라 보내는 수단이
       * 계약에 없고, 두 쓰기가 다 멱등이라 재호출이 곧 재시도다(형제 SPEC §3.4 3항).
       */}
      <Button
        variant="primary"
        size="sm"
        label={PUBLISH_MESSAGES.retryAction}
        isLoading={isRetrying}
        onClick={onRetry}
      />
    </div>
  )
}
