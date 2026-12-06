import { useId, useState } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { Dialog } from '@astryxdesign/core'
import { TIER_LIST_KEY, renameTierBoard } from '@/api/tier-list'
import type { TierBoard } from '@/schemas/tier-list'
import { BUTTON, Banner } from '../-cowatch-titles/ui'
import { saveFailureText } from './messages'
import { TitleField, titleLength } from './ui'

/** 주인 수정과 같은 상한 — 서버가 앞뒤 공백을 뺀 코드 포인트로 센다. */
const TITLE_MAX = 40

/**
 * 티어표 제목 직접 입력 창 — 지금 제목을 채워 연다. 「저장」은 제목이 바뀌었을 때만 `PATCH {title}`를
 * 보내고, 실패하면 창을 열어 둔 채 알린다. Esc·바깥 누르기는 작품 창과 같이 닫기다(보내는 중에는 막는다).
 */
export function BoardTitleDialog({
  board,
  onClose,
  onRenamed,
}: {
  board: TierBoard
  onClose: () => void
  onRenamed: (from: string, to: string) => void
}) {
  const queryClient = useQueryClient()
  const headingId = useId()
  const [title, setTitle] = useState(board.title)
  const [failure, setFailure] = useState<string | null>(null)
  const [isSubmitting, setSubmitting] = useState(false)

  const trimmed = title.trim()
  const length = titleLength(title)
  const canSubmit = length >= 1 && length <= TITLE_MAX && !isSubmitting

  async function handleSubmit() {
    if (!canSubmit) return
    if (trimmed === board.title) {
      onClose()
      return
    }
    setSubmitting(true)
    setFailure(null)
    try {
      const renamed = await renameTierBoard(board.boardId, trimmed)
      onRenamed(board.title, renamed.title)
      onClose()
    } catch (error) {
      setFailure(saveFailureText(error))
    } finally {
      setSubmitting(false)
      void queryClient.invalidateQueries({ queryKey: TIER_LIST_KEY })
    }
  }

  function close() {
    if (!isSubmitting) onClose()
  }

  return (
    <Dialog
      isOpen
      width={480}
      padding={6}
      purpose="form"
      aria-labelledby={headingId}
      onOpenChange={(isOpen) => {
        if (!isOpen) close()
      }}
    >
      <div className="flex flex-col gap-[18px]">
        <h2 id={headingId} className="text-primary text-[16px] font-bold">
          제목 직접 입력
        </h2>
        <TitleField
          value={title}
          max={TITLE_MAX}
          disabled={isSubmitting}
          onChange={setTitle}
        />
        {failure !== null && (
          <Banner tone="error" title={failure} role="alert" />
        )}
        <div className="flex justify-end gap-2">
          <button
            type="button"
            className={BUTTON.outline}
            disabled={isSubmitting}
            onClick={close}
          >
            취소
          </button>
          <button
            type="button"
            className={BUTTON.dark}
            disabled={!canSubmit}
            onClick={() => void handleSubmit()}
          >
            저장
          </button>
        </div>
      </div>
    </Dialog>
  )
}
