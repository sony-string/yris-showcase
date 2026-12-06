import { useTranslation } from 'react-i18next'

interface WatchTypeImagePreviewProps {
  /** 띄울 결과 이미지의 파일 주소(`URL.createObjectURL`). */
  src: string
  onClose: () => void
}

/**
 * 결과 이미지를 화면 가득 띄우고 「길게 눌러 저장」을 안내한다 — 카카오톡·인스타그램 같은 앱 안의 브라우저는 파일
 * 내려받기가 막혀 있어서, 이미지를 길게 눌러 기기에 저장하게 한다(`isInAppBrowser`).
 */
export function WatchTypeImagePreview({
  src,
  onClose,
}: WatchTypeImagePreviewProps) {
  const { t } = useTranslation()

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-label={t('event.watchType.share.imagePreviewTitle')}
      className="fixed inset-0 z-50 flex flex-col items-center justify-center gap-4 bg-black/80 p-6"
    >
      <img
        src={src}
        alt={t('event.watchType.share.imagePreviewTitle')}
        className="max-h-[70vh] w-auto rounded-2xl"
      />
      <p className="text-sm font-bold text-white">
        {t('event.watchType.share.imagePreviewHint')}
      </p>
      <button
        ref={(button) => button?.focus()}
        type="button"
        onClick={onClose}
        className="bg-ev-bg text-ev-ink focus-visible:outline-ev-accent rounded-full px-6 py-2.5 text-sm font-black focus-visible:outline-2 focus-visible:outline-offset-2"
      >
        {t('event.watchType.share.imagePreviewClose')}
      </button>
    </div>
  )
}
