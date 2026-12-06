import { useTranslation } from 'react-i18next'
import { FOCUS_RING } from '../hr-theme'

interface LicenseImagePreviewProps {
  /** 띄울 회원증 그림의 파일 주소(`URL.createObjectURL`). */
  src: string
  onClose: () => void
}

/**
 * 회원증 그림을 화면 가득 띄우고 「길게 눌러 저장」을 안내한다 — 카카오톡·인스타그램 같은 앱 안의 브라우저는 파일
 * 내려받기가 막혀 있어서, 그림을 길게 눌러 기기에 저장하게 한다(`isInAppBrowser`).
 */
export function LicenseImagePreview({
  src,
  onClose,
}: LicenseImagePreviewProps) {
  const { t } = useTranslation()
  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-label={t('event.heroRank.license.previewTitle')}
      className="fixed inset-0 z-50 flex flex-col items-center justify-center gap-4 bg-black/80 p-6"
    >
      <img
        src={src}
        alt={t('event.heroRank.license.previewTitle')}
        className="max-h-[70vh] w-auto rounded-2xl"
      />
      <p className="text-sm font-bold text-white">
        {t('event.heroRank.license.previewHint')}
      </p>
      <button
        ref={(button) => button?.focus()}
        type="button"
        onClick={onClose}
        className={`rounded-full border-[3px] border-(--hr-ink) bg-(--hr-yellow) px-6 py-2.5 text-sm font-black text-(--hr-ink) ${FOCUS_RING}`}
      >
        {t('event.heroRank.license.previewClose')}
      </button>
    </div>
  )
}
