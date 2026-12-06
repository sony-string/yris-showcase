import { useCallback, useState } from 'react'
import { createFileRoute } from '@tanstack/react-router'
import { useQuery } from '@tanstack/react-query'
import { z } from 'zod'
import {
  deleteTierItem,
  tierItemsQueryOptions,
  updateTierItem,
} from '@/api/tier-list'
import { AreaError } from '@/components/AreaError'
import { useConfirm } from '@/components/confirm/use-confirm'
import { TIER_ITEM_STATUSES } from '@/schemas/tier-list'
import type { TierItem } from '@/schemas/tier-list'
import { BUTTON, Banner } from './-cowatch-titles/ui'
import { ItemDialog } from './-tier-list/ItemDialog'
import { ItemTable } from './-tier-list/ItemTable'
import {
  TIER_MESSAGES,
  deleteItemConfirm,
  posterFailedText,
} from './-tier-list/messages'
import { TierListHeader } from './-tier-list/TierListHeader'
import { SearchField, SegmentedFilter } from './-tier-list/ui'
import { useItemOrder } from './-tier-list/use-item-order'
import { useRowCommands } from './-tier-list/use-row-commands'

/** 거르기·검색의 원천은 주소다. 손으로 고친 값은 그 칸만 버린다. */
const itemsSearchSchema = z.object({
  status: z.enum(TIER_ITEM_STATUSES).optional().catch(undefined),
  q: z.string().trim().min(1).max(100).optional().catch(undefined),
})

/**
 * 티어리스트 설정 › 작품(시안 AdminTier, SPEC-FDH-392-admin-web §2 작품 탭).
 *
 * 작품 풀을 전부 받아 화면에서 거른다 — 순서 저장이 DELETED 아닌 작품 전부를 받기 때문이다. 명령은 끝나면
 * 결과와 관계없이 티어리스트 조회를 모두 무효로 하고, 다시 받을 때까지 그 행 단추를 끈다.
 */
export const Route = createFileRoute('/contents/tier-list/')({
  validateSearch: itemsSearchSchema,
  component: TierItemsPage,
})

type StatusFilter = 'ALL' | TierItem['status']

function TierItemsPage() {
  const search = Route.useSearch()
  const navigate = Route.useNavigate()
  const confirm = useConfirm()
  const list = useQuery(tierItemsQueryOptions())
  const commands = useRowCommands()
  const [editing, setEditing] = useState<TierItem | 'new' | null>(null)
  const items = list.data?.items ?? []
  const order = useItemOrder(
    items.map((item) => item.id),
    commands.setNotice,
  )

  const byId = new Map(items.map((item) => [item.id, item]))
  const needle = search.q?.toLowerCase()
  const visibleRows = order.order
    .flatMap((id) => byId.get(id) ?? [])
    .filter(
      (item) =>
        (search.status === undefined || item.status === search.status) &&
        (needle === undefined || item.title.toLowerCase().includes(needle)),
    )
  const visibleIds = visibleRows.map((item) => item.id)
  const counts = list.data?.counts

  const handleQueryChange = useCallback(
    (q: string | undefined) =>
      void navigate({ search: (prev) => ({ ...prev, q }), replace: true }),
    [navigate],
  )

  function handleStatusChange(value: StatusFilter) {
    void navigate({
      search: (prev) => ({
        ...prev,
        status: value === 'ALL' ? undefined : value,
      }),
    })
  }

  async function handleDelete(item: TierItem) {
    if (await confirm(deleteItemConfirm(item.title))) {
      await commands.run(item.id, () => deleteTierItem(item.id))
    }
  }

  return (
    <section className="flex flex-col gap-5">
      <TierListHeader
        description={TIER_MESSAGES.itemsDescription}
        aside={
          <button
            type="button"
            className={BUTTON.dark}
            onClick={() => setEditing('new')}
          >
            <span aria-hidden>+</span>
            {TIER_MESSAGES.addItem}
          </button>
        }
      />

      <div className="flex flex-wrap items-center gap-3">
        <SegmentedFilter<StatusFilter>
          label="상태"
          value={search.status ?? 'ALL'}
          onChange={handleStatusChange}
          options={[
            { value: 'ALL', label: `전체 ${counts?.all ?? ''}`.trim() },
            { value: 'ACTIVE', label: `노출 ${counts?.active ?? ''}`.trim() },
            {
              value: 'ARCHIVED',
              label: `보관 ${counts?.archived ?? ''}`.trim(),
            },
          ]}
        />
        <SearchField
          label="작품 검색"
          placeholder="작품 제목으로 찾기"
          value={search.q}
          onChange={handleQueryChange}
        />
      </div>

      <div className="bg-surface text-primary flex flex-wrap gap-x-6 gap-y-1 rounded-[12px] px-4 py-3 text-[12px] leading-relaxed">
        <p>
          <b>보관</b> — {TIER_MESSAGES.archiveNote}
        </p>
        <p>
          <b>삭제</b> — {TIER_MESSAGES.deleteNote}
        </p>
      </div>

      {commands.notice !== null && (
        <Banner tone="error" title={commands.notice} role="alert" />
      )}

      {list.data === undefined ? (
        list.isError ? (
          <div className="bg-surface rounded-[12px]">
            <AreaError area="작품 풀" onRetry={() => void list.refetch()} />
          </div>
        ) : (
          <p className="text-secondary py-16 text-center text-[13px]">
            {TIER_MESSAGES.loading}
          </p>
        )
      ) : visibleRows.length === 0 ? (
        <p
          role="status"
          className="bg-surface text-secondary rounded-[12px] px-6 py-12 text-center text-[13px]"
        >
          {items.length === 0
            ? TIER_MESSAGES.itemsEmpty
            : TIER_MESSAGES.itemsNoMatch}
        </p>
      ) : (
        <ItemTable
          rows={visibleRows}
          draggingId={order.draggingId}
          isOrderLocked={order.isLocked}
          busyIds={commands.busyIds}
          onDragStart={order.startDrag}
          onDragOverRow={(index) => order.dragOver(visibleIds, index)}
          onDragEnd={order.endDrag}
          onStep={(id, toIndex) => order.step(visibleIds, id, toIndex)}
          onEdit={setEditing}
          onToggleStatus={(item) =>
            void commands.run(item.id, () =>
              updateTierItem(item.id, {
                status: item.status === 'ACTIVE' ? 'ARCHIVED' : 'ACTIVE',
              }),
            )
          }
          onDelete={(item) => void handleDelete(item)}
        />
      )}

      {editing !== null && (
        <ItemDialog
          item={editing === 'new' ? undefined : editing}
          onClose={() => setEditing(null)}
          onPosterFailed={(title) =>
            commands.setNotice(posterFailedText(title))
          }
        />
      )}
    </section>
  )
}
