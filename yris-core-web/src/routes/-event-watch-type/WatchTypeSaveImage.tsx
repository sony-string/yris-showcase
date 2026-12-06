import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { track } from '@/lib/analytics'
import { downloadFile, isInAppBrowser } from '../-event/save-image'
import { canvasToPng, drawStoryCard } from './story-card'
import type { WatchType } from './watch-type-data'
import { WatchTypeImagePreview } from './WatchTypeImagePreview'
import { EV_BUTTON_PRIMARY, WATCH_TYPE_EVENT_ID } from './watch-type-layout'

interface WatchTypeSaveImageProps {
  type: WatchType
}

type SaveStatus = 'idle' | 'working' | 'saved' | 'failed'

/**
 * 「결과 이미지 저장하기」 — 인스타 스토리 크기(9:16) 결과 카드를 그려 파일로 내려받는다. 휴대폰·PC 모두 내려받기다
 * (휴대폰에서 공유 창으로 넘기면 저장하려던 사람이 한 번 더 고르게 된다). 유형 테스트 결과는 링크보다 스토리
 * 캡처로 퍼지는 경우가 많아, 캡처 대신 쓸 깔끔한 카드를 따로 준다.
 *
 * 카카오톡·인스타그램 같은 앱 안의 브라우저는 내려받기가 막혀 있어서, 이미지를 화면 가득 띄워 길게 눌러 저장하게
 * 한다(`WatchTypeImagePreview`).
 */
export function WatchTypeSaveImage({ type }: WatchTypeSaveImageProps) {
  const { t } = useTranslation()
  const [status, setStatus] = useState<SaveStatus>('idle')
  const [previewUrl, setPreviewUrl] = useState<string | null>(null)

  const handleSaveClick = async () => {
    setStatus('working')
    try {
      const canvas = await drawStoryCard(type, window.location.host)
      const blob = canvas === null ? null : await canvasToPng(canvas)
      if (blob === null) {
        setStatus('failed')
        return
      }
      if (isInAppBrowser(navigator.userAgent)) {
        setPreviewUrl(URL.createObjectURL(blob))
        setStatus('idle')
      } else {
        downloadFile(
          new File([blob], `yris-watch-type-${type.slug}.png`, {
            type: 'image/png',
          }),
        )
        setStatus('saved')
      }
      track('event_share', {
        event_id: WATCH_TYPE_EVENT_ID,
        result_type: type.slug,
        share_method: 'image',
      })
    } catch {
      setStatus('failed')
    }
  }

  const handlePreviewClose = () => {
    if (previewUrl !== null) URL.revokeObjectURL(previewUrl)
    setPreviewUrl(null)
  }

  return (
    <div className="flex w-full flex-col items-center gap-2">
      <button
        type="button"
        onClick={() => void handleSaveClick()}
        disabled={status === 'working'}
        className={EV_BUTTON_PRIMARY}
      >
        {status === 'working'
          ? t('event.watchType.share.imageWorking')
          : t('event.watchType.share.saveImage')}
      </button>
      <p role="status" className="text-ev-accent text-xs font-bold">
        {status === 'saved' && t('event.watchType.share.imageSaved')}
        {status === 'failed' && t('event.watchType.share.imageFailed')}
      </p>
      {previewUrl !== null && (
        <WatchTypeImagePreview src={previewUrl} onClose={handlePreviewClose} />
      )}
    </div>
  )
}
