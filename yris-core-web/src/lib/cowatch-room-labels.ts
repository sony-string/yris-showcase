import type { TFunction } from 'i18next'
import type { Language } from '@/lib/i18n'
import type { EpisodeRef, RoomSummary } from '@/schemas/cowatch'

/**
 * 같이보기 방 카드의 회차·시각 표기 — 로비 카드와 메인 블록 카드가 같은 규칙을 쓴다.
 *
 * 시즌·화는 회차 참조의 TMDB 시즌 번호·시즌 안 화다. 회차 제목 밖의 정보(줄거리·썸네일)는 방
 * 요약에 없다.
 */

function hasNumbers(
  ref: EpisodeRef,
): ref is EpisodeRef & { season: number; episode: number } {
  return ref.season !== null && ref.episode !== null
}

/**
 * 현재 회차 칩 문구. 시즌을 걸치는 방만 시즌을 붙인다.
 *
 * @return 아직 회차가 없거나 번호를 모르는 회차가 하나라도 있으면 null — 칩을 숨긴다
 */
export function formatNowEpisode(
  room: Pick<RoomSummary, 'episodeRange' | 'nowEpisode'>,
  t: TFunction,
): string | null {
  const { start, end } = room.episodeRange
  const now = room.nowEpisode
  if (
    now === null ||
    !hasNumbers(now) ||
    !hasNumbers(start) ||
    !hasNumbers(end)
  ) {
    return null
  }
  return start.season === end.season
    ? t('cowatch.room.now', { episode: now.episode })
    : t('cowatch.room.nowWithSeason', {
        season: now.season,
        episode: now.episode,
      })
}

/** 회차 범위 문구 — 한 시즌이면 「시즌 1 · 1~4화」, 걸치면 「시즌 1 5화 → 시즌 2 4화」. */
export function formatEpisodeRange(
  range: RoomSummary['episodeRange'],
  t: TFunction,
): string {
  const { start, end } = range
  if (!hasNumbers(start) || !hasNumbers(end)) {
    return t('cowatch.room.rangeUnknown')
  }
  if (start.season === end.season) {
    return t('cowatch.room.range', {
      season: start.season,
      start: start.episode,
      end: end.episode,
    })
  }
  return t('cowatch.room.rangeCross', {
    s1: start.season,
    e1: start.episode,
    s2: end.season,
    e2: end.episode,
  })
}

const MINUTE_MS = 60_000
const HOUR_MS = 60 * MINUTE_MS
const DAY_MS = 24 * HOUR_MS

/** 방 시작 시각을 표시 언어의 상대 시각으로(「5분 전」·「2 hours ago」). */
export function formatStartedAgo(
  createdAt: string,
  language: Language,
  now: number = Date.now(),
): string {
  const elapsed = Math.max(0, now - Date.parse(createdAt))
  const format = new Intl.RelativeTimeFormat(language, { numeric: 'auto' })
  if (elapsed < HOUR_MS) {
    return format.format(-Math.floor(elapsed / MINUTE_MS), 'minute')
  }
  if (elapsed < DAY_MS) {
    return format.format(-Math.floor(elapsed / HOUR_MS), 'hour')
  }
  return format.format(-Math.floor(elapsed / DAY_MS), 'day')
}

/** 시작 시각 줄 — 1분 미만은 「방금 시작」, 그 밖에는 「12분 전 시작」. */
export function formatStarted(
  createdAt: string,
  language: Language,
  t: TFunction,
  now: number = Date.now(),
): string {
  if (now - Date.parse(createdAt) < MINUTE_MS) {
    return t('cowatch.room.startedJustNow')
  }
  return t('cowatch.room.started', {
    time: formatStartedAgo(createdAt, language, now),
  })
}

/**
 * 방장 줄 — 「방장 유하 · 12분 전 시작」. 닉네임이 없으면(해소 실패) 「방장 … · 」를 빼고 시작 시각만
 * 둔다 — 코드도 보이지 않는다.
 */
export function formatHostLine(
  room: Pick<RoomSummary, 'host' | 'createdAt'>,
  language: Language,
  t: TFunction,
  now: number = Date.now(),
): string {
  const started = formatStarted(room.createdAt, language, t, now)
  return room.host.nickname === null
    ? started
    : t('cowatch.room.hostLine', { nickname: room.host.nickname, started })
}

/**
 * 시작 전인 편성 방의 방장 줄 — 「방장 편성봇3」. 편성 방은 시작 전에 미리 열려 「· N분 전 시작」이 방송
 * 시작과 어긋나므로 시작 시각 조각을 뺀다(시작 시각은 커버의 「21:00 시작」이 알린다). 닉네임이 없으면 null이다.
 */
export function formatScheduledHostLine(
  room: Pick<RoomSummary, 'host'>,
  t: TFunction,
): string | null {
  return room.host.nickname === null
    ? null
    : t('cowatch.room.hostOnly', { nickname: room.host.nickname })
}

/**
 * 방 모달·채팅 화면 방 정보의 「범위 · 방장 닉네임 · 시작 시각」 — 방장은 닉네임만 보이고(코드 없음), 닉네임이
 * 없으면 방장 조각째 뺀다.
 */
export function formatRoomDetail(
  room: Pick<RoomSummary, 'episodeRange' | 'createdAt'>,
  hostNickname: string | null,
  language: Language,
  t: TFunction,
): string {
  return [
    formatEpisodeRange(room.episodeRange, t),
    hostNickname === null
      ? null
      : t('cowatch.roomModal.host', { nickname: hostNickname }),
    formatStarted(room.createdAt, language, t),
  ]
    .filter((part) => part !== null)
    .join(' · ')
}
