import { useQuery } from '@tanstack/react-query'
import { Button } from '@astryxdesign/core'
import { reviewViewsQueryOptions } from '@/api/review'
import { AreaError } from '@/components/AreaError'
import { useEpisodeDisplayLabel } from '@/lib/use-episode-display-label'
import { AxisBar } from './AxisBar'
import { BlockTabStrip } from './BlockTabStrip'
import { ViewWorkspace } from './ViewWorkspace'
import { orderBlockTypes } from './block-types'
import { REVIEW_MESSAGES } from './messages'
import type { ReviewSearch } from './search-schema'
import { DEFAULT_LANG } from './search-schema'
import { useShortcutToggle } from './use-review-shortcuts'

interface ReviewWorkbenchProps {
  animeId: string
  search: ReviewSearch
  onSearchChange: (next: ReviewSearch) => void
}

/**
 * 검수 작업대 — 축 바·탭 스트립·선택된 뷰의 작업 영역.
 *
 * 축과 선택은 주소가 들고 있고(딥링크 왕복), 회차를 옮기면 언어를 유지한 채 그 경계의 첫
 * 블록에 착지한다. 주소가 가리키는 뷰가 없으면 목록은 그대로 서고 선택만 비운다 — 미검수만
 * 보기가 켜져 있으면 조작으로 빠진 것일 수 있으므로 필터를 끄는 길을 함께 준다.
 */
export function ReviewWorkbench({
  animeId,
  search,
  onSearchChange,
}: ReviewWorkbenchProps) {
  const { areEnabled, changeEnabled } = useShortcutToggle()
  const lang = search.lang ?? DEFAULT_LANG
  const unreviewedOnly = search.unreviewedOnly ?? false
  const displayLabelOf = useEpisodeDisplayLabel(animeId)
  const viewsQuery = useQuery(
    reviewViewsQueryOptions(animeId, {
      boundary: search.boundary,
      lang,
      unreviewedOnly,
    }),
  )

  if (viewsQuery.isPending) {
    return (
      <p className="text-secondary text-[13px]">{REVIEW_MESSAGES.loading}</p>
    )
  }

  if (viewsQuery.isError) {
    return (
      <AreaError
        area="블록 목록"
        onRetry={() => {
          void viewsQuery.refetch()
        }}
      />
    )
  }

  const { maxBoundary, items } = viewsQuery.data
  const boundary = search.boundary ?? maxBoundary ?? 1
  const orderedBlockTypes = orderBlockTypes(items.map((item) => item.blockType))
  const selected =
    search.block === undefined
      ? items.find((item) => item.blockType === orderedBlockTypes[0])
      : items.find((item) => item.blockType === search.block)
  const isDeepLinkMiss = search.block !== undefined && selected === undefined
  const batchTargets = items.filter((item) => item.isBatchApprovable)

  function moveBlock(step: number) {
    if (!selected) return
    const index = orderedBlockTypes.indexOf(selected.blockType)
    const next = orderedBlockTypes[index + step]
    if (next) onSearchChange({ ...search, block: next })
  }

  return (
    <div className="flex flex-col gap-4">
      <h1 className="sr-only">블록 뷰 검수 작업대</h1>

      {maxBoundary === null ? (
        <p className="text-secondary text-[13px]">
          {REVIEW_MESSAGES.emptyViews}
        </p>
      ) : (
        <>
          <AxisBar
            boundary={boundary}
            lang={lang}
            unreviewedOnly={unreviewedOnly}
            maxBoundary={maxBoundary}
            labelOf={displayLabelOf}
            areShortcutsEnabled={areEnabled}
            // 회차를 옮기면 블록 선택을 비운다 — 그 경계의 첫 블록에 착지한다.
            onBoundaryChange={(next) =>
              onSearchChange({ ...search, boundary: next, block: undefined })
            }
            onLangChange={(next) => onSearchChange({ ...search, lang: next })}
            onUnreviewedOnlyChange={(next) =>
              onSearchChange({ ...search, unreviewedOnly: next })
            }
            onShortcutsChange={changeEnabled}
          />

          <BlockTabStrip
            items={items}
            selectedBlockType={selected?.blockType ?? null}
            onSelect={(blockType) =>
              onSearchChange({ ...search, block: blockType })
            }
          />

          {isDeepLinkMiss && unreviewedOnly && (
            // 승인·대표 지정으로 상태가 올라간 뷰는 미검수 목록에서 빠진다 — 주소 오류가 아니라
            // 필터에 걸린 것이므로 그 자리에서 필터를 끌 길을 준다.
            <p className="text-secondary flex flex-wrap items-center gap-2 text-[13px]">
              <span>{REVIEW_MESSAGES.unreviewedFilterMiss}</span>
              <Button
                variant="secondary"
                size="sm"
                label={REVIEW_MESSAGES.unreviewedFilterOff}
                onClick={() =>
                  onSearchChange({ ...search, unreviewedOnly: false })
                }
              />
            </p>
          )}
          {isDeepLinkMiss && !unreviewedOnly && (
            <p className="text-secondary text-[13px]">
              {REVIEW_MESSAGES.deepLinkMiss}
            </p>
          )}

          {selected && (
            <ViewWorkspace
              // 뷰를 옮기면 확인 체크·열린 폼이 따라오지 않게 새로 세운다.
              key={selected.viewKey}
              animeId={animeId}
              viewKey={selected.viewKey}
              blockType={selected.blockType}
              boundary={boundary}
              boundaryLabel={displayLabelOf(boundary)}
              lang={lang}
              batchTargets={batchTargets}
              areShortcutsEnabled={areEnabled}
              onPrevBlock={() => moveBlock(-1)}
              onNextBlock={() => moveBlock(1)}
            />
          )}
        </>
      )}
    </div>
  )
}
