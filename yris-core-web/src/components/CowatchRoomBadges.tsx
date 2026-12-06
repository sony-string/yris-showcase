import { useTranslation } from 'react-i18next'
import { SmallLockIcon, UsersIcon } from '@/components/CowatchIcons'
import { useMinuteNow } from '@/hooks/use-minute-now'
import { roomOtt } from '@/lib/cowatch-ott'
import { formatScheduleClock } from '@/lib/cowatch-schedule-time'

/**
 * 같이보기 방 카드의 커버 위 표시 — 로비 카드와 메인 블록 카드가 같은 모양을 쓴다.
 */

/** 커버 위 상태 배지의 모양 — 「LIVE」와 「21:00 시작」이 같은 크기·자리를 쓴다. */
const STATE_BADGE =
  'inline-flex items-center gap-[5px] rounded-[6px] px-2 py-[3px] text-[11px] leading-none font-bold'

/** 「LIVE」 배지 — 흰 점과 글자. */
export function CowatchLiveBadge() {
  const { t } = useTranslation()

  return (
    <span className={`bg-brand-coral text-on-accent ${STATE_BADGE}`}>
      <span aria-hidden className="size-1.5 rounded-full bg-current" />
      {t('cowatch.room.live')}
    </span>
  )
}

/**
 * 방 카드 커버 위 상태 배지 — 편성 방이 아직 시작 전이면 「21:00 시작」(KST), 시작 시각이 지나면 다시
 * 「LIVE」다. 편성 방이 아니면(`scheduledStartsAt` null) 늘 「LIVE」다.
 */
export function CowatchRoomStateBadge({
  scheduledStartsAt,
}: {
  scheduledStartsAt: string | null
}) {
  return scheduledStartsAt === null ? (
    <CowatchLiveBadge />
  ) : (
    <CowatchScheduledBadge startsAt={scheduledStartsAt} />
  )
}

/** 편성 방 배지 — 30초마다 시작 시각을 다시 본다(편성 방 카드만 시계를 돌린다). */
function CowatchScheduledBadge({ startsAt }: { startsAt: string }) {
  const now = useMinuteNow()
  const clock = formatScheduleClock(startsAt)

  return clock !== null && now < Date.parse(startsAt) ? (
    <CowatchStartsAtBadge clock={clock} />
  ) : (
    <CowatchLiveBadge />
  )
}

/**
 * 「21:00 시작」 배지 — 시작 전인 편성 방. 「LIVE」와 같은 꼴에 점 없이 진한 회색 면·흰 글자다(Figma 337v2
 * StatePill Card/StartsAt). 시안의 accent는 다크에서 밝게 뒤집혀 커버 위에서 묻히므로 모드와 무관한 고정 한
 * 쌍(cover-under-text)을 쓴다.
 */
export function CowatchStartsAtBadge({ clock }: { clock: string }) {
  const { t } = useTranslation()

  return (
    <span
      className={`bg-cover-under-text text-on-cover-under-text ${STATE_BADGE}`}
    >
      {t('cowatch.lobby.startsAt', { time: clock })}
    </span>
  )
}

/**
 * 편성 「● LIVE」 알약 — 흰 알약에 코랄 점과 글자(Figma `337v2/StatePill` Live). 작품 색 면(편성표 블록·로비
 * 방송 띠) 위에 얹는다. 알약 면은 두 모드 모두 흰색이다.
 */
export function ScheduleLivePill() {
  const { t } = useTranslation()

  return (
    <span className="bg-schedule-pill text-schedule-live inline-flex shrink-0 items-center gap-[3px] rounded-full px-[5px] py-px text-[9px] leading-3 font-bold">
      <span aria-hidden className="size-[5px] rounded-full bg-current" />
      {t('cowatch.room.live')}
    </span>
  )
}

/**
 * 편성 OTT 알약 — 편성표 블록 첫 줄 작품명 오른쪽에 편성의 OTT 이름(SPEC-FDH-409-web §3.6, SD-26). LIVE·「입장 가능」
 * 알약과 같은 꼴(흰 알약·9px 굵게, 점 없음)이고 줄어들지 않는다 — 첫 줄에 자리가 없으면 블록(`ScheduleSlotBlock`)이 이
 * 알약만 작품명 아래 줄로 내린다. 편성의 `provider`를 그대로 받는다 — 없음·null은 넷플릭스, 모르는 OTT면 그리지 않는다.
 */
export function ScheduleOttPill({
  provider,
  className = '',
}: {
  provider: string | null | undefined
  /** 덧붙일 클래스 — 흰 면(로비 편성 줄의 편성 카드) 위에서는 테두리를 더해 알약 모양이 보이게 한다. */
  className?: string
}) {
  const { t } = useTranslation()
  const ott = roomOtt(provider)

  if (ott === null) return null
  return (
    <span
      className={`bg-schedule-pill text-on-schedule-pill inline-flex shrink-0 items-center rounded-full px-[5px] py-px text-[9px] leading-3 font-bold ${className}`}
    >
      {t(`cowatch.ott.${ott}`)}
    </span>
  )
}

/**
 * 「LIVE」 태그 — 연한 코랄 바탕에 코랄 점과 글자. 방 모달과 채팅 화면 방 정보의 윗줄이다. 옆 글씨가 길어도 줄어들지
 * 않는다 — 같이보기 범위의 `overflow-wrap:anywhere`가 최소 폭을 한 글자로 낮춰 좁은 폭에서 「LIV/E」로 끊긴다.
 */
export function CowatchLiveTag() {
  const { t } = useTranslation()

  return (
    <span className="bg-brand-coral-soft text-brand-coral inline-flex shrink-0 items-center gap-1 rounded-[6px] px-[7px] py-0.5 text-[11px] font-bold">
      <span aria-hidden className="size-1.5 rounded-full bg-current" />
      {t('cowatch.room.live')}
    </span>
  )
}

const PILL =
  'inline-flex items-center gap-[5px] rounded-[6px] bg-[rgba(23,23,23,0.72)] px-2 py-[3px] text-[11px] leading-none font-bold text-white'

/** 비번방 표시 — 자물쇠와 「비번방」. */
export function CowatchPrivatePill() {
  const { t } = useTranslation()

  return (
    <span className={PILL}>
      <SmallLockIcon className="size-2.5" />
      {t('cowatch.room.private')}
    </span>
  )
}

/**
 * 방 OTT 표시 — 비번방 표시와 같은 알약에 「넷플릭스」·「TVING」·「쿠팡플레이」(SPEC-FDH-409-web §3.6, SD-2). 방 요약의 `provider`를
 * 그대로 받는다 — 없음·null은 넷플릭스, 모르는 OTT면 그리지 않는다.
 */
export function CowatchOttPill({
  provider,
}: {
  provider: string | null | undefined
}) {
  const { t } = useTranslation()
  const ott = roomOtt(provider)

  if (ott === null) return null
  return <span className={PILL}>{t(`cowatch.ott.${ott}`)}</span>
}

/**
 * 시청자 수 알약 — 보이는 것은 아이콘과 「128명」이고, 읽히는 것은 숨긴 글씨 「시청자 128명」이다.
 */
export function CowatchViewerPill({ count }: { count: number }) {
  const { t } = useTranslation()

  return (
    <span className={PILL}>
      <UsersIcon className="size-[11px]" />
      <span aria-hidden>{t('cowatch.room.viewers', { count })}</span>
      <span className="sr-only">
        {t('cowatch.room.viewersLabel', { count })}
      </span>
    </span>
  )
}

/** 현재 회차 칩. */
export function CowatchNowChip({ children }: { children: string }) {
  return (
    <span className="bg-accent text-on-accent inline-flex shrink-0 items-center rounded-[6px] px-2 py-[3px] text-sm leading-tight font-bold">
      {children}
    </span>
  )
}
