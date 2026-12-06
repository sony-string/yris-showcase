import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { track } from '@/lib/analytics'
import { storeUrl } from '@/lib/cowatch-extension-update'
import { CatalogWall } from './CatalogWall'
import { CowatchFootnote } from './CowatchFootnote'
import { CowatchSceneMarquee } from './CowatchSceneMarquee'
import { CowatchStoreLink } from './CowatchStoreLink'
import { landingButtonClass } from './landing-accent'
import { LANDING_CONTAINER } from './landing-layout'
import { LandingChoice } from './LandingChoice'
import { LandingHeading } from './LandingHeading'
import { LandingNotes } from './LandingNotes'
import { Reveal } from './Reveal'
import { useCatalogPosters } from './use-catalog-posters'

/**
 * 마무리 — 「둘 중 무엇부터 해 볼까요?」 두 갈래(`temp/landing/RESTRUCTURE.md` §2 마무리 · R3 (4) · R6 · R7).
 *
 * 제목이 홀로 서고(옆 장식 없음), 그 아래 두 갈래가 같은 폭·같은 높이·같은 짜임(번호·이름 → 한 문장 → 흐르는
 * 줄 → CTA 줄)으로 나란히 선다(좁은 화면은 가이드 → 같이보기로 쌓인다). 가이드 갈래의 CTA 줄은 버튼 하나뿐이다. 가이드 갈래는 밝은 면에 가이드가
 * 있는 작품의 세로 포스터가 왼쪽으로, 같이보기 갈래는 어두운 면에 같이보기 작품 목록의 작품 회차 장면(가로
 * 16:9, `CowatchSceneMarquee`)이 오른쪽으로 천천히 흐른다(`use-catalog-posters.ts` · `PosterMarquee`). 장면
 * 그림의 높이가 포스터 높이와 같아 두 줄 높이가 같다. 같이보기 목록을 받기 전·못 받았을 때는 정적 장면 전부가
 * 링크 없이 흐른다. 갈래마다 자기 기능만 말한다. 같이보기 갈래의 CTA 옆은 조건 글자 「PC 크롬에서」 대신
 * 크롬 웹 스토어 아이콘이 붙은 「PC 크롬에 확장 설치」 링크(`CowatchStoreLink`, 새 탭)가 선다(R9).
 *
 * 같이보기 갈래 문장의 「OTT*」 각주는 갈래 상자 밖 바로 아래에 둔다 — 상자 안에 넣으면 두 갈래의 CTA 줄이
 * 어긋난다. 회색 면 위에 두어 밝은 갈래와 어두운 갈래가 라이트·다크 모두 바탕과 갈린다.
 */
export function LandingClosing() {
  const { t } = useTranslation()
  const posters = useCatalogPosters()
  // 같이보기 장면 줄은 가이드 줄이 서 있거나 기다리는 동안만 세운다 — 작품 목록이 실패해 가이드 줄이 없으면
  // 두 갈래가 같이 줄 없이 서서 높이가 맞는다.
  const hasCowatchRow = posters.isGuidePending || posters.guide.length > 0
  const hasStoreLink = storeUrl() !== null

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
            title={t('landing.closing.title')}
          />
        </Reveal>
        <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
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
              <CatalogWall
                posters={posters.guide}
                isPending={posters.isGuidePending}
              />
            </LandingChoice>
          </Reveal>
          <Reveal delay={200} className="flex">
            <LandingChoice
              chapter="cowatch"
              number="02"
              name={t('landing.chapter.cowatch.name')}
              note={t('landing.closing.cowatch.note')}
              condition={t('landing.closing.cowatch.condition')}
              // 스토어 주소(확장 ID)가 있으면 조건 「PC 크롬에서」 자리에 아이콘 붙은 설치 링크가 선다.
              secondaryAction={
                hasStoreLink ? (
                  <CowatchStoreLink look="text" className="inline-flex" />
                ) : undefined
              }
              className="w-full"
              action={
                <Link
                  to="/cowatch"
                  className={landingButtonClass('screen')}
                  onClick={() =>
                    track('landing_cta_click', { cta_id: 'closing_cowatch' })
                  }
                >
                  {t('landing.common.ctaCowatch')}
                </Link>
              }
            >
              {hasCowatchRow && (
                <CowatchSceneMarquee links={posters.cowatchLinks} />
              )}
            </LandingChoice>
          </Reveal>
          <Reveal delay={200} className="lg:col-start-2">
            <CowatchFootnote surface="default" />
          </Reveal>
          {/* PC 랜딩의 고지 모음 — 페이지 맨 끝, 푸터 바로 위(`LandingNotes`). */}
          <Reveal delay={200} className="lg:col-span-2">
            <LandingNotes
              items={[
                'scenes',
                'works',
                'activity',
                'extension',
                'noStore',
                'contact',
              ]}
            />
          </Reveal>
        </div>
      </div>
    </section>
  )
}
