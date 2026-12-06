import type { ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { SAITAMA_TOTAL } from './hero-rank-data'
import { CARD } from './hr-theme'

interface SaitamaCompareProps {
  total: number
  /** 카드 끝에 이어 붙일 「다음 이야기」(가이드·같이보기 링크). */
  children?: ReactNode
}

/** 『원펀맨』 공식 그림(TMDB)에서 잘라 낸 사이타마 얼굴. 출처는 화면 맨 아래 출처 줄에 있다. */
const SAITAMA_SRC = '/images/event/hero-rank/hero-saitama.webp'

/**
 * 사이타마와 비교 — 원작에서 사이타마가 받은 입회 시험 점수(71점)와 내 총점을 나란히 놓고, 이겼는지·같은지·
 * 얼마나 모자란지 한 줄로 알려 준다. 아래에 사이타마가 왜 71점이었는지(체력 만점·필기 겨우 통과) 한 줄, 그리고
 * 카드 끝에 원작으로 잇는 「다음 이야기」(`children`).
 */
export function SaitamaCompare({ total, children }: SaitamaCompareProps) {
  const { t } = useTranslation()
  const gap = Math.round((total - SAITAMA_TOTAL) * 10) / 10
  const verdict =
    gap > 0
      ? t('event.heroRank.saitama.win', { gap })
      : gap === 0
        ? t('event.heroRank.saitama.tie')
        : t('event.heroRank.saitama.lose', { gap: -gap })

  return (
    <section
      aria-labelledby="hero-rank-saitama"
      className={`${CARD} flex flex-col gap-4 px-5 py-5`}
    >
      <h2 id="hero-rank-saitama" className="text-lg font-black">
        {t('event.heroRank.saitama.title')}
      </h2>
      <div className="flex items-center gap-4">
        <img
          src={SAITAMA_SRC}
          alt={t('event.heroRank.saitama.name')}
          width={96}
          height={96}
          loading="lazy"
          className="size-24 shrink-0 rounded-2xl border-[3px] border-(--hr-ink) object-cover shadow-[3px_3px_0_var(--hr-ink)]"
        />
        <dl className="grid flex-1 grid-cols-2 gap-2 text-center">
          <div className="rounded-xl border-2 border-(--hr-ink) bg-(--hr-paper) py-2">
            <dt className="text-xs font-black text-(--hr-ink-soft)">
              {t('event.heroRank.saitama.name')}
            </dt>
            <dd className="text-2xl font-black">
              {t('event.heroRank.result.total', { total: SAITAMA_TOTAL })}
            </dd>
          </div>
          <div
            className={`rounded-xl border-2 border-(--hr-ink) py-2 ${gap >= 0 ? 'bg-(--hr-yellow)' : 'bg-(--hr-paper)'}`}
          >
            <dt className="text-xs font-black text-(--hr-ink-soft)">
              {t('event.heroRank.saitama.me')}
            </dt>
            <dd className="text-2xl font-black">
              {t('event.heroRank.result.total', { total })}
            </dd>
          </div>
        </dl>
      </div>
      <p className="text-base font-black break-keep">{verdict}</p>
      <p className="text-xs font-bold break-keep text-(--hr-ink-soft)">
        {t('event.heroRank.saitama.note')}
      </p>
      {children}
    </section>
  )
}
