import { browser } from 'wxt/browser'
import type { Browser } from 'wxt/browser'
import { getRejoinWait } from '@/lib/handoff/rejoin-wait'
import { isWatchUrl } from '@/lib/ott/providers'
import { hasPlayed } from '@/lib/player-channel'
import { detachAndForget } from '@/lib/room/close-room'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'

/**
 * 재생 화면을 떠나면 방을 나간다. 영상을 한 번 찾은 탭이 어느 OTT의 재생 화면(넷플릭스 `/watch/<번호>`·
 * TVING `/player/E<번호>`·`/player/M<번호>`, 쿠팡플레이 `/play/<UUID>/episode`, `lib/ott/providers.ts`) 밖 — OTT 홈·작품 소개·다른 사이트 — 으로 가면 사용자가
 * 플레이어를 닫은 것으로 본다. 방 짝을 지우고 패널을
 * 닫는다 — 패널 문서가 닫히며 실시간 연결도 끊긴다(넷플릭스 탭을 닫은 것과 같다).
 *
 * 영상을 찾기 전(예비 탭·회차를 막 연 중·로그인·프로필 화면)에는 닫지 않는다 — 그때는 못 찾음 안내가
 * 남는다. 회차 바꾸기·새로 읽기는 주소가 재생 화면이라 그대로다.
 *
 * 회원 ↔ 비회원으로 바뀌어 연 방 목록은 비었지만 짝을 남겨 다시 참여를 기다리는 중(`rejoin-wait.ts`)이어도
 * 같다 — 바뀌기 전에 이 탭에서 영상을 찾았으면 남긴 짝을 지우고 패널을 닫는다.
 */

/** 이 패널이 붙은 탭을 지켜본다(`usePanelStartup`). `close`는 시험에서 바꾼다. */
export function startLeavePlayer(
  tabId: number | null,
  close: () => void = () => window.close(),
): () => void {
  if (tabId === null) return () => {}

  // host 권한이 없는 주소(다른 사이트)는 `tab.url`이 오지 않는다 — 재생 화면 밖으로 본다.
  const handleUpdated = (
    updatedTabId: number,
    _changeInfo: unknown,
    tab: Browser.tabs.Tab,
  ) => {
    if (updatedTabId !== tabId || isWatchUrl(tab.url)) return
    const rooms = useOpenRoomsStore.getState().rooms
    const wait = getRejoinWait()
    const waitPlayed = wait?.played === true
    if (!rooms.some((room) => hasPlayed(room.roomId)) && !waitPlayed) return
    browser.tabs.onUpdated.removeListener(handleUpdated)
    for (const room of rooms) detachAndForget(room.roomId)
    if (waitPlayed) detachAndForget(wait.roomId)
    close()
  }

  browser.tabs.onUpdated.addListener(handleUpdated)
  return () => browser.tabs.onUpdated.removeListener(handleUpdated)
}
