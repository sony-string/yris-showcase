import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { track } from '@/lib/analytics'
import { CowatchFootnote } from './CowatchFootnote'
import { HeroCowatchFigure } from './HeroCowatchFigure'
import { HeroDoor } from './HeroDoor'
import { HeroGuideFigure } from './HeroGuideFigure'
import { landingButtonClass } from './landing-accent'
import { LANDING_CONTAINER } from './landing-layout'
import { LandingHeading } from './LandingHeading'
import { Reveal } from './Reveal'

/**
 * 표지 — 페이지의 유일한 h1과 기능 문 두 개(`temp/landing/RESTRUCTURE.md` §2 표지).
 *
 * h1은 대구 하나로 두 기능 이름과 쓰는 상황을 말한다(두 기능을 한 문장에 묶는 유일한 곳). 따로 선 리드 없이
 * 그 아래 번호 붙은 문이 01 가이드(밝은 면) · 02 같이보기(어두운 면) 순으로 쌓인다 — 「기능이 둘」은 두 문이
 * 말하고(R10 R1), 아래 챕터 순서와 면의 밝기를 미리 보여 주는 목차다. 제목과 문 사이 간격은 마무리의 제목과
 * 두 갈래 사이와 같다. 문마다 서비스로 가는 CTA 하나(「가이드 둘러보기」「같이보기 둘러보기」)가 있고, 한 문은
 * 자기 기능만 말한다. 같이보기 문은 「넷플릭스」 대신
 * 「OTT*」라고 쓰고 글 열 맨 아래에 「* 넷플릭스·TVING·쿠팡플레이를 지원해요.」 각주를 둔다.
 *
 * 문은 진입 연출 없이 바로 선다 — 같이보기 문의 재생 화면이 표지의 가장 큰 그림(LCP)이다.
 * 바탕은 회색 면이다 — 밝은 문(셸 면)과 어두운 문(화면 면)이 라이트·다크 모두 바탕과 갈린다.
 */
export function LandingHero() {
  const { t } = useTranslation()

  return (
    <section
      id="hero"
      aria-labelledby="hero-title"
      className="bg-body relative isolate scroll-mt-4"
    >
      <div
        className={`${LANDING_CONTAINER} flex flex-col gap-8 pt-10 pb-20 lg:gap-12 lg:pt-14 lg:pb-24`}
      >
        <Reveal>
          <LandingHeading
            as="h1"
            titleId="hero-title"
            title={t('landing.hero.title')}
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
          <HeroDoor
            chapter="cowatch"
            number="02"
            name={t('landing.chapter.cowatch.name')}
            definition={t('landing.hero.cowatch.definition')}
            figure={<HeroCowatchFigure />}
            action={
              <Link
                to="/cowatch"
                className={landingButtonClass('screen')}
                onClick={() =>
                  track('landing_cta_click', { cta_id: 'hero_cowatch' })
                }
              >
                {t('landing.common.ctaCowatch')}
              </Link>
            }
            footnote={<CowatchFootnote surface="screen" />}
          />
        </div>
      </div>
    </section>
  )
}
