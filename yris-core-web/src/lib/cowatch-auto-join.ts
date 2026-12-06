/**
 * 확장 띠 「로그인」(방 주소 `login=1`)·웹 채팅 화면 「로그인」으로 연 로그인의 일회용 자동 참여 표시 — 같은 탭 저장소에 그 방 번호와 시각을
 * 남긴다. 주소 값과 달리 다른 사이트가 꾸밀 수 없다(누가 만든 링크로 회원이 클릭 없이 방에 들어가지 않는다).
 *
 * 로그인하고 돌아온 회원이 방 주소에 오면 한 번 읽고 곧바로 지운다 — 같은 방이고 10분 안일 때만 자동 참여한다.
 * 로그인 창을 닫기만 하면 창이 복귀 기록과 함께 지운다. 저장소를 쓰지 못하면 자동 참여만 없다.
 */

export const AUTO_JOIN_STORAGE_KEY = 'yris.cowatchAutoJoin'

/** 표시의 수명 — 로그인을 오래 미뤘다 돌아오면 그때의 의도가 아니다. */
const TTL_MS = 10 * 60 * 1000

interface StoredIntent {
  v: 1
  roomId: string
  savedAt: number
}

export function saveAutoJoinIntent(roomId: string): void {
  const intent: StoredIntent = { v: 1, roomId, savedAt: Date.now() }
  try {
    window.sessionStorage.setItem(AUTO_JOIN_STORAGE_KEY, JSON.stringify(intent))
  } catch {
    // 저장이 막히면 자동 참여만 없다.
  }
}

export function clearAutoJoinIntent(): void {
  try {
    window.sessionStorage.removeItem(AUTO_JOIN_STORAGE_KEY)
  } catch {
    // 위와 같음.
  }
}

/**
 * 표시를 읽고 **지운다** — 그 방 것이고 수명 안이면 참이다. 다른 방 것·지난 것·깨진 값은 거짓이고 역시 지운다.
 */
export function takeAutoJoinIntent(roomId: string): boolean {
  let raw: string | null = null
  try {
    raw = window.sessionStorage.getItem(AUTO_JOIN_STORAGE_KEY)
  } catch {
    return false
  }
  if (raw === null) return false
  clearAutoJoinIntent()
  try {
    const parsed = JSON.parse(raw) as Partial<StoredIntent>
    return (
      parsed.v === 1 &&
      parsed.roomId === roomId &&
      typeof parsed.savedAt === 'number' &&
      Date.now() - parsed.savedAt <= TTL_MS
    )
  } catch {
    return false
  }
}
