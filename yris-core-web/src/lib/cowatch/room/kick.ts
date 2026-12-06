import { AccountUnavailableError } from '@/lib/cowatch/account'
import { apiFetch } from '@/lib/cowatch/api-fetch'
import { removeMember } from '@/lib/cowatch/room/apply'
import { runtime } from '@/lib/cowatch/room/runtime'
import { problemSlugSchema } from '@/schemas/room-events'
import { useRoomStateStore } from '@/stores/room-state-store'

/**
 * 내보내기 요청(SPEC-FDH-234-ext-room §2 「내보내기」 · §3.6 · ARCH §5.4 · 계약 4-2).
 *
 * 결과는 넷으로 나눈다 — `kicked`(200) · `refetch`(방장·참여·방 상태가 어긋남, 목록을 다시 받음) ·
 * `account`(로그인이 아님) · `failed`(그 밖, 창을 닫고 목록 판에 실패 알림 — 줄의 「내보내기」로 다시 요청).
 */

export type KickResult = 'kicked' | 'refetch' | 'account' | 'failed'

/** 문구 없이 창을 닫고 목록을 다시 받는 슬러그. */
const REFETCH_SLUGS = new Set([
  'not-host',
  'not-a-member',
  'room-ended',
  'room-not-found',
])

/** ext-shell 재발급 제한과 같은 값. */
export const KICK_TIMEOUT_MS = 10_000

async function readSlug(response: Response): Promise<string | null> {
  try {
    const parsed = problemSlugSchema.safeParse(await response.json())
    return parsed.success ? parsed.data.type : null
  } catch {
    return null
  }
}

export async function requestKick(
  roomId: string,
  userId: string,
): Promise<KickResult> {
  let response: Response
  try {
    response = await apiFetch('cowatch', `/v1/rooms/${roomId}/kick`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ userId }),
      signal: AbortSignal.timeout(KICK_TIMEOUT_MS),
    })
  } catch (error) {
    // 네트워크 오류·10초 초과는 실패 문구, 로그인이 아니면 문구 없이 닫는다.
    return error instanceof AccountUnavailableError ? 'account' : 'failed'
  }
  if (response.status === 200) return 'kicked'

  const slug = await readSlug(response)
  if (slug !== null && REFETCH_SLUGS.has(slug)) return 'refetch'
  const isClientError =
    response.status >= 400 && response.status < 500 && response.status !== 401
  if (isClientError) {
    // 5xx·`server-busy`·401은 흔한 실패라 남기지 않는다. 모르는 거절만 개발자 기록으로.
    console.warn(
      `[ext-room] 내보내기 거절 ${response.status} ${slug ?? '(슬러그 없음)'}`,
    )
  }
  return 'failed'
}

/**
 * 확인 창의 「내보내기」 — 요청하고 결과대로 창과 목록을 고친다. 요청 중이면 무시한다. 실패면 `failed`로
 * 두어 창을 닫고 목록 판이 알림 상자를 보인다(Figma FDH-234 P28e).
 */
export async function confirmKick(): Promise<void> {
  const store = useRoomStateStore.getState()
  const dialog = store.kickDialog
  if (dialog === null || dialog.status === 'pending') return
  store.setKickDialog({ ...dialog, status: 'pending' })

  const result = await requestKick(dialog.roomId, dialog.userId)

  const current = useRoomStateStore.getState().kickDialog
  const isSameDialog =
    current?.roomId === dialog.roomId && current.userId === dialog.userId
  if (result === 'failed') {
    if (isSameDialog) store.setKickDialog({ ...dialog, status: 'failed' })
    return
  }
  if (isSameDialog) store.setKickDialog(null)
  if (runtime.closed.has(dialog.roomId)) return
  if (result === 'kicked') {
    const record = useRoomStateStore.getState().rooms[dialog.roomId]
    if (record)
      store.putRecord(dialog.roomId, removeMember(record, dialog.userId))
  } else if (result === 'refetch') {
    runtime.realtime?.requestSnapshot(dialog.roomId)
  }
}
