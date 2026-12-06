import type { ReactNode } from 'react'
import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { TMDB_LOGO_SRC, TMDB_NOTICE } from '@/components/Footer'
import { EventNoticeRoom } from '../EventNoticeRoom'
import { HeroRankKeyframes } from './HeroRankKeyframes'
import { FOCUS_RING, FONT, HERO_RANK_THEME, PAGE_BACKGROUND } from './hr-theme'

interface HeroRankFrameProps {
  children: ReactNode
  /** 왼쪽 위 이벤트 이름을 눌렀을 때 — 진행 중인 시험을 접고 첫 화면으로 돌아간다. */
  onHome: () => void
}

/**
 * 『원펀맨』 공식 그림의 권리 표기 — 애니 공식 표기 그대로다. 고유명이라 번역하지 않는다(TMDB 고지와 같은 처리).
 */
export const ONE_PUNCH_MAN_RIGHTS = '©ONE・村田雄介/集英社・ヒーロー協会本部'

const PILL = `inline-flex h-9 items-center gap-1.5 rounded-full border-2 border-(--hr-ink) bg-(--hr-card) px-3 text-xs font-black shadow-[2px_2px_0_var(--hr-ink)] ${FOCUS_RING}`

/**
 * 이벤트 화면의 틀 — 맨 위 띠(왼쪽 이벤트 이름 = 첫 화면으로, 오른쪽 Yris로 가는 칩), 가운데 한 단 본문, 맨 아래 출처
 * 줄. 사이트 머리줄·바닥줄은 셸이 `/event/` 아래(`EVENT_PAGE_PATHS`)에서 걷는다. 바탕은 망점·집중선 만화
 * 무늬이고, 색·글꼴·움직임은 이 틀 안에서만 단다(`hr-theme.ts`·`HeroRankKeyframes`).
 *
 * 출처 줄에는 화면의 TMDB 그림(표지·히어로·괴인)의 출처와 권리, TMDB가 요구하는 로고·고지 원문(사이트
 * 바닥줄의 것 그대로), Yris가 작품 권리사와 관계없다는 고지를 적는다.
 */
export function HeroRankFrame({ children, onHome }: HeroRankFrameProps) {
  const { t } = useTranslation()

  return (
    <div
      style={{ ...HERO_RANK_THEME, ...PAGE_BACKGROUND }}
      className={`flex min-h-dvh flex-1 flex-col text-(--hr-ink) ${FONT}`}
    >
      <HeroRankKeyframes />
      <div className="mx-auto flex w-full max-w-140 items-center justify-between gap-3 px-4 pt-4">
        <Link
          to="/event/hero-rank"
          search={(previous) => previous}
          onClick={onHome}
          className={`${PILL} bg-(--hr-yellow)`}
        >
          <span aria-hidden="true">👊</span>
          {t('event.heroRank.frame.home')}
        </Link>
        <Link to="/" className={PILL}>
          <img
            src="/images/yris-logo.png"
            alt=""
            className="size-5 object-contain"
          />
          <span className="font-heading leading-none font-medium">YRIS</span>
          <span>
            {t('event.heroRank.frame.toYris')}
            <span aria-hidden="true"> →</span>
          </span>
        </Link>
      </div>
      {/* 셸이 이미 <main>을 두르므로 여기서는 div다. */}
      <div className="mx-auto flex w-full max-w-140 flex-1 flex-col px-4 py-5">
        {children}
      </div>
      <footer className="mx-auto flex w-full max-w-140 flex-col gap-1 px-4 pt-2 pb-8 text-[11px] leading-normal font-bold text-(--hr-ink-soft)">
        <p>{t('event.heroRank.frame.credit')}</p>
        <p lang="ja" className="font-medium">
          {ONE_PUNCH_MAN_RIGHTS}
        </p>
        <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
          <img src={TMDB_LOGO_SRC} alt="TMDB" className="h-3 w-auto" />
          <p lang="en" className="font-medium">
            {TMDB_NOTICE}
          </p>
        </div>
        <p className="font-medium">{t('event.heroRank.frame.disclaimer')}</p>
      </footer>
      <EventNoticeRoom />
    </div>
  )
}
