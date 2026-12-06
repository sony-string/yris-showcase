import type { ReactNode, Ref } from 'react'
import { useTranslation } from 'react-i18next'
import { FriendResultCard } from './FriendResultCard'
import type { SharedResult } from './hero-rank-data'
import { BUTTON_PRIMARY, CARD } from './hr-theme'

interface HeroRankIntroProps {
  /** 공유 주소로 들어온 친구의 결과 — 있으면 시작 버튼 위에 「친구는 ○급」 카드를 띄운다. */
  friend: SharedResult | null
  onStart: () => void
  /** 시작 버튼 — 설문 공지가 이 버튼을 덮지 않게 자리를 본다(`useEventNoticeSnackbar`). */
  startButtonRef?: Ref<HTMLButtonElement>
  /** 참여자 한마디(목록만) — 시험을 보기 전에도 먼저 본 사람들의 등급과 한마디를 볼 수 있다. */
  comments: ReactNode
}

/** 표지 그림 — 『원펀맨』 공식 배경 그림(TMDB). 출처는 화면 맨 아래 출처 줄에 있다. */
const COVER_SRC = '/images/event/hero-rank/cover-backdrop.webp'

/** 표지 아래 얼굴 줄 — 『원펀맨』 공식 그림(TMDB)에서 잘라 낸 히어로들. */
const HEROES = ['saitama', 'genos', 'bang', 'atomic'] as const

const EXAMS = [
  { icon: '👊', key: 'punch' },
  { icon: '⚡', key: 'reaction' },
  { icon: '🦘', key: 'jump' },
  { icon: '↔️', key: 'side' },
  { icon: '📝', key: 'written' },
] as const

/**
 * 표지 — 공식 배경 그림 위에 깜빡이는 「괴인 출현 경보」와 「히어로 협회 입회 시험」, 그 아래 히어로 얼굴 줄,
 * 카드에 시험 다섯 가지와 시작 버튼, 그 아래 참여자 한마디(목록만). 친구가 보낸 주소로 들어오면 친구 결과 카드를
 * 시작 버튼 위에 둔다.
 */
export function HeroRankIntro({
  friend,
  onStart,
  startButtonRef,
  comments,
}: HeroRankIntroProps) {
  const { t } = useTranslation()

  return (
    <div className="flex flex-col gap-5">
      <div className="relative overflow-hidden rounded-3xl border-[3px] border-(--hr-ink) shadow-[6px_6px_0_var(--hr-ink)]">
        <img
          src={COVER_SRC}
          alt=""
          width={1280}
          height={720}
          className="aspect-video w-full object-cover"
        />
        <span className="absolute top-3 left-3 flex items-center gap-1.5 rounded-full border-2 border-(--hr-ink) bg-(--hr-red) px-3 py-1 text-xs font-black text-white">
          <span
            aria-hidden="true"
            className="size-2 animate-[hr-blink_0.8s_ease-in-out_infinite] rounded-full bg-white motion-reduce:animate-none"
          />
          {t('event.heroRank.intro.alert')}
        </span>
        <div className="absolute inset-x-0 bottom-0 flex flex-col gap-1 bg-gradient-to-t from-black/85 via-black/50 to-transparent px-5 pt-16 pb-5 text-white">
          <p className="text-sm font-black text-(--hr-yellow)">
            {t('event.heroRank.intro.eyebrow')}
          </p>
          <h1 className="text-4xl leading-tight font-black break-keep [text-shadow:3px_3px_0_var(--hr-red)]">
            {t('event.heroRank.intro.title')}
          </h1>
        </div>
      </div>
      <div className="flex items-center justify-center gap-3">
        <ul className="flex -space-x-3">
          {HEROES.map((hero, index) => (
            <li key={hero}>
              <img
                src={`/images/event/hero-rank/hero-${hero}.webp`}
                alt=""
                width={48}
                height={48}
                style={{ animationDelay: `${index * 0.1}s` }}
                className="size-12 animate-[hr-pop_0.4s_ease-out_both] rounded-full border-[3px] border-(--hr-ink) object-cover motion-reduce:animate-none"
              />
            </li>
          ))}
        </ul>
        <p className="text-sm font-black">{t('event.heroRank.intro.heroes')}</p>
      </div>
      <section className={`${CARD} flex flex-col gap-5 px-5 py-6`}>
        <p className="text-base leading-relaxed font-bold break-keep">
          {t('event.heroRank.intro.lead')}
        </p>
        <ol className="grid grid-cols-1 gap-2 sm:grid-cols-2">
          {EXAMS.map(({ icon, key }, index) => (
            <li
              key={key}
              className="flex items-center gap-3 rounded-2xl border-2 border-(--hr-ink) bg-(--hr-paper) px-3 py-2.5 shadow-[2px_2px_0_var(--hr-ink)]"
            >
              <span
                aria-hidden="true"
                className="flex size-10 items-center justify-center rounded-full border-2 border-(--hr-ink) bg-(--hr-yellow) text-xl"
              >
                {icon}
              </span>
              <span className="text-sm font-black">
                {index + 1}. {t(`event.heroRank.${key}.title`)}
              </span>
            </li>
          ))}
        </ol>
        <p className="text-xs font-bold text-(--hr-ink-soft)">
          {t('event.heroRank.intro.device')}
        </p>
        {friend !== null && <FriendResultCard friend={friend} />}
        <button
          ref={startButtonRef}
          type="button"
          onClick={onStart}
          className={BUTTON_PRIMARY}
        >
          {t('event.heroRank.intro.start')}
        </button>
      </section>
      {comments}
    </div>
  )
}
