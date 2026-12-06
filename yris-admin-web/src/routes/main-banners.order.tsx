import { useId, useState } from 'react'
import type { DragEvent, KeyboardEvent } from 'react'
import { createFileRoute, useBlocker } from '@tanstack/react-router'
import {
  useMutation,
  useQueries,
  useQuery,
  useQueryClient,
} from '@tanstack/react-query'
import { Badge, Dialog, Switch, Tab, TabList } from '@astryxdesign/core'
import {
  bannerSlotQueryOptions,
  bannerSpotlightQueryOptions,
  mainBannerListQueryOptions,
  saveBannerSlot,
  saveBannerSpotlight,
  topRoomQueryOptions,
} from '@/api/main-banners'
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
import type { MainBanner } from '@/schemas/main-banners'
import { BUTTON } from './-cowatch-titles/ui'
import { MainBannerTabs } from './-main-banners/MainBannerTabs'
import { SlotPreview } from './-main-banners/SlotPreview'
import { useSlotWarning } from './-main-banners/SlotWarningDialog'
import {
  NO_ROOM_NOTICE,
  SLOTS,
  STATUS_BADGES,
  STATUS_LABELS,
  bannerTitle,
  contentOfBanner,
  imageUrlOf,
  periodText,
  scheduleText,
  slotWarnings,
  textMissingNotice,
} from './-main-banners/display'
import type { Slot } from './-main-banners/display'

export const Route = createFileRoute('/main-banners/order')({
  component: BannerOrderPage,
})

const SPOTLIGHT_LABEL = '배너 대신 같이보기 인기 방 1~5위로'

const LEAVE = {
  title: '저장 안 한 변경이 있어요',
  description: '지금 칸에서 바꾼 순서가 사라져요. 그래도 옮길까요?',
  confirmLabel: '버리고 옮기기',
  cancelLabel: '계속 고치기',
}

const sameIds = (a: number[], b: number[]) =>
  a.length === b.length && a.every((id, i) => id === b[i])

/**
 * 순서 설정 (SPEC-FDH-391 §5 순서 설정 · US-5 · US-6).
 *
 * 칸 하나의 순서를 화면에서만 고치다가 「순서 저장」에서 한 번에 보낸다(칸 통째 교체). 저장 전 변경이 있으면
 * 다른 칸 탭으로 옮기거나 화면을 떠날 때 확인을 받는다(케이스 22). 스위치는 바꾸는 즉시 보낸다.
 */
function BannerOrderPage() {
  const queryClient = useQueryClient()
  const confirm = useConfirm()
  const [slot, setSlot] = useState<Slot>(SLOTS[0])
  const [draft, setDraft] = useState<number[] | null>(null)
  const [selectedId, setSelectedId] = useState<number | null>(null)
  const [isPicking, setIsPicking] = useState(false)
  const slotWarning = useSlotWarning()
  const [draggingId, setDraggingId] = useState<number | null>(null)

  const slotQueries = useQueries({
    queries: SLOTS.map((s) => bannerSlotQueryOptions(s)),
  })
  const slotIndex = SLOTS.indexOf(slot)
  const current = slotQueries[slotIndex]
  const list = useQuery(mainBannerListQueryOptions())
  const room = useQuery(topRoomQueryOptions())

  const serverIds = current.data?.map((row) => row.banner.id) ?? []
  const ids = draft ?? serverIds
  const isDirty = draft !== null && !sameIds(draft, serverIds)
  const spotlight = useQuery(bannerSpotlightQueryOptions())

  const byId = new Map<number, MainBanner>()
  for (const banner of list.data ?? []) byId.set(banner.id, banner)
  for (const row of current.data ?? []) byId.set(row.banner.id, row.banner)
  const items = ids.flatMap((id) => {
    const banner = byId.get(id)
    return banner ? [banner] : []
  })

  useBlocker({
    shouldBlockFn: async () => {
      if (!isDirty) return false
      return !(await confirm(LEAVE))
    },
    enableBeforeUnload: isDirty,
  })

  const save = useMutation({
    mutationFn: (bannerIds: number[]) => saveBannerSlot(slot, bannerIds),
    onSuccess: (saved) => {
      queryClient.setQueryData(bannerSlotQueryOptions(slot).queryKey, saved)
      setDraft(null)
      // 목록 행이 칸 순서를 보인다.
      void queryClient.invalidateQueries({
        queryKey: mainBannerListQueryOptions().queryKey,
      })
    },
  })

  async function pickSlot(next: Slot) {
    if (next === slot) return
    if (isDirty && !(await confirm(LEAVE))) return
    setDraft(null)
    setSelectedId(null)
    save.reset()
    setSlot(next)
  }

  const change = (next: number[]) => setDraft(next)

  function step(id: number, direction: 'up' | 'down') {
    const index = ids.indexOf(id)
    change(
      moveIntoPublished(ids, id, direction === 'up' ? index - 1 : index + 1),
    )
  }

  const candidates = (list.data ?? []).filter(
    (b) => b.status !== 'ENDED' && !ids.includes(b.id),
  )

  return (
    <div className="flex flex-col gap-[18px]">
      <MainBannerTabs actions={<SpotlightSwitch />} />

      <div className="border-border bg-surface flex flex-col gap-4 rounded-xl border px-5 pb-5">
        <TabList
          aria-label="칸"
          value={slot.id}
          onChange={(id) => {
            const next = SLOTS.find((s) => s.id === id)
            if (next) void pickSlot(next)
          }}
          hasDivider
        >
          {SLOTS.map((s, i) => (
            <Tab
              key={s.id}
              value={s.id}
              label={s.label}
              endContent={
                <span className="text-secondary text-[12px]">
                  {s === slot
                    ? ids.length
                    : (slotQueries[i].data?.length ?? '')}
                </span>
              }
            />
          ))}
        </TabList>

        <div className="flex items-start gap-6">
          <div className="flex w-[440px] shrink-0 flex-col gap-2">
            {current.isError ? (
              <AreaError
                area="칸 순서"
                onRetry={() => void current.refetch()}
              />
            ) : current.isPending ? (
              <p className="text-secondary py-6 text-[13px]">불러오는 중…</p>
            ) : (
              <ol
                aria-label={`${slot.label} 순서`}
                className="flex flex-col gap-2"
              >
                {items.length === 0 && (
                  <li className="text-secondary py-6 text-center text-[13px]">
                    이 칸에 든 배너가 없어요
                  </li>
                )}
                {items.map((banner, index) => (
                  <OrderRow
                    key={banner.id}
                    banner={banner}
                    title={bannerTitle(banner, slot.lang)}
                    notice={textMissingNotice(banner, slot.lang)}
                    order={index + 1}
                    sub={
                      banner.kind === 'COWATCH_TOP'
                        ? room.data
                          ? `지금: ${room.data.title} · ${room.data.viewerCount}명`
                          : NO_ROOM_NOTICE
                        : scheduleText(banner)
                    }
                    imageUrl={
                      banner.kind === 'COWATCH_TOP'
                        ? (room.data?.anime.bannerAssetUrl ??
                          room.data?.anime.coverAssetUrl ??
                          null)
                        : imageUrlOf(banner, slot.device)
                    }
                    isSelected={banner.id === selectedId}
                    isDragging={banner.id === draggingId}
                    onSelect={() => setSelectedId(banner.id)}
                    onStep={(direction) => step(banner.id, direction)}
                    onRemove={() =>
                      change(ids.filter((id) => id !== banner.id))
                    }
                    onDragStart={() => setDraggingId(banner.id)}
                    onDragEnd={() => setDraggingId(null)}
                    onDragOverRow={() => {
                      if (draggingId === null || draggingId === banner.id)
                        return
                      change(moveIntoPublished(ids, draggingId, index))
                    }}
                  />
                ))}
              </ol>
            )}

            <div className="mt-2 flex items-center justify-between">
              <button
                type="button"
                onClick={() => setIsPicking(true)}
                className="border-border-strong bg-surface text-primary h-[38px] rounded-lg border border-dashed px-3.5 text-[13px]"
              >
                + 배너 넣기
              </button>
              <div className="flex items-center gap-2.5">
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
                  onClick={() => save.mutate(ids)}
                  className={BUTTON.dark}
                >
                  {save.isPending ? '저장 중…' : '순서 저장'}
                </button>
              </div>
            </div>
          </div>

          <SlotPreview
            slot={slot}
            items={items}
            selectedId={selectedId}
            isSpotlightOn={spotlight.data?.enabled ?? false}
          />
        </div>
      </div>

      {isPicking && (
        <BannerPicker
          slot={slot}
          candidates={candidates}
          onPick={async (id) => {
            setIsPicking(false)
            const banner = candidates.find((b) => b.id === id)
            const ok =
              banner === undefined ||
              (await slotWarning.ask(
                slotWarnings(banner, contentOfBanner(banner), [slot]),
                periodText(banner),
                '넣기',
              ))
            if (ok) change([...ids, id])
          }}
          onClose={() => setIsPicking(false)}
        />
      )}
      {slotWarning.dialog}
    </div>
  )
}

/** 같이보기 섹션 스위치(SD-5) — 바꾸면 즉시 보낸다. 실패하면 캐시가 그대로라 이전 값으로 돌아온다. */
function SpotlightSwitch() {
  const queryClient = useQueryClient()
  const options = bannerSpotlightQueryOptions()
  const setting = useQuery(options)
  const save = useMutation({
    mutationFn: saveBannerSpotlight,
    onSuccess: (saved) => queryClient.setQueryData(options.queryKey, saved),
    onError: () =>
      void queryClient.invalidateQueries({ queryKey: options.queryKey }),
  })
  const enabled = save.isPending
    ? save.variables
    : (setting.data?.enabled ?? false)

  return (
    <div className="border-border bg-surface flex flex-col gap-1 rounded-xl border px-4 py-3">
      <Switch
        label={SPOTLIGHT_LABEL}
        description="켜면 캐러셀의 장이 같이보기 인기순 1~5위 방으로 바뀌어요 · 공개방이 없으면 배너 · 네 칸 공통 · 바로 반영"
        value={enabled}
        isDisabled={setting.data === undefined || save.isPending}
        onChange={(next) => save.mutate(next)}
      />
      {save.isError && (
        <p role="alert" className="text-error text-[12px]">
          스위치를 바꾸지 못했어요. 다시 시도해 주세요.
        </p>
      )}
    </div>
  )
}

function OrderRow({
  banner,
  title,
  notice,
  order,
  sub,
  imageUrl,
  isSelected,
  isDragging,
  onSelect,
  onStep,
  onRemove,
  onDragStart,
  onDragEnd,
  onDragOverRow,
}: {
  banner: MainBanner
  title: string
  /** 그 칸 언어 문구가 없다는 안내 — 사진만 나간다. */
  notice: string | null
  order: number
  sub: string
  imageUrl: string | null
  isSelected: boolean
  isDragging: boolean
  onSelect: () => void
  onStep: (direction: 'up' | 'down') => void
  onRemove: () => void
  onDragStart: () => void
  onDragEnd: () => void
  onDragOverRow: () => void
}) {
  const isScheduled = banner.status === 'SCHEDULED'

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
      className={`flex items-center gap-2.5 rounded-lg px-2.5 py-2 ${
        isDragging
          ? `border ${DRAGGING_ROW_CLASS}`
          : isSelected
            ? 'border-accent bg-surface border-[1.5px]'
            : 'border-border bg-surface border'
      }`}
    >
      <button
        type="button"
        draggable
        aria-label={`${title} 순서 이동`}
        title={DRAG_HANDLE_TITLE}
        onKeyDown={handleKeyDown}
        className={DRAG_HANDLE_CLASS}
      >
        ⠿
      </button>
      <span className="text-secondary w-4 text-center text-[13px]">
        {order}
      </span>
      <button
        type="button"
        aria-label={`${title} 미리보기`}
        aria-pressed={isSelected}
        onClick={onSelect}
        className={`flex min-w-0 flex-1 items-center gap-3 text-left ${
          isScheduled ? 'opacity-50' : ''
        }`}
      >
        {imageUrl ? (
          <img
            src={imageUrl}
            alt=""
            className="bg-muted h-8 w-20 shrink-0 rounded-[5px] object-cover"
          />
        ) : (
          <span className="bg-muted h-8 w-20 shrink-0 rounded-[5px]" />
        )}
        <span className="flex min-w-0 flex-col gap-0.5">
          <span className="text-primary flex items-center gap-1.5 text-[14px] font-bold">
            <span className="truncate">{title}</span>
            {banner.kind === 'COWATCH_TOP' && (
              <Badge variant="blue" label="자동" />
            )}
            {isScheduled && (
              <Badge
                variant={STATUS_BADGES.SCHEDULED}
                label={STATUS_LABELS.SCHEDULED}
              />
            )}
          </span>
          <span className="text-secondary truncate text-[12px]">{sub}</span>
          {notice && (
            <span className="text-flag-text truncate text-[12px]">
              {notice}
            </span>
          )}
        </span>
      </button>
      <button
        type="button"
        aria-label={`${title} 빼기`}
        onClick={onRemove}
        className="text-secondary px-1.5 py-1 text-[12px]"
      >
        빼기
      </button>
    </li>
  )
}

/** 「+ 배너 넣기」 — 이 칸에 없는 게시 중·시작 예정 배너(1위 방 포함)를 고른다. 넣으면 맨 뒤다. */
function BannerPicker({
  slot,
  candidates,
  onPick,
  onClose,
}: {
  slot: Slot
  candidates: MainBanner[]
  onPick: (id: number) => void
  onClose: () => void
}) {
  const headingId = useId()
  return (
    <Dialog
      isOpen
      width={480}
      padding={6}
      aria-labelledby={headingId}
      onOpenChange={(isOpen) => {
        if (!isOpen) onClose()
      }}
    >
      <div className="flex flex-col gap-3">
        <h2 id={headingId} className="text-primary text-[16px] font-bold">
          {slot.label}에 배너 넣기
        </h2>
        {candidates.length === 0 ? (
          <p className="text-secondary text-[13px]">
            넣을 수 있는 배너가 없어요 — 게시 중·시작 예정 배너가 모두 이 칸에
            들어 있어요.
          </p>
        ) : (
          <ul className="flex flex-col gap-1.5">
            {candidates.map((banner) => (
              <li key={banner.id}>
                <button
                  type="button"
                  onClick={() => onPick(banner.id)}
                  className="border-border hover:bg-muted/60 flex w-full items-center gap-3 rounded-lg border px-3 py-2 text-left"
                >
                  <span className="text-primary min-w-0 flex-1 truncate text-[14px] font-bold">
                    {bannerTitle(banner, slot.lang)}
                  </span>
                  <Badge
                    variant={STATUS_BADGES[banner.status]}
                    label={STATUS_LABELS[banner.status]}
                  />
                </button>
              </li>
            ))}
          </ul>
        )}
        <div className="flex justify-end">
          <button type="button" onClick={onClose} className={BUTTON.outline}>
            닫기
          </button>
        </div>
      </div>
    </Dialog>
  )
}
