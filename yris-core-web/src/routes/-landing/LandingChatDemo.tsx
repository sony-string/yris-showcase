import { useTranslation } from 'react-i18next'
import { LandingChatDemoPanel } from './LandingChatDemoPanel'
import { LandingSection } from './LandingSection'
import { Reveal } from './Reveal'

/**
 * 가이드 챕터의 챗봇 데모(`#guide-ai`) — 경계 데모 다음에서 가이드 챗봇을 누르기만 해서 끝까지 써 보게 한다.
 *
 * 데모 패널이 가운데에 크게 먼저 서고 머리(제목 · 리드)는 그 아래에 붙는다(넓은 화면도 쌓는다). 패널은 작품 고르기
 * (말풍선 + 작품 캐러셀)만 담는 낮은 높이로 시작해, 작품을 고르면 실제 챗봇 패널 높이로 커진다. 대화는
 * 저장해 둔 문답이라 챗봇 API를 부르지 않는다(`useChatDemo`).
 */
export function LandingChatDemo() {
  const { t } = useTranslation()

  return (
    <LandingSection
      id="guide-ai"
      title={t('landing.guide.chat.title')}
      lead={t('landing.guide.chat.lead')}
      density="dense"
      tone="muted"
      isHeadBelow
    >
      <Reveal className="flex min-w-0 justify-center">
        <LandingChatDemoPanel />
      </Reveal>
    </LandingSection>
  )
}
