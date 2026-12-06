import { useCallback } from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import {
  nameRevealsQueryKey,
  revealActivitiesQueryKey,
  revertReveal,
  saveReveal,
} from '@/api/name-reveals'
import { ApiError } from '@/lib/fetch-client'
import { revealConflictRowsSchema } from '@/schemas/name-reveals'
import type {
  RevealRevertRow,
  RevealRow,
  RevealSaveRow,
} from '@/schemas/name-reveals'

/**
 * 저장·되돌리기 뒤 다시 읽을 자리 — 이 탭 전부, 작품의 다시 만들어질 뷰 수, 블록 뷰 목록·상세, 공개
 * 회차 활동 기록. 작품 번호의 타입은 각 선례 키를 그대로 따른다(섞으면 앞자리 무효화가 빗나간다).
 */
export function useRevealRefresh(animeId: number) {
  const queryClient = useQueryClient()
  return useCallback(() => {
    for (const queryKey of [
      nameRevealsQueryKey(animeId),
      ['anime', animeId, 'rebuild-pending'],
      ['views', String(animeId)],
      ['view'],
      revealActivitiesQueryKey(animeId),
    ]) {
      void queryClient.invalidateQueries({ queryKey })
    }
  }, [animeId, queryClient])
}

export function useRevealSave(animeId: number, groupRef: string) {
  return useMutation({
    mutationFn: ({ rows, reason }: { rows: RevealSaveRow[]; reason: string }) =>
      saveReveal(animeId, groupRef, rows, reason.trim()),
  })
}

export function useRevealRevert(animeId: number) {
  return useMutation({
    mutationFn: ({
      groupRef,
      rows,
      reason,
    }: {
      groupRef: string
      rows: RevealRevertRow[]
      reason: string
    }) => revertReveal(animeId, groupRef, rows, reason.trim()),
  })
}

export type WriteFailure =
  /** `rows`가 null이면 확장 속성을 읽지 못한 것이다 — 상세를 다시 읽는다. */
  | { kind: 'conflict'; rows: RevealRow[] | null }
  | { kind: 'gone' }
  | { kind: 'notEditable' }
  | { kind: 'notPinned' }
  | { kind: 'failed' }

/** 쓰기 실패를 슬러그로 가른다 — 모르는 실패·5xx·네트워크는 전부 「다시 시도」 갈래다. */
export function classifyWriteFailure(error: unknown): WriteFailure {
  if (!(error instanceof ApiError)) return { kind: 'failed' }
  if (error.type === 'reveal-conflict') {
    const parsed = revealConflictRowsSchema.safeParse(error.body?.rows)
    return { kind: 'conflict', rows: parsed.success ? parsed.data : null }
  }
  if (error.type === 'not-found') return { kind: 'gone' }
  if (error.type === 'reveal-not-editable') return { kind: 'notEditable' }
  if (error.type === 'reveal-not-pinned') return { kind: 'notPinned' }
  return { kind: 'failed' }
}
