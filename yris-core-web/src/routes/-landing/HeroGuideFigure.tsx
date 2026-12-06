import { useTranslation } from 'react-i18next'
import { useLanguage } from '@/hooks/use-language'
import { track } from '@/lib/analytics'
import { useGuideJump } from './guide-jump'
import { LANDING_ACCENT } from './landing-accent'
import {
  AUTO_REVEAL_EPISODE,
  demoStillUrl,
  useLandingDemo,
} from './landing-demo'
import { LANDING_FROST } from './landing-layout'
import { LandingLockIcon } from './LandingIcon'

/** 그림에 놓는 마지막 회차 — 본 회차(3화) 바로 다음 칸 하나만 잠긴 채로 보여 준다. */
const LAST_FRAME = AUTO_REVEAL_EPISODE + 1

/**
 * 표지 가이드 문의 그림 — 「3화까지 봤을 때」의 작은 회차 띠.
 *
 * 1~3화는 실제 스틸, 4화는 서리 면에 자물쇠와 번호·제목만 있다(4화 스틸은 `<img>` 자체를 만들지 않는다).
 * 아래 줄은 3화 끝까지 보라로 찬 진행 막대와 「3화까지」 손잡이다 — 가이드 챕터의 회차 띠를 줄인 모양이다.
 * 보라는 이 막대 하나뿐이다. 칸 폭은 문 폭을 따라 줄어든다(가로 스크롤 없음).
 *
 * 칸마다 단추다 — 누르면 아래 01 가이드 챕터의 경계 데모로 내려가 1화부터 그 회차까지 저절로 연다
 * (`guide-jump.ts`). 잠긴 4화를 누르면 저절로 보여 줘도 되는 3화까지만 열고, 4화는 데모의 「4화도 봤어요?」
 * 단추가 맡는다. 누를 때마다 `landing_cta_click`(`hero_guide_episode`)을 보낸다.
 */
export function HeroGuideFigure() {
  const { t } = useTranslation()
  const language = useLanguage()
  const demo = useLandingDemo()
  const jump = useGuideJump()
  const frames = demo.episodes.filter((item) => item.episode <= LAST_FRAME)

  return (
    <figure className="flex h-full flex-col justify-center gap-4 px-6 pb-8 lg:py-8 lg:pr-8 lg:pl-0">
      <figcaption className="text-secondary lg:text-landing-label text-base font-bold break-keep">
        {t('landing.hero.guide.figure', {
          title: demo.title[language],
          n: AUTO_REVEAL_EPISODE,
        })}
      </figcaption>
      <ol className="grid grid-cols-4 gap-2">
        {frames.map((item) => {
          const isWatched = item.episode <= AUTO_REVEAL_EPISODE
          const still = isWatched ? demoStillUrl(demo, item.episode) : null

          function handleFrameClick() {
            track('landing_cta_click', { cta_id: 'hero_guide_episode' })
            jump?.(item.episode)
          }

          return (
            <li key={item.episode} className="flex min-w-0">
              <button
                type="button"
                disabled={jump === null}
                aria-label={t(
                  isWatched
                    ? 'landing.hero.guide.jump'
                    : 'landing.hero.guide.jumpLocked',
                  { n: item.episode },
                )}
                onClick={handleFrameClick}
                className="group focus-visible:outline-accent flex w-full min-w-0 cursor-pointer flex-col gap-1.5 rounded-sm text-left focus-visible:outline-2 focus-visible:outline-offset-2 disabled:cursor-default"
              >
                <span className="border-border bg-muted group-hover:outline-border-strong relative block aspect-video overflow-hidden rounded-sm border outline-offset-2 group-hover:outline-1 group-disabled:outline-0">
                  {still !== null && (
                    <img
                      src={still}
                      alt=""
                      loading="lazy"
                      decoding="async"
                      draggable={false}
                      className="absolute inset-0 size-full object-cover transition-transform duration-200 ease-out group-hover:scale-105 group-disabled:scale-100 motion-reduce:transition-none"
                    />
                  )}
                  {!isWatched && (
                    <span
                      className={`text-secondary text-landing-ui absolute inset-0 flex flex-col items-center justify-center gap-1 font-bold ${LANDING_FROST}`}
                    >
                      <LandingLockIcon className="size-4" />
                      <span className="hidden sm:inline">
                        {t('landing.strip.unwatched')}
                      </span>
                    </span>
                  )}
                </span>
                <span
                  className={`flex min-w-0 items-baseline gap-1.5 text-base ${isWatched ? 'text-primary' : 'text-secondary'}`}
                >
                  <span className="shrink-0 font-bold tabular-nums">
                    {t('landing.strip.episode', { n: item.episode })}
                  </span>
                  <span className="hidden truncate sm:inline">
                    {item.title[language]}
                  </span>
                </span>
              </button>
            </li>
          )
        })}
      </ol>
      <div
        aria-hidden
        className="bg-border relative mx-1 mt-1 h-1 rounded-full"
      >
        <span
          className={`absolute inset-y-0 left-0 w-3/4 rounded-full ${LANDING_ACCENT.watched.solid}`}
        />
        <span
          className={`text-on-accent absolute top-1/2 left-3/4 inline-flex h-7 -translate-1/2 items-center rounded-full px-3 text-base font-bold whitespace-nowrap tabular-nums ${LANDING_ACCENT.watched.solid}`}
        >
          {t('landing.hero.guide.upTo', { n: AUTO_REVEAL_EPISODE })}
        </span>
      </div>
    </figure>
  )
}
