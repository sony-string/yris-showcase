import { useId } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Dialog } from '@astryxdesign/core'
import { tmdbBackdropsQueryOptions } from '@/api/cowatch-titles'
import type { TmdbBackdrop } from '@/schemas/cowatch-titles'
import { POSTER_LABELS } from './display'
import { COWATCH_MESSAGES, describeFailure } from './messages'
import type { PosterKind } from '@/components/poster/poster-export'
import { BUTTON, Banner } from './ui'

interface TmdbBackdropDialogProps {
  kind: PosterKind
  cowatchTitleId: number
  /** 썸네일 하나를 골랐다 — 창은 닫히고 칸이 원본을 받아 자르기 창으로 넘긴다. */
  onPick: (backdrop: TmdbBackdrop) => void
  onClose: () => void
}

/**
 * TMDB 배경에서 고르기(SPEC-FDH-230-web §3.5 포스터 칸, SD-34) — #27이 준 언어 없는 배경을 받은 순서
 * 그대로 썸네일 격자로 보인다. 썸네일은 TMDB w300이고 아래에 원본 크기 `{width}×{height}`를 적는다.
 *
 * 목록은 창을 열 때 처음 받고 이 화면 동안 다시 받지 않는다(`staleTime Infinity`). 비었거나 받지
 * 못하면 창 안에 안내만 두고 포스터는 그대로다.
 */
export function TmdbBackdropDialog({
  kind,
  cowatchTitleId,
  onPick,
  onClose,
}: TmdbBackdropDialogProps) {
  const headingId = useId()
  const { name, ratio } = POSTER_LABELS[kind]
  const backdrops = useQuery(tmdbBackdropsQueryOptions(cowatchTitleId))

  return (
    <Dialog
      isOpen
      width={720}
      maxHeight="90vh"
      padding={6}
      purpose="form"
      aria-labelledby={headingId}
      onOpenChange={(isOpen) => {
        if (!isOpen) onClose()
      }}
    >
      <div className="flex flex-col gap-[14px]">
        <div className="flex flex-col gap-1">
          <h2 id={headingId} className="text-primary text-[16px] font-bold">
            {`TMDB 배경에서 고르기 · ${name} ${ratio}`}
          </h2>
          <p className="text-secondary text-[11px]">
            {`고르면 원본을 받아 ${ratio} 틀 자르기 창으로 넘긴다 · 언어 없는 배경만 보인다`}
          </p>
        </div>

        <BackdropArea
          isLoading={backdrops.isPending}
          error={backdrops.error}
          backdrops={backdrops.data?.backdrops}
          onPick={onPick}
        />

        <div className="flex justify-end">
          <button type="button" className={BUTTON.outlineMd} onClick={onClose}>
            취소
          </button>
        </div>
      </div>
    </Dialog>
  )
}

function BackdropArea({
  isLoading,
  error,
  backdrops,
  onPick,
}: {
  isLoading: boolean
  error: Error | null
  backdrops: TmdbBackdrop[] | undefined
  onPick: (backdrop: TmdbBackdrop) => void
}) {
  if (error !== null) {
    return <Banner tone="error" role="alert" title={describeFailure(error)} />
  }
  if (isLoading || backdrops === undefined) {
    return (
      <p role="status" className="text-secondary py-6 text-center text-[12px]">
        {COWATCH_MESSAGES.loading}
      </p>
    )
  }
  if (backdrops.length === 0) {
    return (
      <p role="status" className="text-primary py-6 text-center text-[12px]">
        {COWATCH_MESSAGES.backdropsEmpty}
      </p>
    )
  }
  return (
    <ul
      aria-label="TMDB 배경"
      className="grid max-h-[60vh] grid-cols-2 gap-3 overflow-y-auto sm:grid-cols-3"
    >
      {backdrops.map((backdrop, index) => {
        const size = `${backdrop.width}×${backdrop.height}`
        return (
          <li key={backdrop.filePath}>
            <button
              type="button"
              aria-label={`배경 ${index + 1} · ${size}`}
              className="border-border hover:border-accent flex w-full flex-col gap-1 rounded-[10px] border p-1.5 text-left"
              onClick={() => onPick(backdrop)}
            >
              <img
                src={backdrop.thumbnailUrl}
                alt=""
                loading="lazy"
                className="bg-muted aspect-[16/9] w-full rounded-[6px] object-cover"
              />
              <span className="text-secondary text-[10px]">{size}</span>
            </button>
          </li>
        )
      })}
    </ul>
  )
}
