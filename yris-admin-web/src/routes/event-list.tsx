import { useState } from 'react'
import type { DragEvent, KeyboardEvent } from 'react'
import { createFileRoute, useBlocker } from '@tanstack/react-router'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Badge, Switch } from '@astryxdesign/core'
import { eventListQueryOptions, saveEventList } from '@/api/event-list'
import { mainBannerListQueryOptions } from '@/api/main-banners'
import { AreaError } from '@/components/AreaError'
import { useConfirm } from '@/components/confirm/use-confirm'
import { moveIntoPublished } from '@/components/curation/pending-composition'
import {
  DRAGGING_ROW_CLASS,
  DRAG_HANDLE_CLASS,
  DRAG_HANDLE_TITLE,
  endRowDrag,
  startRowDrag,
} from '@/components/curation/row-drag'
import type { EventListEntry } from '@/schemas/event-list'
import type { MainBanner } from '@/schemas/main-banners'
import { BUTTON } from './-cowatch-titles/ui'
import { AddBannerDialog } from './-event-list/AddBannerDialog'
import {
  STATUS_BADGES,
  STATUS_LABELS,
  bannerTitle,
  linkText,
} from './-main-banners/display'

export const Route = createFileRoute('/event-list')({
  component: EventListPage,
})

const LEAVE = {
  title: '저장 안 한 변경이 있어요',
  description: '지금 바꾼 순서·NEW·빼기·추가가 사라져요. 그래도 옮길까요?',
  confirmLabel: '버리고 옮기기',
  cancelLabel: '계속 고치기',
}

const GRID =
  'grid grid-cols-[28px_24px_minmax(0,1fr)_120px_120px_48px] items-center gap-3 px-5'

const sameEntries = (a: EventListEntry[], b: EventListEntry[]) =>
  a.length === b.length &&
  a.every(
    (entry, i) =>
      entry.bannerId === b[i]?.bannerId && entry.isNew === b[i]?.isNew,
  )

/**
 * 편성 › 이벤트 목록 (#179 · 시안 ⑦ 5601:373 · ⑧ 5603:505).
 *
 * 메인 배너의 사진 배너를 골라 사용자 웹 `/event` 목록 카드로 올린다. 순서·NEW·빼기·추가는 화면에서만 고치다가
 * 「순서 저장」에서 `PUT /v1/event-list` 한 번으로 목록을 통째 바꾼다. 저장 전 변경이 있으면 화면을 떠날 때
 * 확인을 받는다(메인 배너 순서 설정과 같은 방식).
 *
 * 이벤트 목록 API는 배너 내용을 싣지 않는다 — 사진·제목·상태·링크는 메인 배너 목록과 `bannerId`로 합친다.
 * 배너 목록에 없는 id(그새 지워진 배너)나 사진 배너가 아닌 id는 조용히 건너뛰고 저장 본문에도 싣지 않는다.
 */
function EventListPage() {
  const queryClient = useQueryClient()
  const confirm = useConfirm()
  const list = useQuery(eventListQueryOptions())
  const banners = useQuery(mainBannerListQueryOptions())
  const [draft, setDraft] = useState<EventListEntry[] | null>(null)
  const [draggingId, setDraggingId] = useState<number | null>(null)
  const [isAdding, setIsAdding] = useState(false)

  const imageBanners = new Map<number, MainBanner>()
  for (const banner of banners.data ?? []) {
    if (banner.kind === 'IMAGE') imageBanners.set(banner.id, banner)
  }
  const known = (entries: EventListEntry[]) =>
    entries.filter((entry) => imageBanners.has(entry.bannerId))

  const saved = known(
    [...(list.data ?? [])]
      .sort((a, b) => a.position - b.position)
      .map(({ bannerId, isNew }) => ({ bannerId, isNew })),
  )
  const entries = draft === null ? saved : known(draft)
  const isDirty = draft !== null && !sameEntries(entries, saved)
  const isReady = list.data !== undefined && banners.data !== undefined
  const newCount = entries.filter((entry) => entry.isNew).length

  useBlocker({
    shouldBlockFn: async () => {
      if (!isDirty) return false
      return !(await confirm(LEAVE))
    },
    enableBeforeUnload: isDirty,
  })

  const save = useMutation({
    mutationFn: saveEventList,
    onSuccess: (result) => {
      queryClient.setQueryData(eventListQueryOptions().queryKey, result)
      setDraft(null)
    },
    // 400은 대개 그새 지워진 배너다 — 배너 목록을 다시 받아 그 줄을 걸러 낸다. 고친 내용은 그대로 둔다.
    onError: () =>
      void queryClient.invalidateQueries({
        queryKey: mainBannerListQueryOptions().queryKey,
      }),
  })

  const ids = entries.map((entry) => entry.bannerId)

  /** 순서만 바꾼다 — NEW는 줄을 따라간다. */
  function reorder(nextIds: number[]) {
    const byId = new Map(entries.map((entry) => [entry.bannerId, entry]))
    setDraft(
      nextIds.flatMap((id) => {
        const entry = byId.get(id)
        return entry ? [entry] : []
      }),
    )
  }

  function step(id: number, direction: 'up' | 'down') {
    const index = ids.indexOf(id)
    reorder(
      moveIntoPublished(ids, id, direction === 'up' ? index - 1 : index + 1),
    )
  }

  return (
    <div className="flex flex-col gap-5">
      <div className="flex items-start justify-between gap-6">
        <div className="flex flex-col gap-1">
          <h1 className="text-primary text-[26px] font-bold">이벤트 목록</h1>
          <p className="text-secondary text-[13px]">
            메인 배너를 골라 사용자 웹 /event 목록에 올려요. 줄을 끌어 순서를
            바꾸고 「순서 저장」을 눌러야 반영돼요.
          </p>
        </div>
        <button
          type="button"
          disabled={!isReady}
          onClick={() => setIsAdding(true)}
          className={BUTTON.dark}
        >
          + 배너에서 추가
        </button>
      </div>

      <p className="border-border bg-surface text-primary flex items-center gap-2.5 rounded-xl border px-4 py-3 text-[13px]">
        <Badge variant="purple" label="N" />
        <span>
          NEW를 켠 카드가 하나라도 있으면 사용자 웹 헤더 「이벤트」 칸에 N이
          붙어요.
          {isReady &&
            ` 지금 ${newCount}장 켜짐 · 사용자 웹에 ${entries.length}장 보여요.`}
        </span>
      </p>

      <div className="border-border bg-surface overflow-hidden rounded-xl border">
        <div
          className={`${GRID} border-border text-secondary border-b py-3 text-[12px]`}
        >
          <span />
          <span>순서</span>
          <span>배너</span>
          <span>배너 상태</span>
          <span>NEW</span>
          <span />
        </div>
        {list.isError || banners.isError ? (
          <AreaError
            area="이벤트 목록"
            onRetry={() => {
              if (list.isError) void list.refetch()
              if (banners.isError) void banners.refetch()
            }}
          />
        ) : !isReady ? (
          <p className="text-secondary px-5 py-10 text-center text-[13px]">
            불러오는 중…
          </p>
        ) : (
          <ol aria-label="이벤트 목록 순서">
            {entries.length === 0 && (
              <li className="text-secondary px-5 py-10 text-center text-[13px]">
                이벤트 목록에 든 배너가 없어요 — 「배너에서 추가」로 사진 배너를
                골라 넣어요.
              </li>
            )}
            {entries.map((entry, index) => {
              const banner = imageBanners.get(entry.bannerId)
              if (!banner) return null
              return (
                <EventRow
                  key={entry.bannerId}
                  banner={banner}
                  isNew={entry.isNew}
                  order={index + 1}
                  isDragging={entry.bannerId === draggingId}
                  onStep={(direction) => step(entry.bannerId, direction)}
                  onToggleNew={(isNew) =>
                    setDraft(
                      entries.map((e) =>
                        e.bannerId === entry.bannerId ? { ...e, isNew } : e,
                      ),
                    )
                  }
                  onRemove={() =>
                    setDraft(
                      entries.filter((e) => e.bannerId !== entry.bannerId),
                    )
                  }
                  onDragStart={() => setDraggingId(entry.bannerId)}
                  onDragEnd={() => setDraggingId(null)}
                  onDragOverRow={() => {
                    if (draggingId === null || draggingId === entry.bannerId)
                      return
                    reorder(moveIntoPublished(ids, draggingId, index))
                  }}
                />
              )
            })}
          </ol>
        )}
      </div>

      <div className="flex items-center justify-between gap-4">
        <p className="text-secondary text-[12px]">
          줄 왼쪽 손잡이를 끌어 순서를 바꿔요. 사용자 웹 목록도 이 순서
          그대로예요.
        </p>
        <div className="flex shrink-0 items-center gap-2.5">
          {isDirty && (
            <span role="status" className="text-flag-text text-[12px]">
              저장 안 한 변경 있음
            </span>
          )}
          {save.isError && (
            <span role="alert" className="text-error text-[12px]">
              저장하지 못했어요
            </span>
          )}
          <button
            type="button"
            disabled={!isDirty || save.isPending}
            onClick={() => save.mutate(entries)}
            className={BUTTON.dark}
          >
            {save.isPending ? '저장 중…' : '순서 저장'}
          </button>
        </div>
      </div>

      {isAdding && (
        <AddBannerDialog
          banners={[...imageBanners.values()]}
          addedIds={new Set(ids)}
          onAdd={(bannerIds) => {
            setIsAdding(false)
            setDraft([
              ...entries,
              ...bannerIds.map((bannerId) => ({ bannerId, isNew: false })),
            ])
          }}
          onClose={() => setIsAdding(false)}
        />
      )}
    </div>
  )
}

function EventRow({
  banner,
  isNew,
  order,
  isDragging,
  onStep,
  onToggleNew,
  onRemove,
  onDragStart,
  onDragEnd,
  onDragOverRow,
}: {
  banner: MainBanner
  isNew: boolean
  order: number
  isDragging: boolean
  onStep: (direction: 'up' | 'down') => void
  onToggleNew: (isNew: boolean) => void
  onRemove: () => void
  onDragStart: () => void
  onDragEnd: () => void
  onDragOverRow: () => void
}) {
  const title = bannerTitle(banner)

  function handleKeyDown(event: KeyboardEvent<HTMLButtonElement>) {
    if (event.key !== 'ArrowUp' && event.key !== 'ArrowDown') return
    event.preventDefault()
    onStep(event.key === 'ArrowUp' ? 'up' : 'down')
  }

  return (
    <li
      draggable
      onDragStart={(event: DragEvent<HTMLLIElement>) => {
        onDragStart()
        startRowDrag(event, banner.id)
      }}
      onDragEnd={() => {
        endRowDrag()
        onDragEnd()
      }}
      onDragOver={(event) => {
        event.preventDefault()
        onDragOverRow()
      }}
      onDrop={(event) => event.preventDefault()}
      className={`${GRID} py-3.5 ${
        isDragging
          ? `border ${DRAGGING_ROW_CLASS}`
          : 'border-border border-b last:border-b-0'
      }`}
    >
      <button
        type="button"
        draggable
        aria-label={`${title} 순서 이동`}
        title={DRAG_HANDLE_TITLE}
        onKeyDown={handleKeyDown}
        className={`${DRAG_HANDLE_CLASS} justify-self-start`}
      >
        ⠿
      </button>
      <span className="text-secondary text-[13px]">{order}</span>
      <span className="flex min-w-0 items-center gap-3.5">
        {banner.pcImageUrl ? (
          <img
            src={banner.pcImageUrl}
            alt=""
            className="bg-muted h-11 w-[110px] shrink-0 rounded-md object-cover"
          />
        ) : (
          <span className="bg-muted h-11 w-[110px] shrink-0 rounded-md" />
        )}
        <span className="flex min-w-0 flex-col gap-[3px]">
          <span className="text-primary truncate text-[15px] font-bold">
            {title}
          </span>
          <span className="text-secondary truncate text-[12px]">
            {linkText(banner.linkUrl)}
          </span>
        </span>
      </span>
      <span>
        <Badge
          variant={STATUS_BADGES[banner.status]}
          label={STATUS_LABELS[banner.status]}
        />
      </span>
      <span>
        <Switch
          label={`${title} NEW`}
          isLabelHidden
          value={isNew}
          onChange={onToggleNew}
        />
      </span>
      <button
        type="button"
        aria-label={`${title} 빼기`}
        onClick={onRemove}
        className="text-secondary justify-self-end px-1.5 py-1 text-[12px]"
      >
        빼기
      </button>
    </li>
  )
}
