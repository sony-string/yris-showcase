import { HttpResponse, http } from 'msw'
import type { RequestHandler } from 'msw'
import { slackNotifySchema } from '@/schemas/slack-notify-settings'

/**
 * Slack 알림 설정 목 — 같이보기 알림 셋·회원가입 알림 스위치 조회·변경(SPEC-FDH-300 §3 admin-api).
 *
 * 서버처럼 경로마다 값 하나를 메모리에 들고 변경이 그 값을 바꾼다. 처음은 꺼짐이다 — 두 마이그레이션의
 * 초기 행이 `enabled = false`다(§5).
 */

const PATHS = [
  '*/v1/cowatch-settings/chat-slack-notify',
  '*/v1/cowatch-settings/room-slack-notify',
  '*/v1/cowatch-settings/join-slack-notify',
  '*/v1/core-settings/signup-slack-notify',
  // 편성 → 디스코드 이벤트 스위치(SPEC-FDH-404) — 같은 `{enabled}` 모양, 처음은 꺼짐.
  '*/v1/cowatch-settings/discord-events',
]

const enabled = new Map<string, boolean>()

export function resetSlackNotifySettingsMocks(): void {
  enabled.clear()
}

export const slackNotifySettingsHandlers: RequestHandler[] = PATHS.flatMap(
  (path) => [
    http.get(path, () =>
      HttpResponse.json({ enabled: enabled.get(path) ?? false }),
    ),

    http.put(path, async ({ request }) => {
      // `enabled`가 없거나 boolean이 아니면 400 — 기존 어드민 검증 오류 형식이다(§2).
      const body = slackNotifySchema.safeParse(
        await request.json().catch(() => null),
      )
      if (!body.success) {
        return HttpResponse.json(
          {
            type: 'invalid-request',
            title: 'invalid-request',
            status: 400,
            detail: 'enabled must be a boolean',
          },
          { status: 400 },
        )
      }
      enabled.set(path, body.data.enabled)
      return HttpResponse.json({ enabled: body.data.enabled })
    }),
  ],
)
