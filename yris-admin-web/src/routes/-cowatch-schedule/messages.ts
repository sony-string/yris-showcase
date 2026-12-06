import { COWATCH_SCHEDULE_ERROR } from '@/api/cowatch-schedule'
import type { Provider } from '@/lib/cowatch-links'
import { slugOf } from '../-cowatch-bots/messages'
import { OTT_LABEL, linkName } from '../-cowatch-bots/ott'
import type { RangeProblem } from './rules'
import { durationText, endClockText, kstClock, kstDay } from './time'

/**
 * 편성표 화면 문구.
 *
 * 오류는 `type` 슬러그로만 가르고 서버 `detail`은 그리지 않는다. 슬러그 이름은 API 모듈 상수를 쓴다 — 계약이
 * 바뀌어도 고칠 곳이 API 모듈 하나다.
 */
export const SCHEDULE_MESSAGES = {
  /* 머리 · 도구 줄 */
  title: '편성표',
  description:
    '이번 주 같이보기 시간표예요. 빈 칸을 눌러 운영 편성을 넣고, 방이 열리기 전의 운영 편성은 지울 수 있어요.',
  refresh: '새로고침',
  legendMember: '회원 편성',
  legendOperator: '운영 편성',
  gridLabel: '이번 주 편성표',
  emptyWeek:
    '이번 주 편성이 아직 없어요. 빈 칸을 눌러 운영 편성을 넣을 수 있어요.',

  /* 조회 */
  loading: '불러오는 중…',
  loadFailed: '편성표를 불러오지 못했어요',
  refetchFailed: '최신 상태를 받지 못했어요. 마지막으로 받은 값이에요.',

  /* 편성한 사람 */
  operator: '운영 편성',
  unknownMember: '알 수 없는 회원',

  /* 상세 창 */
  detailRows: {
    ott: OTT_LABEL,
    episodes: '회차',
    time: '시각',
    opensAt: '방 여는 시각',
    by: '편성한 사람',
    status: '상태',
    room: '방',
  },
  memberNote: '회원 편성은 보기만 할 수 있어요.',
  remove: '지우기',
  close: '닫기',
  cancel: '취소',
  removed: '운영 편성을 지웠어요',

  /* 넣기 창 */
  createTitle: '운영 편성 넣기',
  titleLabel: '작품',
  rangeLabel: '회차 범위',
  startEpisodeLabel: '시작 회차',
  endEpisodeLabel: '끝 회차',
  startLabel: '시작 시각',
  dayLabel: '요일',
  timeLabel: '시각',
  episodesLoading: '회차를 불러오는 중…',
  episodesFailed: '회차를 불러오지 못했어요',
  retry: '다시 시도',
  unlinkedSuffix: ' (링크 없음)',
  createHelp:
    '봇이 시작 1시간 전에 방을 열어요. 운영 편성은 회원의 한 주 1개 제한을 받지 않아요.',
  submit: '넣기',
  created: '운영 편성을 넣었어요',
  startNotAllowed: '지금부터 5분 넘게 남은 이번 주 시각만 넣을 수 있어요.',
} as const

/** 회차 범위가 안 되는 까닭 — 칸 아래 한 줄. 링크 줄은 고른 OTT 이름이 들어간다(`rangeProblemText`). */
const RANGE_PROBLEM_TEXT: Record<Exclude<RangeProblem, 'unlinked'>, string> = {
  missing: '회차를 골라 주세요.',
  order: '끝 회차가 시작 회차보다 앞이에요.',
  'runtime-unknown': '러닝타임을 모르는 회차가 있어요.',
  'too-long': '회차 러닝타임 합이 3시간을 넘어요.',
}

/** 「TVING 링크가 없는 회차가 있어요.」 등 — 칸 아래 한 줄. */
export function rangeProblemText(
  problem: RangeProblem,
  provider: Provider,
): string {
  return problem === 'unlinked'
    ? `${linkName(provider)}가 없는 회차가 있어요.`
    : RANGE_PROBLEM_TEXT[problem]
}

/** 빈 칸 버튼 이름 「수 10/28 22:00 운영 편성 넣기」. */
export function cellLabel(cellStart: number): string {
  return `${kstDay(cellStart)} ${kstClock(cellStart)} 운영 편성 넣기`
}

/** 편성 블록 버튼 이름 「장송의 프리렌 수 10/28 21:00~21:28」. */
export function slotLabel(title: string, start: number, end: number): string {
  return `${title} ${kstDay(start)} ${kstClock(start)}~${endClockText(start, end)}`
}

/** 「끝 22:52 예상 · 52분」 */
export function endPreviewText(
  start: number,
  end: number,
  runtimeSec: number,
): string {
  return `끝 ${endClockText(start, end)} 예상 · ${durationText(runtimeSec)}`
}

/**
 * 겹침 — 뒤에 오는 편성이면 「다음 편성(23:00 작품)과 겹쳐요.」, 고른 시작이 이미 편성 안이면
 * 「이미 있는 편성(21:00 작품)과 겹쳐요.」.
 */
export function overlapText(
  isNext: boolean,
  slotStart: number,
  title: string,
): string {
  const which = isNext ? '다음 편성' : '이미 있는 편성'
  return `${which}(${kstClock(slotStart)} ${title})과 겹쳐요.`
}

/** 운영 편성인데 지울 수 없을 때 — 방 여는 시각을 함께 보인다. */
export function notDeletableNote(opensAt: number): string {
  return `방이 열렸거나 열릴 시각(${kstDay(opensAt)} ${kstClock(opensAt)})이 지나 지울 수 없어요.`
}

export function deleteConfirmBody(title: string, span: string): string {
  return `${title} · ${span} 편성이 사라지고, 봇은 이 편성으로 방을 열지 않아요.`
}

export const DELETE_CONFIRM_TITLE = '운영 편성을 지울까요?'

const RETRY_LATER = '지금 처리할 수 없어요. 잠시 뒤 다시 시도해 주세요.'

/** 넣기 실패 — 창 안 배너. 입력은 둔다. `provider`는 보낸 편성의 OTT다(범위 글). */
export function createFailureText(error: unknown, provider: Provider): string {
  switch (slugOf(error)) {
    case COWATCH_SCHEDULE_ERROR.invalidRequest:
      return '입력값을 확인해 주세요.'
    case COWATCH_SCHEDULE_ERROR.startInvalid:
      return '이 시작 시각에는 넣을 수 없어요. 지금부터 5분 넘게 남은 이번 주 :00·:30 시각만 돼요.'
    case COWATCH_SCHEDULE_ERROR.animeUnavailable:
      return '이 작품은 편성할 수 없어요. 지워졌거나 공개되지 않은 작품이에요.'
    case COWATCH_SCHEDULE_ERROR.episodeInvalid:
      return `이 회차 범위는 넣을 수 없어요. ${linkName(provider)}·러닝타임이 없거나 합이 3시간을 넘는 회차가 있는지 확인해 주세요.`
    case COWATCH_SCHEDULE_ERROR.slotOverlap:
      return '다른 편성과 겹쳐요. 다시 받은 편성표에서 빈 시각을 골라 주세요.'
    case COWATCH_SCHEDULE_ERROR.upstreamUnavailable:
      return RETRY_LATER
    default:
      return '넣기 결과를 확인하지 못했어요. 편성표에 생겼는지 먼저 확인해 주세요.'
  }
}

/** 지우기 실패 — 화면 배너 한 줄. */
export function deleteFailureText(error: unknown): string {
  switch (slugOf(error)) {
    case COWATCH_SCHEDULE_ERROR.slotNotFound:
      return '이미 지워졌거나 없는 편성이에요.'
    case COWATCH_SCHEDULE_ERROR.slotNotOperator:
      return '회원 편성은 지울 수 없어요.'
    case COWATCH_SCHEDULE_ERROR.slotOpened:
      return '방이 이미 열려 지울 수 없어요. 방은 시작 1시간 전에 열려요.'
    case COWATCH_SCHEDULE_ERROR.invalidRequest:
      return '입력값을 확인해 주세요.'
    case COWATCH_SCHEDULE_ERROR.upstreamUnavailable:
      return RETRY_LATER
    default:
      return '지우지 못했어요. 다시 받은 편성표를 확인해 주세요.'
  }
}
