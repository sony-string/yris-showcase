import { z } from 'zod'
import type { ApiFetchInit } from '@/lib/cowatch/api-fetch'
import { memberSchema, type Member } from '@/schemas/room-events'

/**
 * 시청자 목록 — 모달을 여는 순간 방 스냅샷(`GET /v1/rooms/{roomId}` · 계약 4-1)을 한 번 읽는다. 열어 둔
 * 동안의 입장·퇴장은 따라가지 않는다(실시간으로 고쳐 그리는 목록은 ext-room 참여자 목록 판이다).
 */

type ApiFetch = (
  target: 'core' | 'cowatch',
  path: string,
  init?: ApiFetchInit,
) => Promise<Response>

const TIMEOUT_MS = 5_000

/** 스냅샷에서 읽는 칸만 본다. `members`는 참여자에게만 실린다 — 없으면 못 읽은 것으로 다룬다. */
const viewersSchema = z.looseObject({
  host: z.looseObject({ userId: z.string().min(1) }),
  members: z.array(memberSchema),
})

export type Viewers = { hostUserId: string; members: Member[] }

/** 응답 오류·시간 초과·모양 틀림은 모두 null. */
export async function loadViewers(
  request: ApiFetch,
  roomId: string,
): Promise<Viewers | null> {
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), TIMEOUT_MS)
  try {
    const response = await request(
      'cowatch',
      `/v1/rooms/${encodeURIComponent(roomId)}`,
      { signal: controller.signal },
    )
    if (!response.ok) return null
    const parsed = viewersSchema.safeParse(await response.json())
    if (!parsed.success) return null
    return {
      hostUserId: parsed.data.host.userId,
      members: parsed.data.members,
    }
  } catch {
    return null
  } finally {
    clearTimeout(timer)
  }
}
