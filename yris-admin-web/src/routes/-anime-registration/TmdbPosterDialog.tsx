import { useId } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Button, Dialog } from '@astryxdesign/core'
import { tmdbPostersQueryOptions } from '@/api/anime'
import type { TmdbPoster } from '@/schemas/anime'

interface TmdbPosterDialogProps {
  animeId: number
  /** 썸네일 하나를 골랐다 — 창은 닫히고 커버 칸이 원본을 받아 자르기 창으로 넘긴다. */
  onPick: (poster: TmdbPoster) => void
  onClose: () => void
}

/**
 * TMDB 포스터에서 고르기(SPEC-FDH-135-form 커버 칸, SD-4) — 서버가 준 언어 표기 없는 시리즈 포스터를
 * 받은 순서 그대로 썸네일 격자로 보인다. 같이보기 배경 고르기 창과 같은 흐름이고 틀만 2:3이다.
 *
 * 목록은 창을 열 때 처음 받고 이 화면 동안 다시 받지 않는다. 비었거나 받지 못하면 창 안에 안내만 두고
 * 커버는 그대로다.
 */
export function TmdbPosterDialog({
  animeId,
  onPick,
  onClose,
}: TmdbPosterDialogProps) {
  const headingId = useId()
  const posters = useQuery(tmdbPostersQueryOptions(animeId))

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
            TMDB 포스터에서 고르기 · 커버 2:3
          </h2>
          <p className="text-secondary text-[12px]">
            고르면 원본을 받아 2:3 틀 자르기 창으로 넘깁니다 · 글자 없는
            포스터만 보입니다
          </p>
        </div>

        <PosterArea
          isLoading={posters.isPending}
          isError={posters.isError}
          posters={posters.data?.posters}
          onPick={onPick}
        />

        <div className="flex justify-end">
          <Button
            type="button"
            label="취소"
            variant="secondary"
            onClick={onClose}
          />
        </div>
      </div>
    </Dialog>
  )
}

function PosterArea({
  isLoading,
  isError,
  posters,
  onPick,
}: {
  isLoading: boolean
  isError: boolean
  posters: TmdbPoster[] | undefined
  onPick: (poster: TmdbPoster) => void
}) {
  if (isError) {
    return (
      <p role="alert" className="text-red-vivid py-6 text-center text-[13px]">
        TMDB 포스터 목록을 받지 못했습니다. 잠시 후 다시 열어 주세요.
      </p>
    )
  }
  if (isLoading || posters === undefined) {
    return (
      <p role="status" className="text-secondary py-6 text-center text-[13px]">
        불러오는 중
      </p>
    )
  }
  if (posters.length === 0) {
    return (
      <p role="status" className="text-primary py-6 text-center text-[13px]">
        TMDB에 고를 포스터가 없습니다
      </p>
    )
  }
  return (
    <ul
      aria-label="TMDB 포스터"
      className="grid max-h-[60vh] grid-cols-3 gap-3 overflow-y-auto sm:grid-cols-4"
    >
      {posters.map((poster, index) => {
        const size = `${poster.width}×${poster.height}`
        return (
          <li key={poster.filePath}>
            <button
              type="button"
              aria-label={`포스터 ${index + 1} · ${size}`}
              className="border-border hover:border-accent flex w-full flex-col gap-1 rounded-[10px] border p-1.5 text-left"
              onClick={() => onPick(poster)}
            >
              <img
                src={poster.thumbnailUrl}
                alt=""
                loading="lazy"
                className="bg-muted aspect-[2/3] w-full rounded-[6px] object-cover"
              />
              <span className="text-secondary text-[10px]">{size}</span>
            </button>
          </li>
        )
      })}
    </ul>
  )
}
