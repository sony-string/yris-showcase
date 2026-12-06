import { useCallback, useState } from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import {
  enrichmentCandidatesQueryKey,
  submitEnrichmentDecision,
  withdrawEnrichmentDecision,
} from '@/api/enrichment'
import type { EnrichmentCandidate } from '@/schemas/enrichment'
import type { DecisionKind } from './DecisionDialog'
import { describeFailure } from './messages'
import type { RequestFailure } from './messages'

interface DecisionAttempt {
  kind: DecisionKind
  candidate: EnrichmentCandidate
  reason: string
}

export interface OpenDialog {
  kind: DecisionKind
  candidate: EnrichmentCandidate
  /** 앞선 시도의 사유 — 거부돼도 입력을 지우지 않는다(FR-8). */
  reason: string
}

interface CardFailure {
  failure: RequestFailure
  /** 무엇을 하다 실패했나 — 재시도가 같은 조작을 같은 입력으로 다시 연다. */
  kind: DecisionKind
  /** 그때 실었던 사유 — 재시도에서 입력을 지우지 않는다(FR-8 · US-2.4). */
  reason: string
}

/**
 * 판정 셋의 쓰기 배선 — 다이얼로그 상태 · 카드별 실패 문면 · 쓰기 뒤 재조회.
 *
 * **낙관적 업데이트를 두지 않는다**(ARCH §3). 판정 둘은 즉시 반영조차 아니라 앞질러 그리면
 * 어드민이 「반영됐다」로 읽는다 — 성공하면 목록을 다시 읽어 서버가 만든 판정 축으로 카드를 세운다.
 *
 * 재조회는 `invalidateQueries`가 아니라 **`resetQueries`**다. 같은 키의 재조회는 이전 데이터를
 * 남기는 것이 기본 거동이라, 무효화만으로는 방금 승격한 카드가 잠깐 대기 후보 그대로 보인다 —
 * 낙관적 업데이트를 뺀 이유가 거기서 무너진다(SPEC §3).
 */
export function useEnrichmentDecisions(animeId: string) {
  const queryClient = useQueryClient()
  const [dialog, setDialog] = useState<OpenDialog | null>(null)
  const [failures, setFailures] = useState<Record<string, CardFailure>>({})
  /** 다이얼로그를 닫지 않는 갈래(`invalid-request`)의 사유 — 입력칸 옆에 선다. */
  const [submitError, setSubmitError] = useState<string | null>(null)

  const refreshList = useCallback(() => {
    void queryClient.resetQueries({
      queryKey: enrichmentCandidatesQueryKey(animeId),
    })
  }, [queryClient, animeId])

  const mutation = useMutation({
    mutationFn: ({ kind, candidate, reason }: DecisionAttempt) =>
      kind === 'withdraw'
        ? withdrawEnrichmentDecision(animeId, candidate.candidateId, reason)
        : submitEnrichmentDecision(
            animeId,
            candidate.candidateId,
            kind,
            reason,
          ),
    onSuccess: (_result, attempt) => {
      setDialog(null)
      setSubmitError(null)
      forgetFailure(attempt.candidate.candidateId)
      refreshList()
    },
    onError: (error, attempt) => {
      const failure = describeFailure(error)
      // 입력 자체가 거부됐다 — 창을 닫지 않고 입력칸 옆에 사유를 붙인다(케이스 40).
      if (failure.keepsDialogOpen) {
        setSubmitError(failure.message)
        return
      }
      setSubmitError(null)
      setDialog(null)
      setFailures((previous) => ({
        ...previous,
        [attempt.candidate.candidateId]: {
          failure,
          kind: attempt.kind,
          reason: attempt.reason,
        },
      }))
      // 「화면이 낡았다」는 사실 자체인 갈래는 목록을 다시 받아야 옳은 축으로 선다(FR-8).
      if (failure.refreshes) refreshList()
    },
  })

  function forgetFailure(candidateId: string) {
    setFailures((previous) => {
      if (!(candidateId in previous)) return previous
      return Object.fromEntries(
        Object.entries(previous).filter(([id]) => id !== candidateId),
      )
    })
  }

  function openDialog(kind: DecisionKind, candidate: EnrichmentCandidate) {
    setSubmitError(null)
    const failed = failures[candidate.candidateId]
    // 같은 조작을 다시 여는 것이면 앞선 사유를 들고 온다 — 거부가 입력을 지우지 않는다.
    const reason = failed?.kind === kind ? failed.reason : ''
    setDialog({ kind, candidate, reason })
  }

  /** 실패한 조작을 같은 입력으로 다시 연다 — 재시도가 곧 복구인 갈래에만 붙는다. */
  function retry(candidate: EnrichmentCandidate) {
    const failed = failures[candidate.candidateId]
    if (!failed) return
    setSubmitError(null)
    setDialog({ kind: failed.kind, candidate, reason: failed.reason })
  }

  function submit(reason: string) {
    if (!dialog) return
    setSubmitError(null)
    setDialog({ ...dialog, reason })
    forgetFailure(dialog.candidate.candidateId)
    mutation.mutate({ ...dialog, reason })
  }

  return {
    dialog,
    submitError,
    isSubmitting: mutation.isPending,
    failureOf: (candidateId: string) => failures[candidateId]?.failure ?? null,
    openDialog,
    closeDialog: () => {
      setDialog(null)
      setSubmitError(null)
    },
    retry,
    submit,
  }
}
