import { useTranslation } from 'react-i18next'
import type { EventShare } from '../../use-event-share'
import type { Heroine } from '../quiz-data'
import { BODY_FONT, FOCUS_RING, PRESS } from '../sc-theme'
import { drawResultCard } from './draw-result-card'
import type { CreateResultImage } from './result-card'
import { useResultImage } from './use-result-image'

interface ResultImageButtonProps {
  heroine: Heroine
  share: Pick<EventShare, 'saveImage' | 'failImage'>
  /** 이미지 만들기 — 기본은 canvas로 그리는 진짜 구현, 테스트는 가짜를 넘긴다. */
  createImage?: CreateResultImage
}

/**
 * 「결과 이미지 저장」 — 결과 카드 PNG(1080×1350)를 이 버튼이 뜰 때 미리 만들어 두고, 누르면 바로 저장으로 넘긴다
 * (휴대폰은 기기 공유 창에 파일로, PC는 내려받기 — `useEventShare`). 만드는 동안은 바쁨 표시로 못 누른다. 만들기에
 * 실패했으면 누를 때 안내하고 다시 만든다.
 */
export function ResultImageButton({
  heroine,
  share,
  createImage = drawResultCard,
}: ResultImageButtonProps) {
  const { t } = useTranslation()
  const image = useResultImage(heroine, createImage)
  const isWorking = image.status === 'pending'

  function handleSaveClick() {
    if (image.file !== null) {
      share.saveImage(image.file)
      return
    }
    share.failImage()
    image.retry()
  }

  return (
    <button
      type="button"
      onClick={handleSaveClick}
      disabled={isWorking}
      aria-busy={isWorking}
      className={`h-13 w-full rounded-[10px] border-[2.5px] border-(--sc-ink) bg-(--sc-teal) px-4 text-[17px] leading-[1.2] font-black text-(--sc-ink) shadow-[3px_3px_0_var(--sc-ink)] disabled:opacity-70 ${BODY_FONT} ${FOCUS_RING} ${PRESS}`}
    >
      {isWorking ? t('event.share.imageWorking') : t('event.share.saveImage')}
    </button>
  )
}
