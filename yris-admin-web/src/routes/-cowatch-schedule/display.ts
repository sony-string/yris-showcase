import type {
  CowatchScheduleEpisodeRef,
  CowatchScheduleSlot,
} from '@/schemas/cowatch-schedule'
import type { PillTone } from '../-cowatch-titles/ui'
import { episodeCode } from '../-cowatch-bots/display'
import { SCHEDULE_MESSAGES } from './messages'

/**
 * 편성표의 값 → 글. 상태는 서버가 시각으로 계산한 값을 그대로 그리고, 모르는 값은 원문이다.
 */

interface EpisodeRange {
  start: CowatchScheduleEpisodeRef
  end: CowatchScheduleEpisodeRef
}

/** 회원 편성·운영 편성 색 — 범례와 블록이 같은 묶음을 쓴다(토큰 클래스만). */
export const SLOT_TONE = {
  member: 'bg-blue-subtle text-blue-vivid border-blue-vivid',
  operator: 'bg-brand-coral-soft text-brand-coral border-brand-coral',
} as const

/** 작품 이름 — 못 읽으면 「작품 {번호}」. */
export function slotTitle(slot: Pick<CowatchScheduleSlot, 'anime'>): string {
  return slot.anime.title ?? `작품 ${slot.anime.cowatchTitleId}`
}

/**
 * 블록의 회차 「1~2화」·「1화」 — 시즌은 붙이지 않는다. 시즌을 걸치는 범위만 「S1 12화~S2 1화」다.
 * 화 번호를 모르면 null(그 조각을 뺀다).
 */
export function episodesText({ start, end }: EpisodeRange): string | null {
  if (start.episode === null || end.episode === null) return null
  if (
    start.season !== null &&
    end.season !== null &&
    start.season !== end.season
  ) {
    return `S${start.season} ${start.episode}화~S${end.season} ${end.episode}화`
  }
  return start.episode === end.episode
    ? `${start.episode}화`
    : `${start.episode}~${end.episode}화`
}

function codeOf(ref: CowatchScheduleEpisodeRef): string {
  return episodeCode({ seasonNumber: ref.season, episodeNumber: ref.episode })
}

/** 상세 창의 회차 범위 「S1E1 ~ S1E2」 — 한 화면 「S1E1」. 번호를 모르는 끝은 「—」. */
export function rangeCodeText({ start, end }: EpisodeRange): string {
  return start.cowatchEpisodeId === end.cowatchEpisodeId
    ? codeOf(start)
    : `${codeOf(start)} ~ ${codeOf(end)}`
}

/** 편성한 사람 「이리스#1234」 — 운영 편성이면 「운영 편성」, 닉네임을 못 읽으면 「알 수 없는 회원」. */
export function scheduledByText(
  by: CowatchScheduleSlot['scheduledBy'],
): string {
  if (by === null) return SCHEDULE_MESSAGES.operator
  if (by.nickname === null) return SCHEDULE_MESSAGES.unknownMember
  return by.nicknameCode === null
    ? by.nickname
    : `${by.nickname}#${by.nicknameCode}`
}

export interface StatusPillSpec {
  tone: PillTone
  label: string
}

/** 상태 알약 — 예정(회색) · 방 열림(주황) · 방송 중(초록) · 끝남(회색) · 모르는 값은 원문(회색). */
export function statusPill(status: string): StatusPillSpec {
  switch (status) {
    case 'SCHEDULED':
      return { tone: 'gray', label: '예정' }
    case 'OPEN':
      return { tone: 'orange', label: '방 열림' }
    case 'LIVE':
      return { tone: 'green', label: '방송 중' }
    case 'ENDED':
      return { tone: 'gray', label: '끝남' }
    default:
      return { tone: 'gray', label: status }
  }
}
