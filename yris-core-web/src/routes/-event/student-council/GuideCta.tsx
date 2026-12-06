import { useId } from 'react'
import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { useLanguage } from '@/hooks/use-language'
import type { Language } from '@/lib/i18n'
import { BODY_FONT, CARD, DISPLAY_FONT, FOCUS_RING, PRESS } from './sc-theme'

/** 공식 포스터(TMDB) — 표시 언어의 제목 로고가 든 판을 쓴다. 출처는 화면 맨 아래 출처 줄. */
const POSTER_SRC: Record<Language, string> = {
  ko: '/images/event/student-council/poster-ko-400.webp',
  en: '/images/event/student-council/poster-en-400.webp',
}

interface GuideCtaProps {
  /** 가이드를 여는 작품. */
  animeId: number
}

/**
 * Yris 안내 카드 — 결과 화면 맨 아래. 카드 전체가 작품 1화 가이드(`/anime/<작품>/guide/1/1`)로 가는 링크다.
 *
 * 왼쪽에 작품 공식 포스터(작은 2:3), 오른쪽에 「Yris에서 『작품』 1화 가이드 보기 →」와 한 줄 설명. 링크 이름은
 * 제목 줄이고 설명은 링크 설명으로 읽힌다. 포스터는 어떤 작품인지 보여 주는 장식이라 대체 텍스트를 비운다
 * (작품 이름은 제목 줄에 있다).
 */
export function GuideCta({ animeId }: GuideCtaProps) {
  const { t } = useTranslation()
  const language = useLanguage()
  const titleId = useId()
  const bodyId = useId()

  return (
    <Link
      to="/anime/$animeId/guide/$season/$episode"
      params={{ animeId, season: 1, episode: 1 }}
      aria-labelledby={titleId}
      aria-describedby={bodyId}
      className={`flex items-center gap-4 px-4 py-3.5 no-underline shadow-[5px_5px_0_var(--sc-blue)] ${CARD} ${FOCUS_RING} ${PRESS}`}
    >
      <img
        src={POSTER_SRC[language]}
        alt=""
        width={64}
        height={96}
        loading="lazy"
        decoding="async"
        draggable={false}
        className="h-24 w-16 shrink-0 rounded-[8px] border-2 border-(--sc-ink) bg-(--sc-paper) object-cover"
      />
      <span className="flex min-w-0 flex-col gap-1.5">
        <span
          id={titleId}
          className={`text-[19px] leading-[1.3] break-keep text-(--sc-pink) lg:text-[21px] ${DISPLAY_FONT}`}
        >
          {t('event.studentCouncil.guideCta.title')}
        </span>
        <span
          id={bodyId}
          className={`text-[14px] leading-[1.5] font-bold break-keep ${BODY_FONT}`}
        >
          {t('event.studentCouncil.guideCta.body')}
        </span>
      </span>
    </Link>
  )
}
