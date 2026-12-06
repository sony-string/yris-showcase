import { startExternalMessages } from '@/lib/handoff/external'
import { startRoomPairs } from '@/lib/handoff/room-pairs'
import { startUpdateHandling } from '@/lib/handoff/update'

/**
 * 백그라운드 인계 등록(SPEC-FDH-234-ext-handoff §3.2) — 외부 메시지 셋, 방 짝 처리기 다섯,
 * 탭·창 이벤트, `onUpdateAvailable`. 서비스 워커 입구(`background.ts`)가 최상위에서 동기로 부른다.
 *
 * 돌려준 함수는 시험에서 처리기를 걷는 데 쓴다.
 */
export function registerHandoff(): () => void {
  const pairs = startRoomPairs()
  const update = startUpdateHandling()
  const stopExternal = startExternalMessages({ pairs, update })
  return () => {
    stopExternal()
    update.stop()
    pairs.stop()
  }
}
