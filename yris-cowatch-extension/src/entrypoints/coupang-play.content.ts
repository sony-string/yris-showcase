import { defineContentScript } from 'wxt/utils/define-content-script'
// [비공개] 쿠팡플레이 플레이어 구현은 플랫폼 내부 구현이라 공개 저장소에서 제외했습니다.
import { coupangPlayPlatform } from '@/player/coupang-play-platform'
import { startPlayerAdapter } from '@/player/index'

/**
 * 쿠팡플레이 탭 스크립트 입구(cowatch-extension#66 계약 §8 — TVING 입구 `tving.content.ts` 그대로). 확장 격리
 * 공간·맨 위 프레임·`document_idle`. 페이지 공간(MAIN world) 스크립트는 두지 않는다 — 쿠팡플레이는 맨 위
 * 문서의 표준 `<video>`(video.js)로 읽고 옮긴다(11-17 실측).
 *
 * 탭 통로의 탭 쪽 끝(`onPanelConnect`, `lib/tab-channel.ts`)은 플레이어 어댑터가 이 입구에서 받는다.
 */
export default defineContentScript({
  matches: ['https://www.coupangplay.com/*'],
  runAt: 'document_idle',
  main(ctx) {
    // 이 스크립트가 무효가 되면(확장 갱신 등) 캡처 리스너·타이머를 뗀다.
    ctx.onInvalidated(startPlayerAdapter(coupangPlayPlatform))
  },
})
