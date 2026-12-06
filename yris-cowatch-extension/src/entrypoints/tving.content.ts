import { defineContentScript } from 'wxt/utils/define-content-script'
import { startPlayerAdapter } from '@/player/index'
// [비공개] TVING 플레이어 구현은 플랫폼 내부 구현이라 공개 저장소에서 제외했습니다.
import { tvingPlatform } from '@/player/tving-platform'

/**
 * TVING 탭 스크립트 입구(SPEC-FDH-409-extension §2.2 · §3.8 · ARCH-FDH-409 LD-6·LD-10). 확장 격리 공간·맨 위
 * 프레임·`document_idle`. 페이지 공간(MAIN world) 스크립트는 두지 않는다 — TVING은 표준 `<video>`로 읽고
 * 옮긴다.
 *
 * 탭 통로의 탭 쪽 끝(`onPanelConnect`, `lib/tab-channel.ts`)은 플레이어 어댑터가 이 입구에서 받는다.
 */
export default defineContentScript({
  matches: ['https://www.tving.com/*'],
  runAt: 'document_idle',
  main(ctx) {
    // 이 스크립트가 무효가 되면(확장 갱신 등) 캡처 리스너·타이머를 뗀다.
    ctx.onInvalidated(startPlayerAdapter(tvingPlatform))
  },
})
