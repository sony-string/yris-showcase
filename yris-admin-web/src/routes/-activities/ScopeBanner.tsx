import { Banner } from '@astryxdesign/core'
import { ACTIVITY_MESSAGES } from './messages'

/**
 * 범위 안내 배너 — 기록이 있든 없든, 세 서브 탭 아래 공통으로 선다(PRD FR-6 · SD-2).
 *
 * 이 화면이 담지 않는 조작이 무엇인지 화면이 스스로 밝혀, 없는 기록을 없다고 읽히게 한다.
 */
export function ScopeBanner() {
  return (
    <Banner
      status="info"
      title={ACTIVITY_MESSAGES.scopeBannerTitle}
      description={ACTIVITY_MESSAGES.scopeBannerBody}
    />
  )
}
