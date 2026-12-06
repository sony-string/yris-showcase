import { useScheduleRoomWatch } from '@/hooks/use-schedule-room-watch'

/**
 * 편성 방 지켜보기 자리 — 그리는 것은 없다. 로비 라우트에 한 번 두어 로비가 떠 있는 동안 살아 있고, 편성표
 * 모달을 닫아도 이어진다. 봇이 편성 방을 열거나 방송이 시작되면 새로고침 없이 로비에 나타나게 한다.
 */
export function CowatchScheduleWatch() {
  useScheduleRoomWatch()
  return null
}
