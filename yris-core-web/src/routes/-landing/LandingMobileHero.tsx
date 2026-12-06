import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { track } from '@/lib/analytics'
import { HeroDoor } from './HeroDoor'
import { HeroGuideFigure } from './HeroGuideFigure'
import { landingButtonClass } from './landing-accent'
import { LANDING_CONTAINER } from './landing-layout'
import { LandingHeading } from './LandingHeading'
import { LandingArrowDownIcon } from './LandingIcon'
import { Reveal } from './Reveal'

/**
 * 모바일 표지 — 가이드만 앞세운다(`useLandingMobile`). 모바일에서 같이보기는 채팅으로만 참여해서 문은
 * 01 가이드 하나만 서고, 그 아래 어두운 띠 한 줄(`HeroCowatchNote`)이 같이보기가 있다는 것만 알린다.
 *
 * h1도 가이드만 말한다. 가이드 문은 PC 표지와 같은 부품·같은 CTA다.
 */
export function LandingMobileHero() {
  const { t } = useTranslation()

  return (
    <section
      id="hero"
      aria-labelledby="hero-title"
      className="bg-body relative isolate scroll-mt-4"
    >
      <div
        className={`${LANDING_CONTAINER} flex flex-col gap-8 pt-10 pb-6 lg:gap-12 lg:pt-14 lg:pb-24`}
      >
        <Reveal>
          <LandingHeading
            as="h1"
            titleId="hero-title"
            title={t('landing.mobile.title')}
          />
        </Reveal>
        <div className="flex flex-col gap-4">
          <HeroDoor
            chapter="guide"
            number="01"
            name={t('landing.chapter.guide.name')}
            definition={t('landing.hero.guide.definition')}
            figure={<HeroGuideFigure />}
            action={
              <Link
                to="/anime"
                className={landingButtonClass()}
                onClick={() =>
                  track('landing_cta_click', { cta_id: 'hero_guide' })
                }
              >
                {t('landing.common.ctaGuide')}
              </Link>
            }
          />
          <HeroCowatchNote />
        </div>
      </div>
    </section>
  )
}

/**
 * 표지 가이드 문 아래 같이보기 안내 한 줄 — 페이지 맨 끝 같이보기 카드(`#cowatch`)로 내려가는 링크.
 *
 * PC 표지의 02 같이보기 문을 한 줄로 줄인 모양이다(어두운 화면 면 · 「02」 번호). 문보다 낮고 그림·버튼이
 * 없어 가이드 문보다 약하게 선다. 같은 페이지 안 이동이지만 모바일에서 같이보기를 궁금해하는 수를 보려고
 * `landing_cta_click`(`hero_cowatch_note`)으로 센다. 띠가 회색 바탕 위에 떠 있어 초점 링은 밝은 면 기준(잉크)이다.
 */
function HeroCowatchNote() {
  const { t } = useTranslation()

  return (
    <Link
      to="/landing"
      hash="cowatch"
      onClick={() =>
        track('landing_cta_click', { cta_id: 'hero_cowatch_note' })
      }
      className="bg-landing-screen border-landing-screen-edge text-on-landing-screen focus-visible:outline-accent flex min-h-14 items-center gap-3 rounded-lg border px-5 py-3 focus-visible:outline-2 focus-visible:outline-offset-2"
    >
      <span
        aria-hidden
        className="font-heading text-on-landing-screen-muted text-2xl leading-none font-bold tabular-nums"
      >
        02
      </span>
      <span className="flex-1 text-base font-bold break-keep">
        {t('landing.mobile.cowatchNote')}
      </span>
      <LandingArrowDownIcon className="size-4 shrink-0" />
    </Link>
  )
}
