import { defineContentScript } from 'wxt/utils/define-content-script'
import { startPlayerAdapter } from '@/player/index'
// [비공개] 넷플릭스 플레이어 구현은 플랫폼 내부 구현이라 공개 저장소에서 제외했습니다.
import { netflixPlatform } from '@/player/netflix-platform'

/**
 * 넷플릭스 탭 스크립트 입구(SPEC-FDH-234-ext-shell §3.1 · §3.2). 확장 격리 공간·맨 위 프레임·
 * `document_idle`. 페이지 공간(MAIN world) 스크립트(FDH-280)는 [비공개] 공개 저장소에서 제외했습니다.
 *
 * 탭 통로의 탭 쪽 끝(`onPanelConnect`, `lib/tab-channel.ts`)은 ext-player가 이 입구에서 받는다.
 */
export default defineContentScript({
  matches: ['https://www.netflix.com/*'],
  runAt: 'document_idle',
  main(ctx) {
    // 플레이어 어댑터(SPEC-FDH-234-ext-player). 이 스크립트가 무효가 되면(확장 갱신 등) 캡처
    // 리스너·타이머를 뗀다 — 떼지 않아도 통로가 끊겨 표가 비어 통과시킨다(ext-player §8).
    ctx.onInvalidated(startPlayerAdapter(netflixPlatform))
  },
})
