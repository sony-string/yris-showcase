import { useEffect } from 'react'
import { browser } from 'wxt/browser'
import { usePanelSync } from '@/sync/engine/panel-sync'
import { getAccessToken } from '@/lib/auth/get-access-token'
import { startLanguageSync } from '@/lib/i18n'
import { connectPanelPresence } from '@/lib/panel-presence'
import { startLeavePlayer } from '@/lib/leave-player'
import { startNoticeSnackbar } from '@/lib/notice-snackbar'
import { startPlayerChannel } from '@/lib/player-channel'
import { readPanelTabId } from '@/lib/tab-panel'
import { startThemeSync } from '@/lib/theme'
import { startRoomModule } from '@/lib/room/room-state'
import { getPanelRealtime } from '@/realtime/react'
import { useRoomPicker } from '@/hooks/use-room-picker'

/**
 * 패널이 열릴 때 한 번 하는 일(SPEC-FDH-234-ext-shell §2) — 계정 판정(`getAccessToken` 1회),
 * 다른 창의 언어·테마 따라가기, 방 상태(ext-room), 방별 플레이어 통로, 백그라운드 패널 포트, 방 고르기(ext-handoff),
 * 설문 공지 조회(core-web #237 — 다시 보일 때도 부른다). 닫힐 때 모두 걷는다.
 */
export function usePanelStartup(): void {
  // 싱크 결선(FDH-233) — 연 방 목록 알림·입장 스냅샷보다 먼저 걸려야 해서 맨 앞에 둔다.
  usePanelSync()
  // 방 고르기(LD-4)·멱등 입장 — ext-handoff.
  useRoomPicker()

  useEffect(() => {
    // 결과는 계정 상태 신호(`account`)로 온다. 로그인이 아니면 던지지만 여기선 볼 것이 없다.
    getAccessToken().catch(() => {})
    const stopLanguageSync = startLanguageSync()
    const stopThemeSync = startThemeSync()
    // ext-room은 playerChannel보다 먼저 연 방 목록을 구독한다 — 밀려난 방의 떼기가 통로 닫힘보다 먼저 나간다.
    const stopRoomModule = startRoomModule(getPanelRealtime())
    const stopPlayerChannel = startPlayerChannel()
    const stopLeavePlayer = startLeavePlayer(readPanelTabId())
    const stopNoticeSnackbar = startNoticeSnackbar()
    let stopPresence = () => {}
    let cancelled = false
    void browser.windows.getCurrent().then((window) => {
      if (cancelled || window.id === undefined) return
      stopPresence = connectPanelPresence(window.id)
    })

    return () => {
      cancelled = true
      stopLanguageSync()
      stopThemeSync()
      stopRoomModule()
      stopPlayerChannel()
      stopLeavePlayer()
      stopNoticeSnackbar()
      stopPresence()
    }
  }, [])
}
