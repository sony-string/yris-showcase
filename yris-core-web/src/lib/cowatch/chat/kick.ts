import { AccountUnavailableError } from '@/lib/cowatch/account'
import type { ApiFetchInit } from '@/lib/cowatch/api-fetch'
import { problemSchema } from '@/schemas/auth'

/**
 * 채팅 닉네임에서 내보내기(PRD-FDH-253 US-3 수용기준 2 · 계약 4-2 `POST /v1/rooms/{id}/kick`).
 * 결과는 셋 — `kicked`(200) · `closed`(방장·참여·방 상태가 어긋났거나 로그인이 아님 — 문구 없이 닫음) ·
 * `failed`(그 밖 · 네트워크 · 10초 무응답 — 실패 문구, 다시 누를 수 있음). 나눔은 ext-room(FDH-281)과 같다.
 * 이미 나간 사람도 참여는 남아 있어 200이다.
 */

export type KickResult = 'kicked' | 'closed' | 'failed'

type ApiFetch = (
  target: 'core' | 'cowatch',
  path: string,
  init?: ApiFetchInit,
) => Promise<Response>

const CLOSE_SLUGS: ReadonlySet<string> = new Set([
  'not-host',
  'not-a-member',
  'room-ended',
  'room-not-found',
])

const KICK_TIMEOUT_MS = 10_000

async function readSlug(response: Response): Promise<string | null> {
  try {
    const parsed = problemSchema.safeParse(await response.json())
    return parsed.success ? parsed.data.type : null
  } catch {
    return null
  }
}

export function createKickClient(request: ApiFetch) {
  return {
    async kick(roomId: string, userId: string): Promise<KickResult> {
      const controller = new AbortController()
      const timer = setTimeout(() => controller.abort(), KICK_TIMEOUT_MS)
      try {
        const response = await request(
          'cowatch',
          `/v1/rooms/${encodeURIComponent(roomId)}/kick`,
          {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ userId }),
            signal: controller.signal,
          },
        )
        if (response.status === 200) return 'kicked'
        const slug = await readSlug(response)
        return slug !== null && CLOSE_SLUGS.has(slug) ? 'closed' : 'failed'
      } catch (error) {
        return error instanceof AccountUnavailableError ? 'closed' : 'failed'
      } finally {
        clearTimeout(timer)
      }
    },
  }
}

export type KickClient = ReturnType<typeof createKickClient>
