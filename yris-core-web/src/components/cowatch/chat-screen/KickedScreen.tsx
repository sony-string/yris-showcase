import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { ExitIcon } from './icons'

/**
 * 강퇴 안내(SPEC-FDH-344-chat-web §2 「복사한 코드」, 시안 Main Kicked) — 채팅 화면 전체를 덮는다. 「같이보기
 * 목록으로」는 로비로 간다(확장은 W01을 새 탭으로 연다).
 */
export function KickedScreen() {
  const { t } = useTranslation()

  return (
    <div
      role="alert"
      className="bg-surface flex h-full flex-col items-center justify-center gap-2.5 px-8 text-center"
    >
      <span className="bg-body flex size-14 items-center justify-center rounded-full">
        <ExitIcon className="text-secondary size-[26px]" />
      </span>
      <h2 className="text-primary mt-1 text-[19px] leading-[1.35] font-bold">
        {t('panel.kicked.title')}
      </h2>
      <p className="text-secondary text-sm">{t('panel.kicked.body')}</p>
      <Link
        to="/cowatch"
        className="bg-accent-bg text-on-accent mt-3.5 flex h-12 items-center rounded-md px-[22px] text-[15px] font-bold"
      >
        {t('panel.toLobby')}
      </Link>
    </div>
  )
}
