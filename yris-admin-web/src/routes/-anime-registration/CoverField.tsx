import { useRef, useState } from 'react'
import type { ChangeEvent } from 'react'
import { Button } from '@astryxdesign/core'
import { PosterCropDialog } from '@/components/poster/PosterCropDialog'
import { POSTER_ACCEPT } from '@/components/poster/poster-files'
import { usePosterCrop } from '@/components/poster/use-poster-crop'
import type { PosterNotice } from '@/components/poster/use-poster-crop'
import { TmdbPosterDialog } from './TmdbPosterDialog'
import type { AutoCoverNotice } from './use-auto-cover'

interface CoverFieldProps {
  animeId: number
  /** 지금 저장된 커버. 없으면 null. */
  coverAssetUrl: string | null
  /** 잘라 만들어 「저장」을 기다리는 커버. */
  pendingFile: File | null
  /** 잘라 만든 WebP — 폼이 「저장」 때 올린다. */
  onPick: (file: File) => void
  /** 폼이 저장 중이다. */
  disabled: boolean
  /** 등록 직후 기본 커버를 만드는 중이다(SD-4) — 칸에 진행을 보이고 조작을 끈다. */
  isAutoCoverRunning?: boolean
  autoCoverNotice?: AutoCoverNotice | null
}

/**
 * 커버 칸(SPEC-FDH-135-form 커버 칸, SD-4) — 같이보기 포스터 칸과 같은 흐름이고 틀만 2:3이다.
 *
 * 파일을 고르거나 TMDB 포스터를 고르면 2:3 자르기 창을 거쳐 800×1200 WebP를 만들고, 그 파일을
 * **저장 대기 커버**로 폼에 올린다. 서버에는 폼의 「저장」이 등록 설정 저장 뒤에 올린다 — 커버만
 * 실패해도 나머지 설정이 저장된 채로 남는 순서(FR-5)를 그대로 둔다.
 */
export function CoverField({
  animeId,
  coverAssetUrl,
  pendingFile,
  onPick,
  disabled,
  isAutoCoverRunning = false,
  autoCoverNotice = null,
}: CoverFieldProps) {
  const inputRef = useRef<HTMLInputElement>(null)
  const [isPickingPoster, setPickingPoster] = useState(false)
  const [notice, setNotice] = useState<PosterNotice | null>(null)
  /** 저장 대기 커버의 미리보기 주소 — 새로 만들 때 이전 것을 놓는다. */
  const [previewUrl, setPreviewUrl] = useState<string | null>(null)
  const crop = usePosterCrop('anime-cover', {
    onNotice: setNotice,
    onExported: (file) => {
      setPreviewUrl((previous) => {
        if (previous !== null) URL.revokeObjectURL(previous)
        return URL.createObjectURL(file)
      })
      onPick(file)
    },
  })
  // 저장이 끝나 폼이 대기 커버를 비우면 미리보기도 내린다 — 그때부터는 저장된 커버를 그린다.
  const pendingUrl = pendingFile !== null ? previewUrl : null
  const shownUrl = pendingUrl ?? coverAssetUrl
  const isBusy =
    disabled || crop.isReading || crop.isFetching || isAutoCoverRunning
  const status = isAutoCoverRunning
    ? 'TMDB 포스터로 기본 커버를 만드는 중'
    : crop.isFetching
      ? 'TMDB 이미지 받는 중'
      : crop.isReading
        ? '읽는 중'
        : null

  function handleFileChange(event: ChangeEvent<HTMLInputElement>) {
    const file = event.target.files?.item(0) ?? null
    // 같은 파일을 다시 골라도 change가 나도록 시도마다 값을 비운다.
    event.target.value = ''
    if (file !== null) void crop.pick(file)
  }

  return (
    <div role="group" aria-label="커버 2:3" className="flex items-start gap-3">
      {shownUrl !== null ? (
        <img
          src={shownUrl}
          alt={pendingUrl !== null ? '저장할 커버' : '현재 커버'}
          className="h-24 w-16 shrink-0 rounded-[6px] object-cover"
        />
      ) : (
        <span className="border-border bg-surface text-secondary flex h-24 w-16 shrink-0 items-center justify-center rounded-[6px] border border-dashed text-[11px]">
          없음
        </span>
      )}
      <div className="flex flex-col gap-1.5">
        <div className="flex gap-2">
          <input
            ref={inputRef}
            type="file"
            accept={POSTER_ACCEPT}
            aria-label="커버 파일"
            className="sr-only"
            onChange={handleFileChange}
          />
          <Button
            type="button"
            label="파일 올리기"
            variant="secondary"
            isDisabled={isBusy}
            onClick={() => inputRef.current?.click()}
          />
          <Button
            type="button"
            label="TMDB에서 고르기"
            variant="secondary"
            isDisabled={isBusy}
            onClick={() => setPickingPoster(true)}
          />
        </div>
        {pendingUrl !== null && (
          <p className="text-secondary text-[12px]">
            저장하면 이 커버로 바뀝니다
          </p>
        )}
        {status !== null && (
          <p role="status" className="text-secondary text-[12px]">
            {status}
          </p>
        )}
        {status === null && notice !== null && (
          <p role="alert" className="text-red-vivid text-[12px]">
            {`${notice.title} — ${notice.detail}`}
          </p>
        )}
        {status === null && notice === null && autoCoverNotice !== null && (
          <p
            role={autoCoverNotice.tone === 'error' ? 'alert' : 'status'}
            className={
              autoCoverNotice.tone === 'error'
                ? 'text-red-vivid text-[12px]'
                : 'text-secondary text-[12px]'
            }
          >
            {`${autoCoverNotice.title} — ${autoCoverNotice.detail}`}
          </p>
        )}
      </div>

      {isPickingPoster && (
        <TmdbPosterDialog
          animeId={animeId}
          onClose={() => setPickingPoster(false)}
          onPick={(poster) => {
            setPickingPoster(false)
            void crop.pickTmdbImage(poster)
          }}
        />
      )}

      {crop.cropping !== null && (
        <PosterCropDialog
          kind="anime-cover"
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
