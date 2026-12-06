import { createFileRoute, redirect } from '@tanstack/react-router'
import { UnsupportedScreen } from '@/components/cowatch/handoff/UnsupportedScreen'
import { isSupportedBrowser } from '@/lib/cowatch-extension'
import {
  parseHandoffTarget,
  type HandoffTarget,
} from '@/lib/cowatch-handoff-target'
import { isCowatchEnabled } from '@/lib/cowatch-launch'
import { handoffSearchSchema } from './-cowatch-handoff-search'
import { useDocumentHead } from '@/hooks/use-document-head'
import { useTranslation } from 'react-i18next'

/**
 * `/cowatch/unsupported` — PC 크롬 계열이 아닐 때 방 만들기 안내(W10b). 확장 확인은 보내지 않는다.
 *
 * 방 대상이면 브라우저와 상관없이 방 모달로 옮긴다 — 방 참여는 방 모달이 정한다(PC 크롬 계열이 아니면
 * 채팅 참여, SPEC-FDH-344-chat-web). PC 크롬 계열에서 열면 이 안내가 필요 없다 — 대상으로 곧장 옮긴다
 * (만들던 방은 만들기 모달).
 */
export const Route = createFileRoute('/cowatch_/unsupported')({
  validateSearch: handoffSearchSchema,
  beforeLoad: ({ search }) => {
    if (!isCowatchEnabled()) throw redirect({ to: '/cowatch', replace: true })
    const target = parseHandoffTarget(search)
    if (target.kind === 'room' || isSupportedBrowser()) {
      throw redirectToTarget(target)
    }
  },
  component: CowatchUnsupportedRoute,
})

function redirectToTarget(target: HandoffTarget) {
  if (target.kind === 'room') {
    return redirect({
      to: '/cowatch/rooms/$roomId',
      params: { roomId: target.roomId },
      replace: true,
    })
  }
  return target.kind === 'creating'
    ? redirect({ to: '/cowatch', search: { create: 1 }, replace: true })
    : redirect({ to: '/cowatch', replace: true })
}

function CowatchUnsupportedRoute() {
  const { t } = useTranslation()
  useDocumentHead({
    title: t('meta.cowatchUnsupported.title'),
    isIndexable: false,
  })

  return <UnsupportedScreen />
}
