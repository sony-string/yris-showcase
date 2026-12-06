import { useTranslation } from 'react-i18next'
import { Icon } from '@astryxdesign/core/Icon'
import {
  ScheduleLivePill,
  ScheduleOttPill,
} from '@/components/CowatchRoomBadges'
import { useDiscordAlarmUrl } from '@/hooks/use-discord-alarm-url'
import { track } from '@/lib/analytics'
import { useAnimeTitle } from '@/lib/anime-title'
import { scheduleColorClass } from '@/lib/cowatch-schedule-color'
import {
  SCHEDULE_PX_PER_MINUTE,
  type DaySegment,
} from '@/lib/cowatch-schedule-grid'
import { formatScheduleSlotMeta } from '@/lib/cowatch-schedule-labels'
import { formatScheduleClock } from '@/lib/cowatch-schedule-time'
import { isScheduleSlotStatus } from '@/schemas/cowatch-schedule'
import { BellIcon } from './BellIcon'
import { ScheduleArtBackdrop } from './ScheduleArt'

/**
 * 열 폭을 꽉 채운 작품 색 단색 — 각진 모서리, 테두리·그림자 없음, 글자는 흰색(Figma `337v2/Block`).
 * 작품 그림 층이 바탕색 위·글자 아래에 깔리도록 쌓임 맥락(`isolate`)을 만든다.
 */
const BLOCK =
  'text-on-schedule absolute inset-x-0 isolate flex flex-col gap-px overflow-hidden px-1.5 text-left'

/** 누를 수 있는 블록(버튼·알림 링크)의 마우스 올림·포커스 모양. */
const PRESSABLE =
  'focus-visible:outline-accent cursor-pointer hover:brightness-95 focus-visible:outline-2 focus-visible:-outline-offset-2'

/** 이보다 낮은 블록(36분)은 작품명 한 줄만 그린다. */
const SHORT_BELOW_PX = 36

/**
 * 작품명이 첫 줄에 남겨 둘 최소 폭 — 36px(12px 굵은 글씨 세 글자, 「진격의」)(SPEC-FDH-409-web §3.6, SD-26). 작품명과
 * OTT 칩은 줄바꿈 있는 한 묶음이고, 묶음 폭이 「이 폭 + 간격 4px + 칩」보다 좁으면 칩만 작품명 아래 줄로 내려간다.
 * 이보다 작으면 작품명이 「진…」 한 글자로 줄어도 칩이 첫 줄에 남는다(1440 LIVE 블록: 25px).
 */
const TITLE_MIN_BASIS = 'basis-9'

interface ScheduleSlotBlockProps {
  segment: DaySegment
  onOpenRoom: (roomId: string) => void
  /** 내 편성이면 누를 때 부른다(내 편성 화면) — 남의·운영 편성은 null. */
  onOpenMine: ((slotId: string) => void) | null
}

/**
 * 편성 하나 — 시작~끝을 1시간 60px로 세운 작품 색 블록이다. 흰 작품명(두 줄까지)과 「1~2화 · 하늘」, 방이
 * 열렸으면 오른쪽 위에 「● LIVE」·「입장 가능」 알약을 둔다. 작품명 바로 오른쪽에 편성 OTT 알약(「넷플릭스」·「TVING」·「쿠팡플레이」,
 * SD-26)을 두되, 첫 줄에 자리가 없으면 그 알약만 작품명 아래 줄로 내린다. 짧은 블록에는 그 알약을 그리지 않는다. 끝난 편성은 블록째 흐리다(40%). 자정을 넘는
 * 편성은 요일 칸마다 조각으로 그린다(조각마다 같은 내용).
 *
 * 작품 그림(목록용 커버, 없으면 배너)이 있으면 블록 배경에 깔고 같은 작품 색을 80%로 덮어 흰 글자가 늘
 * 읽힌다. 그림이 없거나 불러오지 못하면 그림 없는 단색 블록이다. 좁은 폭 하루 표도 이 블록을 쓴다.
 *
 * 시각은 블록 위치가 말해 주므로 화면에는 쓰지 않고 읽기 도구와 마우스 올림에만 남긴다. 짧은 블록은
 * 둘째 줄도 읽기 도구에만 남긴다.
 *
 * LIVE·입장 가능이면서 이어진 방이 있으면 버튼이라 누르면 그 방 모달로 간다 — 들어가기 전에 방을 보고
 * 고르는 로비 비번방 카드와 같은 길이다. 모르는 상태는 예정으로 본다.
 *
 * 내 편성은 상태와 상관없이 버튼이라 누르면 내 편성 화면(취소)으로 간다. 방 알약이 없을 때 그 자리에 흰
 * 「내 편성」 알약을 둔다. 이름은 「진격의 거인 21:00~21:52 내 편성」이다.
 *
 * 남의·운영 예정 블록(누를 수 없는 블록)은 블록 자체가 알림 링크다(SPEC-FDH-404) — 블록 어디를 눌러도 그
 * 편성의 디스코드 이벤트를 열어(주소는 `useDiscordAlarmUrl`) 「관심 있음」으로 시작 알림을 받게 한다. 오른쪽 위
 * 흰 알약(「🔔 알림」, 방 알약과 같은 모양)은 눌리는 블록임을 알리는 표시다. 작품명 줄의 끝 칸이라 짧은 블록에서도
 * 같은 자리이고 작품명이 먼저 줄어든다. 버튼인 블록(내 편성·방 열림)은 링크를 품을 수 없어 알약도 두지 않는다 —
 * 내 편성은 내 편성 화면에 같은 링크가 있다. 이름은 「진격의 거인 20:00~20:52 디스코드로 알림 받기」다.
 */
export function ScheduleSlotBlock({
  segment,
  onOpenRoom,
  onOpenMine,
}: ScheduleSlotBlockProps) {
  const { t } = useTranslation()
  const { slot, startMinute, endMinute } = segment
  const title = useAnimeTitle(slot.anime.title)
  const alarmUrl = useDiscordAlarmUrl(slot)
  const status = isScheduleSlotStatus(slot.status) ? slot.status : 'SCHEDULED'
  const roomId = status === 'LIVE' || status === 'OPEN' ? slot.roomId : null
  const time = `${formatScheduleClock(slot.startsAt) ?? ''}~${formatScheduleClock(slot.endsAt) ?? ''}`
  const meta = formatScheduleSlotMeta(slot, t)
  const position = {
    top: startMinute * SCHEDULE_PX_PER_MINUTE,
    height: (endMinute - startMinute) * SCHEDULE_PX_PER_MINUTE,
  }
  const isShort = position.height < SHORT_BELOW_PX
  // 예정이면 이어진 방이 없으니, 내 편성만 빼면 누를 수 없는 블록이다.
  const bellUrl = onOpenMine === null ? alarmUrl : null
  const className = `${BLOCK} ${isShort ? 'py-1' : 'pt-[5px] pb-1'} ${scheduleColorClass(slot.anime.cowatchTitleId)} ${status === 'ENDED' ? 'opacity-40' : ''}`

  const content = (
    <>
      <ScheduleArtBackdrop
        url={slot.anime.coverAssetUrl ?? slot.anime.bannerAssetUrl}
        veilClassName={`${scheduleColorClass(slot.anime.cowatchTitleId)} opacity-80`}
      />
      <span className="flex min-w-0 items-start gap-1">
        {/* 작품명과 편성 OTT 칩(SD-26) — 첫 줄에 칩 자리가 없으면 칩만 작품명 아래 줄로 내려간다. 상태 알약·알림 종은
            이 묶음 밖이라 늘 첫 줄 오른쪽이다. */}
        <span className="flex min-w-0 flex-1 flex-wrap items-start gap-1">
          <span
            className={`min-w-0 grow ${TITLE_MIN_BASIS} text-sm leading-[15px] font-bold ${isShort ? 'truncate' : 'line-clamp-2'}`}
          >
            {title}
          </span>
          {/* 짧은 블록은 작품명 한 줄만 그린다 — 내려간 칩이 블록 아래에 1px로 걸리지 않게 칩을 그리지 않는다. */}
          {!isShort && <ScheduleOttPill provider={slot.provider} />}
        </span>
        {status === 'LIVE' && <ScheduleLivePill />}
        {status === 'OPEN' && (
          <span className="bg-schedule-pill text-on-schedule-pill shrink-0 rounded-full px-[5px] py-px text-[9px] leading-3 font-bold">
            {t('cowatch.schedule.slot.open')}
          </span>
        )}
        {onOpenMine !== null && status !== 'LIVE' && status !== 'OPEN' && (
          <span className="bg-schedule-pill text-on-schedule-pill shrink-0 rounded-full px-[5px] py-px text-[9px] leading-3 font-bold">
            {t('cowatch.schedule.mine')}
          </span>
        )}
        {bellUrl !== null && (
          <span className="bg-schedule-pill text-on-schedule-pill flex shrink-0 items-center gap-0.5 rounded-full py-px pr-1.5 pl-1 text-[10px] leading-3 font-bold shadow-sm">
            <Icon icon={BellIcon} size="xsm" color="inherit" />
            {t('cowatch.schedule.discordAlarmShort')}
          </span>
        )}
      </span>
      <span className="sr-only">{time}</span>
      {meta !== null && (
        <span
          className={
            isShort
              ? 'sr-only'
              : 'truncate text-[11px] leading-[14px] font-medium opacity-90'
          }
        >
          {meta}
        </span>
      )}
    </>
  )

  function handleBellClick() {
    track('discord_click', { click_from: 'schedule' })
  }

  const handleClick =
    onOpenMine !== null
      ? () => onOpenMine(slot.slotId)
      : roomId !== null
        ? () => onOpenRoom(roomId)
        : null

  // 알림 링크는 예정 편성에만 있어 방 열림·내 편성(버튼)과 겹치지 않는다.
  if (handleClick === null && bellUrl !== null) {
    return (
      <a
        href={bellUrl.href}
        target={bellUrl.target}
        rel={bellUrl.rel}
        aria-label={t('cowatch.schedule.discordAlarmSlot', { title, time })}
        className={`${className} ${PRESSABLE}`}
        style={position}
        title={`${title} ${time}`}
        onClick={handleBellClick}
      >
        {content}
      </a>
    )
  }
  if (handleClick === null) {
    return (
      <div className={className} style={position} title={`${title} ${time}`}>
        {content}
      </div>
    )
  }
  return (
    <button
      type="button"
      data-slot-id={slot.slotId}
      aria-label={
        onOpenMine === null
          ? undefined
          : t('cowatch.schedule.mineSlot', { title, time })
      }
      className={`${className} ${PRESSABLE}`}
      style={position}
      title={`${title} ${time}`}
      onClick={handleClick}
    >
      {content}
    </button>
  )
}
