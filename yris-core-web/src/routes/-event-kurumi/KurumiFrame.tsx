import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { TMDB_LOGO_SRC, TMDB_NOTICE } from '@/components/Footer'
import { BODY_FONT, FOCUS_RING } from './kurumi-theme'

/**
 * 이벤트 페이지의 틀 — 사이트 머리줄·바닥줄 대신 왼쪽 위 구석 Yris 칩과 표지 맨 아래 출처 줄을 둔다.
 * (머리줄·바닥줄을 걷는 규칙은 셸(`__root.tsx`)의 `/event/` 경로 규칙이 맡는다.)
 */

/** 칩 알약 — 흰 바탕 2 먹 테두리, 그림자 없음(시안 A/YrisChip). 「처음으로」도 같은 모양이다. */
const CHIP = `inline-flex h-9 items-center rounded-full border-2 border-(--ku-ink) bg-(--ku-surface) text-(--ku-ink) ${FOCUS_RING}`

interface KurumiChipBarProps {
  /** 오른쪽 「처음으로」 알약 — 게임 화면에만 있고 표지에는 없다. */
  hasHomeLink: boolean
}

/** 알약 안 왼쪽 꺾쇠(16) — 「처음으로」. */
function ChevronLeft() {
  return (
    <svg viewBox="0 0 18 18" fill="none" aria-hidden="true" className="size-4">
      <path
        d="M11 4.5L6.5 9l4.5 4.5"
        stroke="currentColor"
        strokeWidth="1.8"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  )
}

/**
 * 칩 줄 — 줄무늬색 바탕 왼쪽 위에 「YRIS · Yris로 가기 →」 알약. 누르면 메인(`/`)으로 간다. 게임 화면이면
 * 오른쪽에 「처음으로」(표지로) 알약을 둔다(이 줄에 두어 화면마다 세로 자리를 더 쓰지 않는다).
 */
export function KurumiChipBar({ hasHomeLink }: KurumiChipBarProps) {
  const { t } = useTranslation()

  return (
    <div className="flex items-center justify-between gap-3 bg-(--ku-stripe) px-4 py-3 md:px-10 md:py-5">
      <Link
        to="/"
        aria-label={t('event.kurumi.chip.label')}
        className={`${CHIP} gap-2 py-1.5 pr-3.5 pl-2`}
      >
        {/* 사이트 워드마크(Compact)와 같은 로고·글꼴 — 칩 안 「YRIS」만 사이트 글꼴이다. */}
        <span className="flex items-center gap-1">
          <img
            src="/images/yris-logo.png"
            alt=""
            className="size-5 shrink-0 object-contain"
          />
          <span className="font-heading text-xs leading-none font-medium">
            YRIS
          </span>
        </span>
        <span
          className={`text-xs leading-none font-bold whitespace-nowrap ${BODY_FONT}`}
        >
          {t('event.kurumi.chip.label')}
          <span aria-hidden="true"> →</span>
        </span>
      </Link>
      {hasHomeLink && (
        <Link
          to="/event/kurumi"
          className={`${CHIP} gap-1 py-1.5 pr-3.5 pl-2 text-xs leading-none font-bold whitespace-nowrap ${BODY_FONT}`}
        >
          <ChevronLeft />
          {t('event.kurumi.nav.home')}
        </Link>
      )}
    </div>
  )
}

/**
 * 『FX 전사 쿠루미』 공식 그림의 권리 표기 — 공식 그림 아래에 적힌 원문 그대로다(출처 기록은
 * `temp/urgent-1028/tmdb/kurumi/SOURCES.md`). 고유명이라 번역하지 않는다 — TMDB 고지와 같은 처리다.
 */
const KURUMI_RIGHTS =
  '©でむにゃん・炭酸だいすき／KADOKAWA／「FX戦士くるみちゃん」製作委員会'

/**
 * 출처 줄 — 화면의 TMDB 그림(표지 키 비주얼·성향 테스트 인물 표정)의 출처와 권리, 그리고 TMDB가 요구하는
 * 로고·고지 원문. 로고·고지는 사이트 바닥줄(`Footer`)의 것을 그대로 쓰고, 같은 규칙대로 TMDB 로고(12px)는 구석
 * Yris 칩의 로고보다 작다. 맨 끝에 Yris가 작품 권리사와 제휴·후원·승인 관계가 없다는 고지를 붙인다. TMDB 그림이
 * 있는 화면(표지·게임)의 맨 아래에 둔다.
 */
export function KurumiSourceNote() {
  const { t } = useTranslation()

  return (
    <footer className="bg-(--ku-bg) px-4 pt-2 pb-4 md:pt-4 md:pb-10">
      <div
        className={`mx-auto flex w-full max-w-190 flex-col items-center gap-1.5 text-center text-[11px] leading-[1.5] font-bold break-keep text-(--ku-ink-soft) ${BODY_FONT}`}
      >
        <p className="m-0">{t('event.kurumi.source.credit')}</p>
        <p lang="ja" className="m-0 font-medium">
          {KURUMI_RIGHTS}
        </p>
        <div className="flex flex-wrap items-center justify-center gap-x-2 gap-y-1">
          <img src={TMDB_LOGO_SRC} alt="TMDB" className="h-3 w-auto" />
          <p lang="en" className="m-0 font-medium">
            {TMDB_NOTICE}
          </p>
        </div>
        <p className="m-0 font-medium">{t('event.kurumi.source.disclaimer')}</p>
      </div>
    </footer>
  )
}
