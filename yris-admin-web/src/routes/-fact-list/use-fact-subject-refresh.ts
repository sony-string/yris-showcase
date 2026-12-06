import { useCallback } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import type { InfiniteData } from '@tanstack/react-query'
import { fetchFactPage, factListQueryOptions } from '@/api/fact-list'
import type { FactListFilter } from '@/api/fact-list'
import type { FactPage } from '@/schemas/fact-list'

export interface SubjectRef {
  block: string
  subjectKey: string
}

/**
 * 새로 받은 쪽을 받아 둔 목록에 합친다.
 *
 * 대상을 주면 그 대상이 든 쪽에서 같은 대상을 바꾸고(새 응답이 비면 뺀다), 이름·필수 블록 수는
 * 그 쪽에만 합친다. 대기·소화 실패 수는 작품 전체 값이라 모든 쪽에 쓴다 — 삽입곡 숨김 수는
 * 필터를 타는 값이라 원래 쪽 값을 둔다. 다른 쪽의 대상 객체는 그대로라 그 묶음은 다시 그리지 않는다.
 */
export function mergeFactPage<TPageParam>(
  data: InfiniteData<FactPage, TPageParam>,
  fresh: FactPage,
  target: SubjectRef | null,
): InfiniteData<FactPage, TPageParam> {
  const isTarget = (subject: SubjectRef) =>
    target !== null &&
    subject.block === target.block &&
    subject.subjectKey === target.subjectKey
  const replacement =
    target === null
      ? null
      : (fresh.subjects.find(isTarget) ??
        fresh.subjects.find((subject) => subject.block === target.block) ??
        null)

  return {
    ...data,
    pages: data.pages.map((page) => {
      const summary = {
        ...page.summary,
        pendingSourceCommandCount: fresh.summary.pendingSourceCommandCount,
        failedSourceCommandCount: fresh.summary.failedSourceCommandCount,
      }
      if (!page.subjects.some(isTarget)) return { ...page, summary }
      return {
        ...page,
        summary,
        subjects: page.subjects.flatMap((subject) =>
          isTarget(subject) ? (replacement ? [replacement] : []) : [subject],
        ),
        entityNames: { ...page.entityNames, ...fresh.entityNames },
        requiredBlockFacts: {
          ...page.requiredBlockFacts,
          ...fresh.requiredBlockFacts,
        },
      }
    }),
  }
}

/**
 * 쓰기 뒤 그 대상만 다시 받아 목록에 끼운다 — 끊어 받기 목록을 무효화하면 받은 쪽을 전부
 * 차례로 다시 받으므로, 이 한 곳에서만 캐시를 직접 고친다. 다시 받지 못하면 목록 무효화로 물러선다.
 *
 * 대상을 주지 않으면 첫 쪽을 다시 받아 대기 수만 합친다.
 */
export function useFactSubjectRefresh(animeId: number, filter: FactListFilter) {
  const queryClient = useQueryClient()

  return useCallback(
    async (target: SubjectRef | null) => {
      const { queryKey } = factListQueryOptions(animeId, filter)
      try {
        const fresh = await fetchFactPage(
          animeId,
          target === null
            ? filter
            : { ...filter, block: target.block, subject: [target.subjectKey] },
          null,
        )
        queryClient.setQueryData(queryKey, (data) =>
          data ? mergeFactPage(data, fresh, target) : data,
        )
      } catch {
        await queryClient.invalidateQueries({ queryKey })
      }
    },
    [animeId, filter, queryClient],
  )
}
