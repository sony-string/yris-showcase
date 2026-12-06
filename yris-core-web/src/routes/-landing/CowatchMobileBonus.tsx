import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { track } from '@/lib/analytics'
import { CowatchFootnote } from './CowatchFootnote'
import { HeroCowatchFigure } from './HeroCowatchFigure'
import { HeroDoor } from './HeroDoor'
import { landingButtonClass } from './landing-accent'
import { LANDING_CONTAINER } from './landing-layout'
import { LandingNotes } from './LandingNotes'
import { Reveal } from './Reveal'

/**
 * 모바일 랜딩 맨 끝 같이보기 카드(`#cowatch`) — PC의 02 같이보기 챕터·표지 문·마무리 갈래를 대신한다.
 *
 * 가이드 이야기를 다 한 뒤 PC 표지의 02 같이보기 문을 그대로 세운다(정의·재생 화면 그림·「OTT*」 각주). 버튼은 로비로 가는 「같이보기 둘러보기」 하나다. 크롬 웹 스토어
 * 링크는 모바일에서 설치할 수 없어 두지 않는다. 그림은 페이지 끝에 있어 먼저 받지 않는다.
 *
 * 표지 문 아래 띠(`HeroCowatchNote`)가 이 카드로 내려온다. 카드 아래에 모바일 랜딩의 고지 모음(`LandingNotes`)이 붙는다.
 */
export function CowatchMobileBonus() {
  const { t } = useTranslation()

  return (
    <section
      id="cowatch"
      aria-labelledby="hero-door-cowatch"
      className="bg-body relative isolate scroll-mt-4"
    >
      <div
        className={`${LANDING_CONTAINER} flex flex-col gap-4 pb-20 lg:pb-24`}
      >
        <Reveal className="flex flex-col gap-4">
          <HeroDoor
            chapter="cowatch"
            number="02"
            name={t('landing.chapter.cowatch.name')}
            definition={t('landing.hero.cowatch.definition')}
            figure={<HeroCowatchFigure isPriority={false} />}
            action={
              <Link
                to="/cowatch"
                className={landingButtonClass('screen')}
                onClick={() =>
                  track('landing_cta_click', { cta_id: 'bonus_cowatch' })
                }
              >
                {t('landing.common.ctaCowatch')}
              </Link>
            }
            footnote={<CowatchFootnote surface="screen" />}
          />
        </Reveal>
        <LandingNotes items={['scenes', 'works', 'contact']} />
      </div>
    </section>
  )
}
