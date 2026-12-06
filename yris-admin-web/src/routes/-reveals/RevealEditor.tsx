import { useQuery } from '@tanstack/react-query'
import { revealGroupQueryOptions } from '@/api/name-reveals'
import type { RevealGroupSummary } from '@/schemas/name-reveals'
import { RevealEditorForm } from './RevealEditorForm'
import type { RowNotice } from './RevealTable'
import { OUTLINE_BUTTON } from './controls'
import { REVEAL_MESSAGES } from './messages'

interface RevealEditorProps {
  animeId: number
  summary: RevealGroupSummary
  onClose: () => void
  onDirtyChange: (dirty: boolean) => void
  onSaved: (adminEdited: number) => void
  onGone: (notice: RowNotice) => void
}

/**
 * 수정 칸 — 상세를 읽어 편집 칸을 연다. 상세를 못 읽으면 이 칸에만 오류와 「다시 시도」를 보인다(목록은
 * 그대로 선다).
 */
export function RevealEditor({
  animeId,
  summary,
  onClose,
  onDirtyChange,
  onSaved,
  onGone,
}: RevealEditorProps) {
  const detail = useQuery(revealGroupQueryOptions(animeId, summary.groupRef))
  const title = summary.nameKo ?? summary.nameEn ?? summary.groupKey

  if (detail.isPending) {
    return (
      <p className="text-secondary py-3 text-[13px]">
        {REVEAL_MESSAGES.loading}
      </p>
    )
  }
  if (detail.isError) {
    return (
      <div role="alert" className="flex items-center gap-3 py-3">
        <p className="text-secondary text-[13px]">불러오지 못했습니다</p>
        <button
          type="button"
          className={OUTLINE_BUTTON}
          aria-label={`${title} ${REVEAL_MESSAGES.detailArea} 다시 시도`}
          onClick={() => {
            void detail.refetch()
          }}
        >
          {REVEAL_MESSAGES.retry}
        </button>
        <button type="button" className={OUTLINE_BUTTON} onClick={onClose}>
          {REVEAL_MESSAGES.cancel}
        </button>
      </div>
    )
  }

  return (
    <RevealEditorForm
      animeId={animeId}
      group={detail.data}
      title={title}
      onClose={onClose}
      onReload={async () => (await detail.refetch()).data}
      onDirtyChange={onDirtyChange}
      onSaved={onSaved}
      onGone={onGone}
    />
  )
}
