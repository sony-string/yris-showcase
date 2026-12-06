import { useRef, useState } from 'react'
import type { ChangeEvent } from 'react'
import { useConfirm } from '@/components/confirm/use-confirm'
import { POSTER_ACCEPT, POSTER_LABELS } from './display'
import { COWATCH_MESSAGES } from './messages'
import type { PosterKind } from '@/components/poster/poster-export'
import { PosterCropDialog } from '@/components/poster/PosterCropDialog'
import { TmdbBackdropDialog } from './TmdbBackdropDialog'
import { BUTTON } from './ui'
import { usePosterCrop } from '@/components/poster/use-poster-crop'
import type { PosterNotice } from '@/components/poster/use-poster-crop'
import type { TitleWrites } from './use-title-writes'

/** 칸별 썸네일 크기와 지우기 확인 문구. */
const SLOT: Record<
  CowatchPosterKind,
  { thumb: string; deleteTitle: string; deleteDescription: string }
> = {
  cover: {
    thumb: 'h-10 w-[72px]',
    deleteTitle: '목록 포스터를 지울까요?',
    deleteDescription:
      '로비 카드는 작품명 자리표시로 그린다. 메인 배너는 배너가 없으면 자리표시로 그린다',
  },
  banner: {
    thumb: 'h-10 w-[100px]',
    deleteTitle: '배너를 지울까요?',
    deleteDescription: '메인 배너 자리에는 목록 포스터가 대신 나간다',
  },
}

/** 같이보기 작품의 두 칸 — 가이드 커버·메인 공지 배너·티어표 포스터 틀은 이 칸이 쓰지 않는다. */
export type CowatchPosterKind = Extract<PosterKind, 'cover' | 'banner'>

function posterWrites(writes: TitleWrites, kind: CowatchPosterKind) {
  return kind === 'cover'
    ? { upload: writes.uploadCover, remove: writes.deleteCover }
    : { upload: writes.uploadBanner, remove: writes.deleteBanner }
}

interface PosterSlotProps {
  kind: CowatchPosterKind
  /** TMDB 배경 고르기 창이 그 작품의 배경 목록(#27)을 받는다. */
  cowatchTitleId: number
  /** 이 칸의 지금 포스터(`coverAssetUrl`·`bannerAssetUrl`). 없으면 null. */
  assetUrl: string | null
  writes: TitleWrites
  /** 작품 추가 직후 기본 포스터를 만드는 중이다(SD-34) — 칸에 진행을 보이고 조작을 끈다. */
  isAutoPosterRunning?: boolean
  /** 이 칸에 붙은 거부 안내 — 머리 배너와 같은 값이다. */
  notice: PosterNotice | null
  onNotice: (notice: PosterNotice | null) => void
}

/**
 * 포스터 칸 하나 — 작품 화면 네 단계 모두의 머리 오른쪽에 목록 포스터(16:9)·메인 배너(5:2)가
 * 나란히 선다. 파일을 고르거나 TMDB 배경을 고르면(SD-34) 그 칸 비율의 자르기 창을 거쳐 WebP로 올리고,
 * 포스터가 있으면 지운다. 두 칸은 따로 올리고 지운다 — 한 칸의 쓰기는 다른 칸을 건드리지 않는다.
 */
export function PosterSlot({
  kind,
  cowatchTitleId,
  assetUrl,
  writes,
  isAutoPosterRunning = false,
  notice,
  onNotice,
}: PosterSlotProps) {
  const confirm = useConfirm()
  const inputRef = useRef<HTMLInputElement>(null)
  const [isPickingBackdrop, setPickingBackdrop] = useState(false)
  const { name, ratio } = POSTER_LABELS[kind]
  const slot = SLOT[kind]
  const { upload, remove } = posterWrites(writes, kind)
  const crop = usePosterCrop(kind, {
    onNotice,
    onExported: (poster) => upload.mutate(poster),
  })
  const uploadLabel = crop.isReading
    ? '읽는 중…'
    : upload.isPending
      ? '올리는 중…'
      : '파일 올리기'
  const isBusy =
    writes.isWriting || crop.isReading || crop.isFetching || isAutoPosterRunning
  const status = isAutoPosterRunning
    ? COWATCH_MESSAGES.autoPosterRunning
    : crop.isFetching
      ? COWATCH_MESSAGES.tmdbImageLoading
      : null

  function handleFileChange(event: ChangeEvent<HTMLInputElement>) {
    const file = event.target.files?.item(0) ?? null
    // 같은 파일을 다시 골라도 change가 나도록 시도마다 값을 비운다.
    event.target.value = ''
    if (file !== null) void crop.pick(file)
  }

  async function handleDelete() {
    const confirmed = await confirm({
      title: slot.deleteTitle,
      description: slot.deleteDescription,
      destructive: true,
    })
    if (confirmed) remove.mutate(undefined)
  }

  return (
    <div
      role="group"
      aria-label={`${name} ${ratio}`}
      className="border-border bg-surface flex items-center gap-2.5 rounded-[12px] border py-1.5 pr-3 pl-1.5"
    >
      {assetUrl !== null ? (
        <img
          src={assetUrl}
          alt={`지금 ${name}`}
          className={`${slot.thumb} shrink-0 rounded-[6px] object-cover`}
        />
      ) : (
        <span
          className={`${slot.thumb} bg-muted text-secondary/70 flex shrink-0 items-center justify-center rounded-[6px] text-[9px] font-medium`}
        >
          없음
        </span>
      )}
      <div className="flex flex-col gap-[5px]">
        <p className="flex items-center gap-1.5 text-[10px]">
          <span className="text-primary text-[11px] font-bold">{name}</span>
          <span className="text-secondary">{ratio}</span>
        </p>
        <div className="flex gap-1.5">
          <input
            ref={inputRef}
            type="file"
            accept={POSTER_ACCEPT}
            aria-label={`${name} 파일`}
            className="sr-only"
            onChange={handleFileChange}
          />
          <button
            type="button"
            aria-label={`${name} 파일 올리기`}
            aria-busy={crop.isReading || upload.isPending || undefined}
            disabled={isBusy}
            onClick={() => inputRef.current?.click()}
            className={`${BUTTON.small} ${notice !== null ? 'border-red-ring' : ''}`}
          >
            {uploadLabel}
          </button>
          <button
            type="button"
            aria-label={`${name} TMDB에서 고르기`}
            aria-busy={crop.isFetching || undefined}
            disabled={isBusy}
            onClick={() => setPickingBackdrop(true)}
            className={BUTTON.small}
          >
            TMDB에서 고르기
          </button>
          {assetUrl !== null && (
            <button
              type="button"
              aria-label={`${name} 지우기`}
              aria-busy={remove.isPending || undefined}
              disabled={isBusy}
              onClick={() => void handleDelete()}
              className={BUTTON.small}
            >
              {remove.isPending ? '지우는 중…' : '지우기'}
            </button>
          )}
        </div>
        {status !== null ? (
          <p role="status" className="text-secondary text-[10px]">
            {status}
          </p>
        ) : (
          notice !== null && (
            <p className="text-red-vivid text-[10px]">{notice.short}</p>
          )
        )}
      </div>

      {isPickingBackdrop && (
        <TmdbBackdropDialog
          kind={kind}
          cowatchTitleId={cowatchTitleId}
          onClose={() => setPickingBackdrop(false)}
          onPick={(backdrop) => {
            setPickingBackdrop(false)
            void crop.pickTmdbImage(backdrop)
          }}
        />
      )}

      {crop.cropping !== null && (
        <PosterCropDialog
          kind={kind}
          imageUrl={crop.cropping.imageUrl}
          image={crop.cropping.image}
          isExporting={crop.isExporting}
          onCancel={crop.cancel}
          onApply={(area) => void crop.apply(area)}
          onImageError={crop.failImage}
        />
      )}
    </div>
  )
}
