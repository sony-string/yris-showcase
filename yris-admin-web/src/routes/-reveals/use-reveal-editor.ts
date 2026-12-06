import { useEffect, useState } from 'react'
import type { RevealGroup, RevealRow } from '@/schemas/name-reveals'
import {
  changedLines,
  createEditorState,
  mergeConflictRows,
  resetLine,
  setBulkDraft,
  setLineDraft,
  switchMode,
} from './editor-model'
import type { EditorMode } from './editor-model'

/**
 * 수정 칸 하나의 편집 상태 — 서버 상태가 아니라 화면 상태라 컴포넌트 로컬에 둔다. 상세를 처음 읽은 값으로
 * 열고, 충돌이면 지금 줄을 합친다.
 *
 * 넣은 값이나 사유가 있으면 「입력이 있음」을 위로 알린다 — 칸을 닫는 조작이 먼저 묻는 근거다.
 */
export function useRevealEditor(
  group: RevealGroup,
  onDirtyChange: (dirty: boolean) => void,
) {
  const [state, setState] = useState(() => createEditorState(group))
  const isDirty = changedLines(state).length > 0 || state.reason.trim() !== ''

  useEffect(() => {
    onDirtyChange(isDirty)
  }, [isDirty, onDirtyChange])

  useEffect(() => () => onDirtyChange(false), [onDirtyChange])

  return {
    state,
    setBulk: (value: number | null) =>
      setState((prev) => setBulkDraft(prev, value)),
    setLine: (nameKey: string, value: number | null) =>
      setState((prev) => setLineDraft(prev, nameKey, value)),
    resetLine: (nameKey: string) =>
      setState((prev) => resetLine(prev, nameKey)),
    switchMode: (mode: EditorMode) =>
      setState((prev) => switchMode(prev, mode)),
    setReason: (reason: string) => setState((prev) => ({ ...prev, reason })),
    merge: (rows: RevealRow[]) =>
      setState((prev) => mergeConflictRows(prev, rows)),
  }
}
