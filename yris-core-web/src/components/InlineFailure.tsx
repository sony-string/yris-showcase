import { Button } from '@astryxdesign/core/Button'

/**
 * 인라인 오류 + 재시도 (SPEC-FDH-26-curation §3 FE 에러 상태).
 *
 * 실패한 **그 자리에만** 그려서 나머지 화면을 살린다 — 전체 화면 오류로 올리면 격리 단위가 사라진다.
 * 문구를 받는 이유는 경계마다 범위가 달라서다(메인 본문 전체 / 섹션 하나).
 *
 * `role="alert"`는 실패가 렌더된 시점에 스크린리더가 즉시 읽게 한다.
 */

interface InlineFailureProps {
  message: string
  retryLabel: string
  onRetry: () => void
}

export function InlineFailure({
  message,
  retryLabel,
  onRetry,
}: InlineFailureProps) {
  return (
    <div
      role="alert"
      className="border-border flex flex-col items-start gap-4 rounded-md border p-4"
    >
      <p className="text-primary text-base">{message}</p>
      <Button label={retryLabel} variant="secondary" onClick={onRetry} />
    </div>
  )
}
