import { browser } from 'wxt/browser'
import type { Browser } from 'wxt/browser'
import { getBackgroundToken, startTokenManager } from '@/lib/auth/token-manager'
import { startPanelPresence } from '@/lib/panel-presence'
import { openTabPanel } from '@/lib/tab-panel'
import { startVisitorCookieKeeper } from '@/lib/visitor-cookie'

/**
 * 서비스 워커가 뜰 때 하는 일(SPEC-FDH-234-ext-shell §3.1 `background.ts`) — 토큰 관리 시작,
 * 쿠키 감시, `auth/get-token` 처리, 패널 포트, `setPanelBehavior`와 툴바 아이콘 클릭, 방문자 번호 쿠키 발급 보충.
 *
 * 입구 파일(`entrypoints/background.ts`)은 WXT가 입구로 읽어 옆에 테스트를 둘 수 없으므로,
 * 하는 일은 여기 두고 입구는 이 함수만 부른다. 돌려준 함수는 시험에서 처리기를 걷는 데 쓴다.
 */
export function startBackground(): () => void {
  // 툴바 아이콘 클릭 = 패널 열기(ARCH §3). 패널을 켠 탭은 크롬이 여닫는다. 아직 켜지 않은 탭은
  // 크롬이 대신 `action.onClicked`를 보내므로 그 탭에만 켜고 연다 — 짝지은 방이 없으면 P00이다.
  void browser.sidePanel.setPanelBehavior({ openPanelOnActionClick: true })
  const handleActionClick = (tab: Browser.tabs.Tab) => {
    if (tab.id !== undefined) openTabPanel(tab.id)
  }
  browser.action.onClicked.addListener(handleActionClick)
  const stopTokenManager = startTokenManager()
  const stopVisitorCookieKeeper = startVisitorCookieKeeper(getBackgroundToken)
  const stopPanelPresence = startPanelPresence()
  return () => {
    browser.action.onClicked.removeListener(handleActionClick)
    stopVisitorCookieKeeper()
    stopTokenManager()
    stopPanelPresence()
  }
}
