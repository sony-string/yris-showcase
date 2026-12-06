const ROOM_PATH = /^\/cowatch\/rooms\/([^/]+)(?:\/chat)?$/

/**
 * 같이보기 방 모달·채팅 화면 주소에서 연 로그인의 방과 돌아올 주소 — 그 밖의 주소면 null. 셸(헤더 「로그인」)처럼 방
 * 라우트 밖에서 지금 방을 알아야 하는 자리가 쓴다. 돌아올 주소에는 채팅으로만 참여하는 표시(`chatOnly`)만 잇는다.
 */
export function cowatchRoomLoginTarget(
  pathname: string,
  chatOnly: unknown,
): { roomId: string; returnTo: string } | null {
  const roomId = ROOM_PATH.exec(pathname)?.[1]
  if (roomId === undefined) return null
  return {
    roomId,
    returnTo: chatOnly === 1 ? `${pathname}?chatOnly=1` : pathname,
  }
}
