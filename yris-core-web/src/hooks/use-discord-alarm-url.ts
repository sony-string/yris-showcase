import { useQuery } from '@tanstack/react-query'
import { discordQueryOptions } from '@/api/discord'
import { useLanguage } from '@/hooks/use-language'
import { usePhoneLayout } from '@/hooks/use-phone-layout'
import { isCowatchEnabled } from '@/lib/cowatch-launch'
import type { ScheduleSlot } from '@/schemas/cowatch-schedule'

/** 편성 이벤트가 올라가는 디스코드 서버 ID — cowatch-api `YRIS_DISCORD_GUILD_ID`와 같은 값이다. */
export const DISCORD_GUILD_ID = '1565611837804912745'

/** 알림 링크 속성 — `<a>`·`Button`에 그대로 펼친다. */
export interface DiscordAlarmLink {
  href: string
  target?: '_blank'
  rel?: string
}

/**
 * 편성의 디스코드 알림 링크(SPEC-FDH-404). 데스크톱은 앱 딥링크 `discord://-/events/{서버}/{이벤트}`다 —
 * 데스크톱 앱은 초대 링크의 `?event=`를 버리고 서버로만 보내지만, 딥링크는 이벤트 창을 연다. 새 탭으로 열면 빈
 * 탭이 남아 같은 탭으로 연다. 휴대폰 배치는 `{초대 링크}?event={이벤트 ID}`를 새 탭으로 연다 — 모바일 앱은
 * 딥링크를 못 열고 이 주소로는 이벤트를 열며, 서버에 없는 유저도 가입 화면에서 그 이벤트를 본다. 초대 링크는
 * 쿼리가 없게 검사돼 있어 그대로 붙인다.
 *
 * 예정(`SCHEDULED`) 편성이고 이벤트 ID·초대 링크가 다 있으며 한국어 화면일 때만 값이 있고, 아니면 null이다
 * (편성표 블록의 종·내 편성 화면의 링크 버튼이 같이 쓴다). 초대 링크는 헤더 아이콘과 같은 조회·같은 조건이다.
 */
export function useDiscordAlarmUrl(
  slot: Pick<ScheduleSlot, 'status' | 'discordEventId'>,
): DiscordAlarmLink | null {
  const language = useLanguage()
  const isPhone = usePhoneLayout()
  const inviteUrl =
    useQuery({ ...discordQueryOptions(), enabled: isCowatchEnabled() }).data
      ?.inviteUrl ?? null
  if (
    slot.status !== 'SCHEDULED' ||
    slot.discordEventId === null ||
    inviteUrl === null ||
    language !== 'ko'
  ) {
    return null
  }
  if (isPhone) {
    return {
      href: `${inviteUrl}?event=${slot.discordEventId}`,
      target: '_blank',
      rel: 'noopener noreferrer',
    }
  }
  return {
    href: `discord://-/events/${DISCORD_GUILD_ID}/${slot.discordEventId}`,
  }
}
