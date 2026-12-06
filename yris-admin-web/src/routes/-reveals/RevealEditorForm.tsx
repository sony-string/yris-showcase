import { useEffect, useRef, useState } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { nameRevealsQueryKey } from '@/api/name-reveals'
import type { RevealGroup, RevealRow } from '@/schemas/name-reveals'
import { RevealLineTable } from './RevealLineTable'
import { RevealModeBar } from './RevealModeBar'
import { RevealPreviewLine } from './RevealPreviewLine'
import { RevealReasonField, RevealSaveAlert } from './RevealReasonField'
import type { SaveAlert } from './RevealReasonField'
import type { RowNotice } from './RevealTable'
import { OUTLINE_BUTTON, SOLID_BUTTON } from './controls'
import {
  buildSaveRows,
  canSave,
  changedLines,
  reasonProblem,
} from './editor-model'
import { REVEAL_MESSAGES } from './messages'
import {
  classifyWriteFailure,
  useRevealRefresh,
  useRevealSave,
} from './use-reveal-commands'
import { useRevealEditor } from './use-reveal-editor'
import { useRevealPreview } from './use-reveal-preview'

interface RevealEditorFormProps {
  animeId: number
  group: RevealGroup
  title: string
  onClose: () => void
  /** 충돌 응답의 줄을 읽지 못했을 때 상세를 다시 읽는다. */
  onReload: () => Promise<RevealGroup | undefined>
  onDirtyChange: (dirty: boolean) => void
  onSaved: (adminEdited: number) => void
  onGone: (notice: RowNotice) => void
}

/**
 * 편집 칸 — 모드·줄 표·사유·미리보기·저장. 저장 중에는 입력·모드 전환·저장을 잠근다.
 *
 * 충돌(409)이면 칸을 지키고 지금 값을 합쳐 다시 저장하게 한다. 묶음이 사라졌거나 고칠 수 없는 이름이면
 * 칸을 닫고 그 줄 자리에 안내를 남긴다. 그 밖의 실패는 칸을 지키고 「다시 시도」를 준다.
 */
export function RevealEditorForm({
  animeId,
  group,
  title,
  onClose,
  onReload,
  onDirtyChange,
  onSaved,
  onGone,
}: RevealEditorFormProps) {
  const queryClient = useQueryClient()
  const editor = useRevealEditor(group, onDirtyChange)
  const { state } = editor
  const save = useRevealSave(animeId, group.groupRef)
  const refresh = useRevealRefresh(animeId)
  const rows = buildSaveRows(state)
  const preview = useRevealPreview(
    animeId,
    group.groupRef,
    rows,
    save.isPending,
  )
  const [alert, setAlert] = useState<SaveAlert | null>(null)
  const handledConflictAt = useRef(0)

  // 미리보기 충돌도 저장 충돌과 같게 — 지금 값을 합쳐 다시 부르게 하고 넣은 값·사유는 지킨다.
  useEffect(() => {
    if (preview.status !== 'conflict') return
    if (preview.at === handledConflictAt.current) return
    handledConflictAt.current = preview.at
    void mergeConflict(preview.rows)
  })

  const isLocked = save.isPending
  const problem = reasonProblem(state.reason)
  const showReasonProblem = changedLines(state).length > 0 && problem !== null
  const max = group.lastBoundary ?? 9_999
  const fallback = state.lines[0]?.seenRevealStart ?? group.firstAppearance ?? 1

  /**
   * 충돌 응답의 지금 줄을 합친다 — 줄을 읽지 못했으면 상세를 다시 읽어 합친다. 목록 쪽도 다시 읽어, 목록
   * 줄의 공개 회차·직접 고침이 수정 칸의 새 현재값과 어긋나지 않게 한다.
   */
  async function mergeConflict(rows: RevealRow[] | null) {
    void queryClient.invalidateQueries({
      queryKey: [...nameRevealsQueryKey(animeId), 'list'],
    })
    const fresh = rows ?? (await onReload())?.rows
    if (fresh) editor.merge(fresh)
    setAlert('conflict')
  }

  function handleSave() {
    setAlert(null)
    void queryClient.cancelQueries({
      queryKey: [...nameRevealsQueryKey(animeId), 'preview', group.groupRef],
    })
    save.mutate(
      { rows, reason: state.reason },
      {
        onSuccess: (result) => {
          refresh()
          onSaved(result.views.adminEdited)
        },
        onError: async (error) => {
          const failure = classifyWriteFailure(error)
          if (failure.kind === 'conflict') {
            await mergeConflict(failure.rows)
            return
          }
          if (failure.kind === 'gone' || failure.kind === 'notEditable') {
            refresh()
            onGone({
              groupRef: group.groupRef,
              message:
                failure.kind === 'gone'
                  ? REVEAL_MESSAGES.groupGone
                  : REVEAL_MESSAGES.notEditable,
            })
            return
          }
          setAlert('failed')
        },
      },
    )
  }

  return (
    <div
      role="group"
      aria-label={`${title} ${REVEAL_MESSAGES.detailArea}`}
      className="flex flex-col gap-3"
    >
      <RevealModeBar
        state={state}
        max={max}
        fallback={fallback}
        disabled={isLocked}
        onModeChange={editor.switchMode}
        onBulkChange={editor.setBulk}
      />
      <RevealLineTable
        state={state}
        max={max}
        disabled={isLocked}
        onLineChange={editor.setLine}
        onLineReset={editor.resetLine}
      />
      <RevealReasonField
        id={`reveal-reason-${group.groupRef}`}
        reason={state.reason}
        problem={showReasonProblem ? problem : null}
        disabled={isLocked}
        onChange={editor.setReason}
      />
      <RevealSaveAlert alert={alert} disabled={isLocked} onRetry={handleSave} />
      <div className="flex flex-wrap items-center justify-between gap-3">
        <RevealPreviewLine preview={preview} />
        <div className="flex gap-2">
          <button
            type="button"
            className={OUTLINE_BUTTON}
            disabled={isLocked}
            onClick={onClose}
          >
            {REVEAL_MESSAGES.cancel}
          </button>
          <button
            type="button"
            className={SOLID_BUTTON}
            disabled={isLocked || !canSave(state)}
            onClick={handleSave}
          >
            {isLocked ? REVEAL_MESSAGES.saving : REVEAL_MESSAGES.save}
          </button>
        </div>
      </div>
    </div>
  )
}
