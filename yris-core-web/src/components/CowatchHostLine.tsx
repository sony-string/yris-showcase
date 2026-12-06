import { useTranslation } from 'react-i18next'
import { useLanguage } from '@/hooks/use-language'
import { useMinuteNow } from '@/hooks/use-minute-now'
import {
  formatHostLine,
  formatScheduledHostLine,
} from '@/lib/cowatch-room-labels'
import type { RoomSummary } from '@/schemas/cowatch'

type HostLineRoom = Pick<
  RoomSummary,
  'host' | 'createdAt' | 'scheduledStartsAt'
>

/**
 * 방 카드의 방장 줄 글자 — 로비 카드와 메인 블록 카드가 제 감싸개 안에 넣는다. 보통 방은 「방장 유하 · 12분 전
 * 시작」이고, 시작 전인 편성 방만 「방장 편성봇3」이다(시작 시각이 지나면 보통 방과 같다).
 */
export function CowatchHostLine({ room }: { room: HostLineRoom }) {
  const { t } = useTranslation()
  const language = useLanguage()

  return room.scheduledStartsAt === null ? (
    formatHostLine(room, language, t)
  ) : (
    <ScheduledHostLine room={room} startsAt={room.scheduledStartsAt} />
  )
}

/** 편성 방의 방장 줄 — 30초마다 시작 시각을 다시 본다(커버의 「21:00 시작」 배지와 같은 시계). */
function ScheduledHostLine({
  room,
  startsAt,
}: {
  room: HostLineRoom
  startsAt: string
}) {
  const { t } = useTranslation()
  const language = useLanguage()
  const now = useMinuteNow()

  return now < Date.parse(startsAt)
    ? formatScheduledHostLine(room, t)
    : formatHostLine(room, language, t, now)
}
