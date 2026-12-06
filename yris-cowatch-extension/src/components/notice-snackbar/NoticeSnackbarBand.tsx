import type { MouseEvent, SVGProps } from 'react'
import { useTranslation } from 'react-i18next'
import {
  dismissNoticeSnackbar,
  openNoticeSnackbar,
} from '@/lib/notice-snackbar'
import { useVisibleNoticeSnackbar } from '@/stores/notice-snackbar-store'

/** 닫기 X — core-web `src/components/CloseIcon.tsx`(Figma `icon/close`)와 같은 선. */
function CloseIcon(props: SVGProps<SVGSVGElement>) {
  return (
    <svg
      viewBox="0 0 18 18"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      aria-hidden
      {...props}
    >
      <path
        d="M13.5 4.5L4.5 13.5M4.5 4.5L13.5 13.5"
        stroke="currentColor"
        strokeWidth="1.5"
        strokeLinecap="round"
      />
    </svg>
  )
}

/**
 * 설문 공지 띠(core-web #237 · Figma S3) — 화면 흐름 안에 끼우는 높이 44 띠. 모양은 웹 띠
 * (core-web `src/components/notice-snackbar/NoticeSnackbarBand.tsx`)와 같다: 옅은 보라 면(`notice-surface`)에
 * 로고 마스코트·primary 글자, 설명은 한 줄 말줄임, 「참여하기」는 보라 알약(`brand-violet-ink`). 라이트·다크는
 * 패널 테마(`<html data-theme>`)를 따르는 토큰이 정한다.
 *
 * 자리: 방 화면(P01)은 「채팅」·「챗봇」 탭 줄 아래 배너 자리(종료 띠가 있으면 그 아래 — `RoomScreen`), 방 밖
 * 화면은 패널 맨 위(`PanelBody`). 공지가 없거나(꺼짐·조회 실패) 이 판을 닫았으면 그리지 않는다.
 *
 * 띠 전체가 한 링크다 — 설문 주소를 새 탭으로 열고 그 공지를 닫는다. X는 닫기만 한다.
 */
export function NoticeSnackbarBand() {
  const { t } = useTranslation()
  const notice = useVisibleNoticeSnackbar()
  if (notice === null) return null

  // 링크로 읽히게 `<a href>`로 두고, 누르면 패널의 다른 웹 이동처럼 `tabs.create`로 연다(`PolicyLinks`와 같다).
  function handleClick(event: MouseEvent<HTMLAnchorElement>) {
    event.preventDefault()
    if (notice !== null) openNoticeSnackbar(notice)
  }

  return (
    <aside
      aria-label={t('panel.notice.label')}
      data-notice-snackbar="band"
      className="bg-notice-surface text-primary flex h-11 w-full shrink-0 items-center"
    >
      <a
        href={notice.url}
        target="_blank"
        rel="noopener noreferrer"
        onClick={handleClick}
        className="group flex h-full min-w-0 flex-1 items-center gap-2.5 pl-3"
      >
        {/* 웹 띠와 같은 로고 마스코트(core-web `public/images/yris-logo.png`를 옮김) — 장식이라 읽지 않는다. */}
        <img
          src="/images/yris-logo.png"
          alt=""
          className="size-8 shrink-0 object-contain"
        />
        <span className="min-w-0 flex-1 truncate text-base leading-5 font-medium">
          {notice.message}
        </span>
        <span className="bg-brand-violet-ink text-on-accent shrink-0 rounded-full px-3 py-1 text-sm leading-5 font-bold group-hover:opacity-90">
          {t('panel.notice.cta')}
        </span>
        <span className="sr-only">{t('panel.notice.newTab')}</span>
      </a>
      <button
        type="button"
        onClick={() => dismissNoticeSnackbar(notice)}
        aria-label={t('panel.notice.close')}
        className="text-secondary hover:text-primary flex h-full shrink-0 items-center pr-3 pl-2"
      >
        <CloseIcon className="size-5" />
      </button>
    </aside>
  )
}
