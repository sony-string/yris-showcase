import { useCallback } from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import {
  factFieldRulesQueryOptions,
  submitFactCorrection,
  submitFactRemoval,
} from '@/api/fact-list'
import type { FactListFilter } from '@/api/fact-list'
import { pendingCommandsQueryOptions } from '@/api/pending-commands'
import { cancelCommand } from '@/api/review'
import type {
  FactCorrectionRequest,
  FactRemovalRequest,
} from '@/schemas/fact-list'
import { useFactSubjectRefresh } from './use-fact-subject-refresh'
import type { SubjectRef } from './use-fact-subject-refresh'

/**
 * 사실 목록의 쓰기 셋(고치기·지우기·대기 명령 취소)과 그 뒤 재조회.
 *
 * 쓰기 뒤에는 그 대상만 다시 받아 끼우고, 작품의 대기 명령과 블록 뷰 목록·상세(승인 차단이
 * 바뀐다)를 무효화한다. 낙관적 갱신은 없다 — 응답 뒤 그 대상을 다시 받는다.
 */
export function useFactCommands(animeId: number, filter: FactListFilter) {
  const queryClient = useQueryClient()
  const refreshSubject = useFactSubjectRefresh(animeId, filter)

  const refreshAfterWrite = useCallback(
    async (target: SubjectRef, options: { rules?: boolean } = {}) => {
      await Promise.all([
        refreshSubject(target),
        queryClient.invalidateQueries({
          queryKey: pendingCommandsQueryOptions(animeId).queryKey,
        }),
        queryClient.invalidateQueries({ queryKey: ['views', String(animeId)] }),
        queryClient.invalidateQueries({ queryKey: ['view'] }),
        options.rules
          ? queryClient.invalidateQueries({
              queryKey: factFieldRulesQueryOptions().queryKey,
            })
          : undefined,
      ])
    },
    [animeId, queryClient, refreshSubject],
  )

  const correct = useMutation({
    mutationFn: (request: FactCorrectionRequest) =>
      submitFactCorrection(animeId, request),
  })

  const remove = useMutation({
    mutationFn: (request: FactRemovalRequest) =>
      submitFactRemoval(animeId, request),
  })

  const cancel = useMutation({
    mutationFn: (variables: { commandId: string; reason: string }) =>
      cancelCommand(variables.commandId, variables.reason),
  })

  return { correct, remove, cancel, refreshAfterWrite, refreshSubject }
}
