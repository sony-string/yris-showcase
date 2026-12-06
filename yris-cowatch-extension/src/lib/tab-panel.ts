import { browser } from 'wxt/browser'

/**
 * 탭 전용 패널. 패널은 탭 하나에만 붙는다 — 다른 탭으로 옮기면 숨고 돌아오면 다시 보이며, 숨은
 * 동안에도 패널 문서는 살아 있다(실측). 전역 패널은 두지 않는다(`wxt.config.ts`) — 한 번 열린
 * 전역 패널은 탭별로 숨길 수 없다.
 *
 * 패널 문서에는 자기가 붙은 탭을 묻는 API가 없어 주소로 받는다.
 */

const PANEL_PAGE = 'sidepanel.html'
const TAB_ID_PARAM = 'tabId'

/**
 * 백그라운드 — 그 탭에 패널을 켜고 연다. 크롬은 클릭 활성화를 처리기의 동기 구간과 거기서 부른
 * 확장 API 콜백 한 단계까지만 인정한다(프로미스로 기다리거나 콜백이 두 단계면 거절 — 실측).
 * 실패는 기록만 남긴다 — 툴바 아이콘과 「패널 다시 열기」가 남는다(SD-14).
 */
export function openTabPanel(tabId: number): void {
  const warn = (error: unknown) =>
    console.warn('[yris] 패널을 열지 못했다', error)
  try {
    // 켜기를 기다리지 않는다 — 기다리면 활성화가 끊긴다. 크롬은 두 호출을 보낸 순서대로 처리한다.
    void Promise.resolve(
      browser.sidePanel.setOptions({
        tabId,
        path: `${PANEL_PAGE}?${TAB_ID_PARAM}=${tabId}`,
        enabled: true,
      }),
    ).catch(warn)
    void Promise.resolve(browser.sidePanel.open({ tabId })).catch(warn)
  } catch (error) {
    warn(error)
  }
}

/** 패널 — 이 패널이 붙은 탭. 주소에 없으면 `null`. */
export function readPanelTabId(): number | null {
  const value = new URLSearchParams(location.search).get(TAB_ID_PARAM)
  return value !== null && /^\d+$/.test(value) ? Number(value) : null
}
