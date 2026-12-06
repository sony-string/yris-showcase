import { useCallback, useMemo, useState } from 'react'
import { createFileRoute } from '@tanstack/react-router'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { adminSessionQueryOptions } from '@/api/auth'
import {
  factFieldRulesQueryOptions,
  factListQueryKey,
  factListQueryOptions,
  rebuildPendingQueryOptions,
} from '@/api/fact-list'
import { FactActionDialogs } from './-fact-list/FactActionDialogs'
import { FactApplyBar } from './-fact-list/FactApplyBar'
import type { FactAction } from './-fact-list/FactCard'
import { FactFilterBar } from './-fact-list/FactFilterBar'
import { FactListBody } from './-fact-list/FactListBody'
import { FactListHeader, FactRulesBanner } from './-fact-list/FactListHeader'
import { indexFieldRules } from './-fact-list/field-rows'
import { factSearchSchema } from './-fact-list/search-schema'
import type { FactSearch } from './-fact-list/search-schema'
import { useFactSubjectRefresh } from './-fact-list/use-fact-subject-refresh'

/**
 * 원천 사실 목록 — 작품 워크스페이스의 「사실 목록」 탭. 블록 뷰의 「이 카드의 사실 보기」가 대상을 걸러 이리 온다.
 *
 * 로더는 첫 쪽과 필드 규칙을 미리 받되 실패를 삼킨다 — 로더가 거절하면 라우터 오류 화면이 탭
 * 전체를 덮어, 한 영역의 실패가 다른 영역까지 지운다. 영역마다 자기 조회로 상태를 그린다.
 */
export const Route = createFileRoute('/anime/$animeId/facts')({
  validateSearch: factSearchSchema,
  loaderDeps: ({ search }) => search,
  loader: async ({ context, params, deps }) => {
    const animeId = Number(params.animeId)
    await Promise.all([
      context.queryClient
        .ensureInfiniteQueryData(factListQueryOptions(animeId, deps))
        .catch(() => undefined),
      context.queryClient
        .ensureQueryData(factFieldRulesQueryOptions())
        .catch(() => undefined),
    ])
  },
  component: FactListPage,
})

function FactListPage() {
  const animeId = Number(Route.useParams().animeId)
  const search = Route.useSearch()
  const navigate = Route.useNavigate()
  const queryClient = useQueryClient()
  const rules = useQuery(factFieldRulesQueryOptions())
  const accountId = useQuery(adminSessionQueryOptions).data?.accountId ?? null
  const refreshSubject = useFactSubjectRefresh(animeId, search)
  const [action, setAction] = useState<FactAction | null>(null)
  const [notice, setNotice] = useState<string | null>(null)

  const index = useMemo(() => indexFieldRules(rules.data), [rules.data])
  const handleAction = useCallback(
    (next: FactAction) => {
      if (next.kind === 'refresh') {
        void refreshSubject(next.subject)
        return
      }
      setNotice(null)
      setAction(next)
    },
    [refreshSubject],
  )

  function handleFilterChange(next: Partial<FactSearch>) {
    void navigate({ search: (prev) => ({ ...prev, ...next }), replace: true })
  }

  function handleRefreshAll() {
    // 목록은 무효화가 아니라 초기화한다 — 무효화는 받아 둔 쪽을 전부 차례로 다시 받지만, 초기화는 첫 쪽만
    // 새로 받고 나머지는 「대상 더 불러오기」로 다시 이어 받는다.
    void queryClient.resetQueries({ queryKey: factListQueryKey(animeId) })
    for (const queryKey of [
      rebuildPendingQueryOptions(animeId).queryKey,
      ['views', String(animeId)],
      ['view'],
    ]) {
      void queryClient.invalidateQueries({ queryKey })
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <FactListHeader animeId={animeId} search={search} />
      <FactApplyBar
        animeId={animeId}
        search={search}
        onRefresh={handleRefreshAll}
      />
      <FactFilterBar
        animeId={animeId}
        search={search}
        rules={rules.data}
        onChange={handleFilterChange}
      />
      {rules.isError && (
        <FactRulesBanner
          onRetry={() => {
            void rules.refetch()
          }}
        />
      )}
      {notice && (
        <p role="status" className="text-primary text-[13px]">
          {notice}
        </p>
      )}
      <FactListBody
        search={search}
        animeId={animeId}
        index={index}
        isRulesUnavailable={!rules.data}
        accountId={accountId}
        onAction={handleAction}
      />
      <FactActionDialogs
        animeId={animeId}
        search={search}
        action={action}
        index={index}
        accountId={accountId}
        onClose={() => setAction(null)}
        onNotice={setNotice}
      />
    </div>
  )
}
