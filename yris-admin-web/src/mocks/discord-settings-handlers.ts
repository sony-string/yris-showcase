import { HttpResponse, http } from 'msw'
import type { RequestHandler } from 'msw'
import { isDiscordInviteUrl } from '@/schemas/discord-settings'

/**
 * 디스코드 초대 링크 설정 목 — 조회·변경(SPEC-FDH-404 §3 admin-api).
 *
 * 서버처럼 값 하나를 메모리에 들고 변경이 그 값을 바꾼다. 처음은 링크 없음이다(V22 초기 행). 이벤트
 * 스위치 목은 `slack-notify-settings-handlers.ts`에 같이 있다.
 */

const PATH = '*/v1/cowatch-settings/discord-invite'

let inviteUrl: string | null = null

export function resetDiscordSettingsMocks(): void {
  inviteUrl = null
}

function invalid(detail: string) {
  return HttpResponse.json(
    { type: 'invalid-request', title: 'invalid-request', status: 400, detail },
    { status: 400 },
  )
}

export const discordSettingsHandlers: RequestHandler[] = [
  http.get(PATH, () => HttpResponse.json({ inviteUrl })),

  http.put(PATH, async ({ request }) => {
    const body: unknown = await request.json().catch(() => null)
    const raw =
      typeof body === 'object' && body !== null && 'inviteUrl' in body
        ? body.inviteUrl
        : undefined
    if (raw !== null && typeof raw !== 'string') {
      return invalid('inviteUrl must be a string or null')
    }
    // 앞뒤 공백을 지우고, 빈 문자열·`null`은 `null`로 적는다(§2).
    const next = raw?.trim() || null
    if (next !== null && !isDiscordInviteUrl(next)) {
      return invalid('inviteUrl must be a Discord invite link')
    }
    inviteUrl = next
    return HttpResponse.json({ inviteUrl })
  }),
]
