import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { track } from '@/lib/analytics'
import { CowatchFootnote } from './CowatchFootnote'
import { CowatchStoreLink } from './CowatchStoreLink'
import { landingButtonClass } from './landing-accent'
import { LANDING_CONTAINER } from './landing-layout'
import { LandingHeading } from './LandingHeading'
import { PartyPlayerDemo } from './PartyPlayerDemo'
import { Reveal } from './Reveal'

const MARK_ID = 'cowatch-mark'
const TITLE_ID = 'cowatch-title'

/**
 * 같이보기 챕터(02) — 챕터 전체가 라이트·다크 모두 어두운 「극장」 면이다(풀블리드). 혼자 읽어도 끝나는
 * 한 덩어리로, 가이드 챕터의 말(본 회차·스포일러)과 그림(회차 띠)을 쓰지 않는다. accent는 코랄뿐이다.
 *
 * 따로 선 챕터 머리 띠가 없다 — 플레이어 + 패널 데모(`#cowatch-panel`)의 제목 줄에 「02 같이보기」 표식이 붙고
 * 그 제목이 챕터 h2다. 머리는 마무리처럼 그림 바로 위에 쌓인다. 쓰는 상황은 표지 제목이
 * 말한다. 리드 두 문장이 「PC 크롬」 조건과 재생 맞추기(방장 위치 기준 · 3초 넘게 벌어지면 「동기화」 · 방장이
 * 멈추거나 다음 화로 넘기면 다 같이 따라감)를 말한다 — 따로 싱크 데모를 두지 않는다(R10 K2).
 *
 * 순서: 머리 → 플레이어 데모 → CTA 줄(로비로 가는 「같이 볼 방 찾기」 + 크롬 웹 스토어 설치 링크 + 안내 한 줄).
 * 활동 수치·확장 프로그램 고지는 페이지 맨 끝 고지 모음(`LandingNotes`)이 단다.
 *
 * 문구는 「넷플릭스」 대신 「OTT」라고 쓰고, 챕터 h2의 「OTT*」에 단 각주(「* 넷플릭스·TVING·쿠팡플레이를 지원해요.」)를
 * 리드 바로 아래 둔다 — 챕터 안 나머지 「OTT」에는 별표를 다시 달지 않는다.
 */
export function CowatchChapter() {
  const { t } = useTranslation()

  return (
    <section
      id="cowatch"
      aria-labelledby={`${MARK_ID} ${TITLE_ID}`}
      className="bg-landing-screen text-on-landing-screen relative isolate scroll-mt-4"
    >
      <div
        className={`${LANDING_CONTAINER} flex flex-col gap-8 py-20 lg:gap-10 lg:py-24`}
      >
        <div
          id="cowatch-panel"
          className="flex scroll-mt-4 flex-col gap-8 lg:gap-12"
        >
          <Reveal className="flex flex-col gap-3">
            <LandingHeading
              as="h2"
              surface="screen"
              titleId={TITLE_ID}
              mark={{
                number: '02',
                name: t('landing.chapter.cowatch.name'),
                id: MARK_ID,
              }}
              title={t('landing.cowatch.panel.title')}
              lead={t('landing.cowatch.panel.lead')}
            />
            <CowatchFootnote surface="screen" />
          </Reveal>
          <PartyPlayerDemo />
        </div>
        <Reveal className="flex flex-col items-start gap-5 lg:gap-6">
          <div className="flex flex-col items-start gap-3 sm:flex-row sm:flex-wrap sm:items-center sm:gap-5">
            <Link
              to="/cowatch"
              className={landingButtonClass('screen')}
              onClick={() =>
                track('landing_cta_click', { cta_id: 'chapter_cowatch' })
              }
            >
              {t('landing.cowatch.cta.label')}
            </Link>
            <CowatchStoreLink look="button" />
            <p className="text-on-landing-screen-muted lg:text-landing-label text-base break-keep">
              {t('landing.cowatch.cta.note')}
            </p>
          </div>
        </Reveal>
      </div>
    </section>
  )
}
