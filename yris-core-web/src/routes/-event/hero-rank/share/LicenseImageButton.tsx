import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { track } from '@/lib/analytics'
import { downloadFile, isInAppBrowser } from '../../save-image'
import { BUTTON_PRIMARY } from '../hr-theme'
import { drawLicenseCard } from './draw-license-card'
import { licenseCardOf, licenseImageFileName } from './license-card'
import type { LicenseCard, LicenseInput } from './license-card'
import { LicenseImagePreview } from './LicenseImagePreview'

interface LicenseImageButtonProps {
  input: LicenseInput
  /** 이미지 만들기 — 기본은 canvas로 그리는 진짜 구현, 테스트는 가짜를 넘긴다(jsdom은 그림을 그리지 못한다). */
  createImage?: (card: LicenseCard) => Promise<Blob>
}

type SaveStatus = 'idle' | 'working' | 'saved' | 'failed'

/**
 * 「회원증 이미지 저장」 — 누르면 지금 회원증(적은 이름 포함)을 1080×1350 그림으로 그려 내려받는다. 휴대폰·PC 모두
 * 내려받기다(공유 창으로 넘기면 저장하려던 사람이 한 번 더 고르게 된다 — 시청 유형 테스트와 같은 판단). 카카오톡·
 * 인스타그램 같은 앱 안의 브라우저는 내려받기가 막혀 있어서 그림을 화면 가득 띄워 길게 눌러 저장하게 한다.
 */
export function LicenseImageButton({
  input,
  createImage = drawLicenseCard,
}: LicenseImageButtonProps) {
  const { t, i18n } = useTranslation()
  const [status, setStatus] = useState<SaveStatus>('idle')
  const [previewUrl, setPreviewUrl] = useState<string | null>(null)

  const handleSaveClick = async () => {
    setStatus('working')
    const card = licenseCardOf(input, t, i18n.language)
    try {
      const blob = await createImage(card)
      if (isInAppBrowser(navigator.userAgent)) {
        setPreviewUrl(URL.createObjectURL(blob))
        setStatus('idle')
      } else {
        downloadFile(
          new File([blob], licenseImageFileName(card.grade), {
            type: 'image/png',
          }),
        )
        setStatus('saved')
      }
      track('event_share', {
        event_id: 'hero_rank',
        result_type: card.grade,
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
    <div className="flex flex-col items-center gap-1.5">
      <button
        type="button"
        onClick={() => void handleSaveClick()}
        disabled={status === 'working'}
        aria-busy={status === 'working'}
        className={`${BUTTON_PRIMARY} disabled:opacity-70`}
      >
        {status === 'working'
          ? t('event.share.imageWorking')
          : t('event.heroRank.license.saveImage')}
      </button>
      <p role="status" className="min-h-4 text-xs font-bold text-(--hr-red)">
        {status === 'saved' && t('event.share.imageSaved')}
        {status === 'failed' && t('event.share.imageFailed')}
      </p>
      {previewUrl !== null && (
        <LicenseImagePreview src={previewUrl} onClose={handlePreviewClose} />
      )}
    </div>
  )
}
