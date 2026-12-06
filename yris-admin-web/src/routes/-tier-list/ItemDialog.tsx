import { useEffect, useId, useState } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { Dialog } from '@astryxdesign/core'
import {
  TIER_LIST_KEY,
  createTierItem,
  updateTierItem,
  uploadTierItemPoster,
} from '@/api/tier-list'
import { PosterCropDialog } from '@/components/poster/PosterCropDialog'
import { usePosterCrop } from '@/components/poster/use-poster-crop'
import type { PosterNotice } from '@/components/poster/use-poster-crop'
import type { AnimeSearchItem } from '@/schemas/anime'
import type { TierItem, TierTmdbPoster } from '@/schemas/tier-list'
import { BUTTON, Banner } from '../-cowatch-titles/ui'
import { GuideAnimeField } from './GuideAnimeField'
import { saveFailureText } from './messages'
import { TmdbPosterField } from './TmdbPosterField'
import { TitleField, titleLength } from './ui'

const TITLE_MAX = 100

interface ItemDialogProps {
  /** 없으면 작품 추가, 있으면 그 작품 수정. */
  item?: TierItem
  onClose: () => void
  /** 작품은 만들었는데 포스터만 못 올렸다 — 창은 닫히고 화면이 알린다. */
  onPosterFailed: (title: string) => void
}

/**
 * 작품 추가·수정 창(시안 AdminItemModal, SPEC-FDH-392-admin-web §2 작품 추가·수정 창).
 *
 * 포스터는 TMDB 후보를 골라 2:3으로 잘라 만든 WebP를 창이 들고 있다가, 「추가」면 만든 뒤 받은 `id`로,
 * 「저장」이면 제목 `PATCH` 뒤에 올린다. 수정에는 가져오기 칸이 없다 — 참조는 만들 때만 정한다.
 * 끝나면 결과와 관계없이 티어리스트 조회를 모두 무효로 한다.
 */
export function ItemDialog({ item, onClose, onPosterFailed }: ItemDialogProps) {
  const queryClient = useQueryClient()
  const headingId = useId()
  const [title, setTitle] = useState(item?.title ?? '')
  const [guide, setGuide] = useState<AnimeSearchItem | null>(null)
  const [posterFile, setPosterFile] = useState<File | null>(null)
  const [previewUrl, setPreviewUrl] = useState<string | null>(null)
  const [candidateUrl, setCandidateUrl] = useState<string | null>(null)
  const [pickedUrl, setPickedUrl] = useState<string | null>(null)
  const [cropNotice, setCropNotice] = useState<PosterNotice | null>(null)
  const [failure, setFailure] = useState<string | null>(null)
  const [isSubmitting, setSubmitting] = useState(false)
  const crop = usePosterCrop('tier-poster', {
    onNotice: setCropNotice,
    onExported: (file) => {
      setPosterFile(file)
      setPreviewUrl(URL.createObjectURL(file))
      setPickedUrl(candidateUrl)
    },
  })

  // 미리보기 주소는 바뀌거나 창이 닫힐 때 놓는다.
  useEffect(
    () => () => {
      if (previewUrl !== null) URL.revokeObjectURL(previewUrl)
    },
    [previewUrl],
  )

  const trimmed = title.trim()
  const isCropBusy = crop.isFetching || crop.isReading || crop.isExporting
  const length = titleLength(title)
  const isTitleValid = length >= 1 && length <= TITLE_MAX
  const canSubmit = isTitleValid && !isSubmitting && !isCropBusy
  const cropStatus = crop.isFetching
    ? 'TMDB 이미지 받는 중'
    : crop.isReading
      ? '읽는 중'
      : null

  function handlePickPoster(poster: TierTmdbPoster) {
    setCandidateUrl(poster.url)
    void crop.pickTmdbImage({ filePath: poster.url, imageUrl: poster.url })
  }

  async function save() {
    if (item === undefined) {
      const created = await createTierItem({
        title: trimmed,
        animeId: guide?.animeId ?? null,
      })
      if (posterFile !== null) {
        await uploadTierItemPoster(created.id, posterFile).catch(() =>
          onPosterFailed(trimmed),
        )
      }
      return
    }
    if (trimmed !== item.title)
      await updateTierItem(item.id, { title: trimmed })
    if (posterFile !== null) await uploadTierItemPoster(item.id, posterFile)
  }

  async function handleSubmit() {
    if (!canSubmit) return
    setSubmitting(true)
    setFailure(null)
    try {
      await save()
      onClose()
    } catch (error) {
      setFailure(saveFailureText(error))
    } finally {
      setSubmitting(false)
      void queryClient.invalidateQueries({ queryKey: TIER_LIST_KEY })
    }
  }

  function close() {
    if (!isSubmitting) onClose()
  }

  return (
    <>
      <Dialog
        isOpen
        width={640}
        maxHeight="90vh"
        padding={6}
        purpose="form"
        aria-labelledby={headingId}
        onOpenChange={(isOpen) => {
          if (!isOpen) close()
        }}
      >
        <div className="flex flex-col gap-[18px]">
          <h2 id={headingId} className="text-primary text-[16px] font-bold">
            {item === undefined ? '작품 추가' : '작품 수정'}
          </h2>
          {item === undefined && (
            <GuideAnimeField
              selected={guide}
              disabled={isSubmitting}
              onPick={(anime) => {
                setGuide(anime)
                setTitle(anime.displayTitle)
              }}
              onClear={() => setGuide(null)}
            />
          )}
          <TitleField
            value={title}
            max={TITLE_MAX}
            disabled={isSubmitting}
            onChange={setTitle}
          />
          <TmdbPosterField
            shownUrl={previewUrl ?? item?.posterUrl ?? null}
            isPending={posterFile !== null}
            pickedUrl={pickedUrl}
            status={cropStatus}
            notice={cropNotice}
            disabled={isSubmitting}
            onPick={handlePickPoster}
          />
          {failure !== null && (
            <Banner tone="error" title={failure} role="alert" />
          )}
          <div className="flex justify-end gap-2">
            <button
              type="button"
              className={BUTTON.outline}
              disabled={isSubmitting}
              onClick={close}
            >
              취소
            </button>
            <button
              type="button"
              className={BUTTON.dark}
              disabled={!canSubmit}
              onClick={() => void handleSubmit()}
            >
              {item === undefined ? '추가' : '저장'}
            </button>
          </div>
        </div>
      </Dialog>

      {crop.cropping !== null && (
        <PosterCropDialog
          kind="tier-poster"
          imageUrl={crop.cropping.imageUrl}
          image={crop.cropping.image}
          isExporting={crop.isExporting}
          onCancel={crop.cancel}
          onApply={(area) => void crop.apply(area)}
          onImageError={crop.failImage}
        />
      )}
    </>
  )
}
