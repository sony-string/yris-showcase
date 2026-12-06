import { useLayoutEffect } from 'react'
import { useTranslation } from 'react-i18next'
import { CloseIcon } from '@/components/CloseIcon'
import { useNoticeSnackbar } from '@/hooks/use-notice-snackbar'
import {
  useNoticeSnackbarStore,
  type NoticeSnackbarTone,
} from '@/stores/notice-snackbar-store'

interface NoticeSnackbarBandProps {
  /** 어두운 화면 위에 끼울 때 `on-dark` — 색 모드를 다크로 고정한다(Figma Tone=OnDark). */
  tone?: NoticeSnackbarTone
  /** 바깥 여백·모서리 등 끼우는 자리의 꾸밈. 띠는 들어간 자리의 폭을 꽉 채운다. */
  className?: string
}

/**
 * 화면 흐름 안에 끼우는 설문 공지 띠(GitHub #237). 높이 44, 들어간 자리 폭을 꽉 채운다. 떠 있는 카드와 같은 옅은
 * Yris 보라 면(`notice-surface`)에 로고 마스코트·primary 글자, 설명은 한 줄 말줄임, 「참여하기」는 보라 알약이다.
 *
 * 데이터·닫힘은 셸의 떠 있는 카드와 같다(`useNoticeSnackbar`) — 여기서 닫으면 카드도 사라진다. 띠가 그려져 있는
 * 동안 셸의 카드는 자동으로 숨는다. PC·폰에서 모양을 가를 때는 CSS로 띠를 감추지 말고(감춰도 카드는 숨는다)
 * 띠를 그리지 않으면 된다.
 *
 * 카드 전체가 한 링크다 — 설문 주소를 새 탭으로 열고 그 공지를 닫는다. X는 닫기만 한다.
 */
export function NoticeSnackbarBand({
  tone = 'default',
  className = '',
}: NoticeSnackbarBandProps) {
  const { t } = useTranslation()
  const { notice, dismiss } = useNoticeSnackbar()
  const addBand = useNoticeSnackbarStore((state) => state.addBand)
  const removeBand = useNoticeSnackbarStore((state) => state.removeBand)

  // 그리기 전에 알려야 셸의 카드가 띠와 한 프레임 같이 비치지 않는다.
  useLayoutEffect(() => {
    addBand()
    return removeBand
  }, [addBand, removeBand])

  if (notice === null) return null

  // 링크의 기본 동작(새 탭 열기)이 끝난 뒤에 닫는다 — 이유는 `NoticeSnackbarFloating`과 같다.
  function handleLinkClick() {
    window.setTimeout(dismiss, 0)
  }

  return (
    <aside
      aria-label={t('noticeSnackbar.label')}
      data-notice-snackbar="band"
      className={`bg-notice-surface text-primary flex h-11 w-full items-center ${tone === 'on-dark' ? 'scheme-dark' : ''} ${className}`}
    >
      <a
        href={notice.url}
        target="_blank"
        rel="noopener noreferrer"
        onClick={handleLinkClick}
        className="group flex h-full min-w-0 flex-1 items-center gap-2.5 pl-3"
      >
        {/* 떠 있는 카드와 같은 로고 마스코트 — 장식이라 읽지 않는다. */}
        <img
          src="/images/yris-logo.png"
          alt=""
          className="size-8 shrink-0 object-contain"
        />
        <span className="min-w-0 flex-1 truncate text-base leading-5 font-medium">
          {notice.message}
        </span>
        <span className="bg-brand-violet-ink text-on-accent shrink-0 rounded-full px-3 py-1 text-sm leading-5 font-bold group-hover:opacity-90">
          {t('noticeSnackbar.cta')}
        </span>
        <span className="sr-only">{t('noticeSnackbar.newTab')}</span>
      </a>
      <button
        type="button"
        onClick={dismiss}
        aria-label={t('noticeSnackbar.close')}
        className="text-secondary hover:text-primary flex h-full shrink-0 items-center pr-3 pl-2"
      >
        <CloseIcon aria-hidden className="size-5" />
      </button>
    </aside>
  )
}
