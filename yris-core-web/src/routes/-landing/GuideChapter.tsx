import { useTranslation } from 'react-i18next'
import { GuideGateAnime, GuideSpoilerGate } from './GuideSpoilerGate'
import { LandingChatDemo } from './LandingChatDemo'
import { LandingSection } from './LandingSection'
import { Reveal } from './Reveal'

const MARK_ID = 'guide-mark'
const SECTION_ID = 'guide-try'

/**
 * 가이드 챕터(01) — 밝은 「읽는 화면」 위에 보라 accent만 쓴다. 혼자 읽어도 끝나는 한 덩어리로, 가이드 하나만
 * 말한다(같이보기·넷플릭스 이야기는 이 챕터에 없다).
 *
 * 따로 선 챕터 머리 띠가 없다 — 첫 섹션(경계 데모)의 제목 줄에 「01 가이드」 표식이 붙고 그 제목이 챕터 h2다.
 * 챕터 영역 이름은 기능 이름 + h2다(「가이드 본 화까지만 보여요」). 쓰는 상황은 표지 제목이 말한다.
 *
 * 순서: 경계 데모(h2 「본 화까지만 보여요」 · 본 회차를 하나씩 눌러 여는 데모) → 챗봇 데모(h3 · 프리렌 1화
 * 기준으로 물어보는 `#guide-ai`) → 챕터 CTA(로그인하면 계속 쓰는 AI 둘은 CTA 옆 한 줄). 리드는 두지 않는다 —
 * 제목 한 줄과 바로 아래 데모가 말한다. 머리는 늘 자기 그림 곁에 붙는다(제목 줄 오른쪽에 작품 이름표를 끌어온다).
 *
 * 데모 작품은 랜딩이 고른 작품(`useLandingDemo` — 기본 장송의 프리렌)이고 인물·회차·요약은 운영 가이드 데이터
 * 원문이다(`demos/<작품>.ts`).
 */
export function GuideChapter() {
  const { t } = useTranslation()

  return (
    <section
      id="guide"
      aria-labelledby={`${MARK_ID} ${SECTION_ID}-title`}
      className="relative isolate scroll-mt-4"
    >
      <LandingSection
        id={SECTION_ID}
        level="h2"
        mark={{
          number: '01',
          name: t('landing.chapter.guide.name'),
          id: MARK_ID,
        }}
        density="dense"
        title={t('landing.guide.try.title')}
        headAside={<GuideGateAnime />}
        isPeek
      >
        <Reveal className="flex min-w-0 flex-col">
          <GuideSpoilerGate />
        </Reveal>
      </LandingSection>
      <LandingChatDemo />
    </section>
  )
}
