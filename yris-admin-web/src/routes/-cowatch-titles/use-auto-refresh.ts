import { useMutation, useQueryClient } from '@tanstack/react-query'
import type { QueryClient } from '@tanstack/react-query'
import {
  cowatchTitleQueryOptions,
  refreshTargetsQueryOptions,
  setAutoRefresh,
} from '@/api/cowatch-titles'
import type {
  CowatchTitle,
  CowatchTitlePage,
  CowatchTitleRow,
} from '@/schemas/cowatch-titles'
import { describeFailure, slugOf } from './messages'
import { titleWriteKey } from './use-title-writes'

/**
 * 정기 갱신 켜고 끄기(#33, SD-40) — 목록 행의 토글과 정기 갱신 화면의 「빼기」가 같이 쓴다
 * (SPEC-FDH-230-web §3.2 쓰기 표).
 *
 * - 키는 작품 쓰기와 같은 `['cowatch-title-write', id]`다 — 보내는 동안 그 작품의 토글만 끈다.
 * - 성공하면 응답 `result`로 작품 캐시를 바꾸고, 목록 쪽 캐시의 그 행 값도 바로 고친 뒤 목록·이력을
 *   다시 받는다(정기 갱신 대상 수 「정기 갱신 {n}」도 다시 센다).
 * - 실패하면 원래 값 그대로 두고 §3.4 문구를 그 자리에 보인다.
 */

/** 목록 쪽 캐시(목록 쪽·정기 갱신 대상)의 그 행을 응답 값으로 고친다. */
function patchListCaches(queryClient: QueryClient, result: CowatchTitle) {
  queryClient.setQueriesData<CowatchTitlePage | CowatchTitleRow[]>(
    { queryKey: ['cowatch-titles'] },
    (previous) => {
      if (previous === undefined) return previous
      // 정기 갱신 대상 — 끈 작품은 뺀다. 켠 작품은 행 전체를 몰라 다시 받기에 맡긴다.
      if (Array.isArray(previous)) {
        return result.autoRefresh
          ? previous
          : previous.filter(
              (row) => row.cowatchTitleId !== result.cowatchTitleId,
            )
      }
      return {
        ...previous,
        items: previous.items.map((row) =>
          row.cowatchTitleId === result.cowatchTitleId
            ? { ...row, autoRefresh: result.autoRefresh }
            : row,
        ),
      }
    },
  )
}

export function useAutoRefreshWrite(
  cowatchTitleId: number,
  options: { onSuccess?: (result: CowatchTitle) => void } = {},
) {
  const queryClient = useQueryClient()
  const mutation = useMutation({
    mutationKey: titleWriteKey(cowatchTitleId),
    mutationFn: (autoRefresh: boolean) =>
      setAutoRefresh(cowatchTitleId, autoRefresh),
    onSuccess: ({ result }) => {
      queryClient.setQueryData(
        cowatchTitleQueryOptions(cowatchTitleId).queryKey,
        result,
      )
      patchListCaches(queryClient, result)
      options.onSuccess?.(result)
      void queryClient.invalidateQueries({ queryKey: ['cowatch-titles'] })
      void queryClient.invalidateQueries({ queryKey: ['cowatch-history'] })
    },
    onError: (error) => {
      // 그새 지워진 작품이다 — 목록과 대상을 다시 받아 그 행을 걷는다.
      if (slugOf(error) === 'cowatch-title-not-found') {
        void queryClient.invalidateQueries({
          queryKey: refreshTargetsQueryOptions().queryKey,
        })
        void queryClient.invalidateQueries({ queryKey: ['cowatch-titles'] })
      }
    },
  })
  return {
    mutation,
    /** 마지막 실패의 §3.4 문구. 다시 누르면 지운다. */
    errorText: mutation.isError ? describeFailure(mutation.error) : null,
  }
}
