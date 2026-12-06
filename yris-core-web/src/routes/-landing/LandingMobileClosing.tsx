import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { track } from '@/lib/analytics'
import { CatalogWall } from './CatalogWall'
import { landingButtonClass } from './landing-accent'
import { LANDING_CONTAINER } from './landing-layout'
import { LandingChoice } from './LandingChoice'
import { LandingHeading } from './LandingHeading'
import { Reveal } from './Reveal'
import { useLandingPosters } from './use-landing-posters'

/**
 * 모바일 마무리 — PC의 두 갈래 대신 가이드 갈래 하나만 선다(`useLandingMobile`).
 *
 * 제목은 두 기능을 고르는 말이 아니라 작품을 고르는 말이다. 갈래는 PC 마무리의 가이드 갈래와 같은 부품이고
 * 가이드가 있는 작품 포스터가 흐른다. 같이보기 줄이 없어 PC처럼 같이보기 목록 작품을 뒤로 미루지 않고 작품
 * 목록(`GET /v1/anime`) 순서 그대로 쓴다 — 같이보기 작품 목록은 부르지 않는다. 같이보기는 이 뒤 맨 끝 카드(`CowatchMobileBonus`)가 말한다.
 */
export function LandingMobileClosing() {
  const { t } = useTranslation()
  const { withGuide, isPending } = useLandingPosters()
  const posters = withGuide.filter((anime) => anime.coverAssetUrl !== null)

  return (
    <section
      id="closing"
      aria-labelledby="closing-title"
      className="bg-body relative isolate scroll-mt-4"
    >
      <div
        className={`${LANDING_CONTAINER} flex flex-col gap-8 py-20 lg:gap-12 lg:py-24`}
      >
        <Reveal>
          <LandingHeading
            titleId="closing-title"
            title={t('landing.mobile.closingTitle')}
          />
        </Reveal>
        <div className="flex flex-col gap-4">
          <Reveal delay={100} className="flex">
            <LandingChoice
              chapter="guide"
              number="01"
              name={t('landing.chapter.guide.name')}
              note={t('landing.closing.guide.note')}
              className="w-full"
              action={
                <Link
                  to="/anime"
                  className={landingButtonClass()}
                  onClick={() =>
                    track('landing_cta_click', { cta_id: 'closing_guide' })
                  }
                >
                  {t('landing.common.ctaGuide')}
                </Link>
              }
            >
              <CatalogWall posters={posters} isPending={isPending} />
            </LandingChoice>
          </Reveal>
        </div>
      </div>
    </section>
  )
}
