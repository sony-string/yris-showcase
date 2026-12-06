import { useState } from 'react'
import { Badge, Dialog, DialogHeader } from '@astryxdesign/core'
import {
  DIALOG_SCROLL_BODY_CLASS,
  DIALOG_SCROLL_FRAME_CLASS,
} from '@/components/dialog-scroll-body'
import type { MainBanner } from '@/schemas/main-banners'
import { BUTTON } from '../-cowatch-titles/ui'
import {
  STATUS_BADGES,
  STATUS_LABELS,
  bannerTitle,
  linkText,
} from '../-main-banners/display'

interface AddBannerDialogProps {
  /** 사진 배너만, 배너 목록 순서 그대로 — 1위 방은 부르는 쪽이 걸러 넘긴다. */
  banners: MainBanner[]
  /** 지금(저장 전 포함) 목록에 든 배너 — 흐리게 「추가됨」으로 보이고 고를 수 없다. */
  addedIds: ReadonlySet<number>
  /** 고른 배너 id — 이 창의 줄 순서대로다. 부르는 쪽이 목록 맨 뒤에 붙인다. */
  onAdd: (bannerIds: number[]) => void
  onClose: () => void
}

/**
 * 「배너에서 추가」 (시안 ⑧) — 사진 배너를 여러 개 골라 이벤트 목록 맨 뒤에 붙인다.
 *
 * 고를 수 있는 배너가 먼저, 이미 든 배너가 뒤에 온다. 게시 기간이 끝난 배너도 고를 수 있다 — 카드는 빼기
 * 전까지 남는다(계약 기본값). 붙이는 것은 화면 목록뿐이고 서버에는 「순서 저장」 때 간다.
 */
export function AddBannerDialog({
  banners,
  addedIds,
  onAdd,
  onClose,
}: AddBannerDialogProps) {
  const [picked, setPicked] = useState<number[]>([])
  const shown = [
    ...banners.filter((b) => !addedIds.has(b.id)),
    ...banners.filter((b) => addedIds.has(b.id)),
  ]
  const first = addedIds.size + 1
  const last = addedIds.size + picked.length
  const summary =
    picked.length === 0
      ? '추가할 배너를 골라 주세요'
      : `${picked.length}개 고름 · 목록 맨 뒤(${
          first === last ? `${first}번` : `${first}~${last}번`
        })에 들어가요`

  function toggle(id: number) {
    setPicked((prev) =>
      prev.includes(id) ? prev.filter((p) => p !== id) : [...prev, id],
    )
  }

  const close = (isOpen: boolean) => {
    if (!isOpen) onClose()
  }

  return (
    <Dialog isOpen width={640} padding={6} onOpenChange={close}>
      <DialogHeader title="배너에서 추가" onOpenChange={close} />
      <div className={DIALOG_SCROLL_FRAME_CLASS}>
        <p className="text-secondary text-[13px]">
          사진 배너만 고를 수 있어요. 사진이 없는 「같이보기 1위 방」은 목록에
          나오지 않아요.
        </p>
        <div className={DIALOG_SCROLL_BODY_CLASS}>
          {shown.length === 0 ? (
            <p className="text-secondary py-6 text-center text-[13px]">
              사진 배너가 없어요 — 「메인 배너」에서 먼저 만들어 주세요.
            </p>
          ) : (
            <ul
              aria-label="사진 배너"
              className="border-border flex flex-col overflow-hidden rounded-xl border"
            >
              {shown.map((banner) => {
                const isAdded = addedIds.has(banner.id)
                const isPicked = picked.includes(banner.id)
                const title = bannerTitle(banner)
                return (
                  <li
                    key={banner.id}
                    className="border-border border-b last:border-b-0"
                  >
                    <label
                      className={`flex items-center gap-3.5 px-3.5 py-2.5 ${
                        isAdded
                          ? 'opacity-50'
                          : `hover:bg-muted/60 cursor-pointer ${
                              isPicked ? 'bg-muted/60' : ''
                            }`
                      }`}
                    >
                      <input
                        type="checkbox"
                        aria-label={title}
                        checked={isPicked}
                        disabled={isAdded}
                        onChange={() => toggle(banner.id)}
                        className="accent-accent size-[18px] shrink-0"
                      />
                      {banner.pcImageUrl ? (
                        <img
                          src={banner.pcImageUrl}
                          alt=""
                          className="bg-muted h-10 w-[100px] shrink-0 rounded-md object-cover"
                        />
                      ) : (
                        <span className="bg-muted h-10 w-[100px] shrink-0 rounded-md" />
                      )}
                      <span className="flex min-w-0 flex-1 flex-col gap-0.5">
                        <span className="text-primary truncate text-[14px] font-bold">
                          {title}
                        </span>
                        <span className="text-secondary truncate text-[12px]">
                          {linkText(banner.linkUrl)}
                        </span>
                      </span>
                      <Badge
                        variant={STATUS_BADGES[banner.status]}
                        label={STATUS_LABELS[banner.status]}
                      />
                      {isAdded && (
                        <span className="border-border text-primary shrink-0 rounded-md border px-[7px] py-[3px] text-[12px]">
                          추가됨
                        </span>
                      )}
                    </label>
                  </li>
                )
              })}
            </ul>
          )}
        </div>
        <div className="flex items-center justify-between gap-4">
          <p role="status" className="text-secondary text-[13px]">
            {summary}
          </p>
          <div className="flex gap-2">
            <button type="button" onClick={onClose} className={BUTTON.outline}>
              취소
            </button>
            <button
              type="button"
              disabled={picked.length === 0}
              onClick={() =>
                onAdd(
                  shown.filter((b) => picked.includes(b.id)).map((b) => b.id),
                )
              }
              className={BUTTON.dark}
            >
              추가
            </button>
          </div>
        </div>
      </div>
    </Dialog>
  )
}
