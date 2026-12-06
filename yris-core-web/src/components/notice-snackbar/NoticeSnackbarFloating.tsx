import { useRef } from 'react'
import { useTranslation } from 'react-i18next'
import { CloseIcon } from '@/components/CloseIcon'
import { useAvoidSnackbar } from '@/hooks/use-notice-snackbar'
import type { NoticeSnackbar } from '@/schemas/notice-snackbar'
import type { NoticeSnackbarTone } from '@/stores/notice-snackbar-store'

interface NoticeSnackbarFloatingProps {
  notice: NoticeSnackbar
  onDismiss: () => void
  tone?: NoticeSnackbarTone
  /** 자리·폭·층 — 셸(`NoticeSnackbarHost`)이 준다. */
  className: string
}

/**
 * 떠 있는 설문 공지 카드(GitHub #237) — Yris 보라를 옅게 깐 면(`notice-surface`)에 보라 테두리, 왼쪽에 로고
 * 마스코트, 오른쪽에 보라 알약 「참여하기」다. 흰 표면의 일시 알림(`Snackbar`)과도, 보라로 꽉 찬 편성표 안내
 * 말풍선과도 한눈에 갈린다. 색은 모두 테마 토큰이라 모드 전환을 그대로 따른다.
 *
 * 카드 전체(마스코트·설명·「참여하기」)가 한 링크다 — 설문 주소를 새 탭으로 열고 그 공지를 닫는다. X는 닫기만 한다.
 * 설명은 두 줄까지 보이고 넘치면 말줄임이다.
 *
 * 일시 알림(`Snackbar`)이 떠서 가로로 겹치면 그 위로 비켜 올라갔다가, 사라지면 제자리로 돌아온다
 * (`useAvoidSnackbar`).
 */
export function NoticeSnackbarFloating({
  notice,
  onDismiss,
  tone = 'default',
  className,
}: NoticeSnackbarFloatingProps) {
  const { t } = useTranslation()
  const cardRef = useRef<HTMLElement>(null)
  useAvoidSnackbar(cardRef)

  // 링크의 기본 동작(새 탭 열기)이 끝난 뒤에 닫는다 — 클릭 처리 안에서 바로 지우면 링크가 문서에서 빠진 채로
  // 기본 동작을 맞는다. 크롬은 그래도 따라가지만 모든 브라우저가 그렇다는 보장이 없다.
  function handleLinkClick() {
    window.setTimeout(onDismiss, 0)
  }

  return (
    <aside
      ref={cardRef}
      aria-label={t('noticeSnackbar.label')}
      data-notice-snackbar="floating"
      className={`bg-notice-surface ring-notice-border text-primary shadow-notice-snackbar flex items-center rounded-(--radius-element) ring-1 ring-inset motion-safe:transition-transform motion-safe:duration-200 ${tone === 'on-dark' ? 'scheme-dark' : ''} ${className}`}
    >
      <a
        href={notice.url}
        target="_blank"
        rel="noopener noreferrer"
        onClick={handleLinkClick}
        className="group flex min-w-0 flex-1 items-center gap-2.5 rounded-l-(--radius-element) py-3 pl-3"
      >
        {/* 헤더 워드마크와 같은 로고 마스코트 — Yris가 직접 건네는 말이라는 표시다. 장식이라 읽지 않는다. */}
        <img
          src="/images/yris-logo.png"
          alt=""
          className="size-9 shrink-0 object-contain"
        />
        <span className="line-clamp-2 min-w-0 flex-1 text-base leading-5 font-medium wrap-break-word break-keep">
          {notice.message}
        </span>
        <span className="bg-brand-violet-ink text-on-accent shrink-0 rounded-full px-3 py-1 text-sm leading-5 font-bold group-hover:opacity-90">
          {t('noticeSnackbar.cta')}
        </span>
        <span className="sr-only">{t('noticeSnackbar.newTab')}</span>
      </a>
      <button
        type="button"
        onClick={onDismiss}
        aria-label={t('noticeSnackbar.close')}
        className="text-secondary hover:text-primary flex shrink-0 items-center self-stretch rounded-r-(--radius-element) pr-3 pl-2"
      >
        <CloseIcon aria-hidden className="size-5" />
      </button>
    </aside>
  )
}
