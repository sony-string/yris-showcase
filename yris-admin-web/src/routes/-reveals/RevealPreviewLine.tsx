import { REVEAL_MESSAGES, describePreview } from './messages'
import type { PreviewState } from './use-reveal-preview'

const DOT = 'inline-block h-[8px] w-[8px] shrink-0 rounded-full'

/**
 * 미리보기 한 줄 — 저장 버튼 왼쪽. 앞당김은 초록 점, 늦춤(섞임 포함)은 경고 점이다. 실패해도 저장을
 * 막지 않으므로 안내 글줄만 보인다.
 */
export function RevealPreviewLine({ preview }: { preview: PreviewState }) {
  const described =
    preview.status === 'ready' ? describePreview(preview.result) : null

  if (preview.status === 'ready' && described) {
    const isUnmask = described.tone === 'unmask'
    return (
      <p
        role="status"
        className={`flex items-center gap-2 text-[13px] font-bold ${isUnmask ? 'text-success' : 'text-warning'}`}
      >
        <span
          aria-hidden="true"
          className={`${DOT} ${isUnmask ? 'bg-success' : 'bg-warning'}`}
        />
        {described.text}
      </p>
    )
  }

  const text =
    preview.status === 'loading' || preview.status === 'conflict'
      ? REVEAL_MESSAGES.previewLoading
      : preview.status === 'error'
        ? REVEAL_MESSAGES.previewFailed
        : REVEAL_MESSAGES.noChange
  return (
    <p
      role="status"
      className="text-secondary flex items-center gap-2 text-[13px]"
    >
      <span aria-hidden="true" className={`${DOT} bg-disabled`} />
      {text}
    </p>
  )
}
