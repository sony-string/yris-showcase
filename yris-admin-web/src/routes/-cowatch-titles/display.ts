import type { EpisodeAddInput, NetflixManualCheck } from '@/api/cowatch-titles'
import { ApiError } from '@/lib/fetch-client'
import {
  PROVIDERS,
  hasPlayableLink,
  isProvider,
  linkOf,
  providerLabel,
} from '@/lib/cowatch-links'
import type { Provider } from '@/lib/cowatch-links'
import { formatShortTimestamp } from '@/lib/format-timestamp'
import { NetflixExtensionError } from '@/lib/netflix-extension'
import type { NetflixVideo } from '@/lib/netflix-extension'
import { PAGE_SIZE } from '@/lib/pagination'
import { numberConflictsSchema } from '@/schemas/cowatch-titles'
import type {
  CowatchEpisode,
  CowatchTitle,
  NumberConflict,
  OttStatus,
  TmdbPreviewEpisode,
  UnselectableEpisode,
} from '@/schemas/cowatch-titles'
import type { CollectedTitle } from '@/schemas/netflix-extension'
import {
  COWATCH_MESSAGES,
  TitleKindError,
  lastErrorCodeMessage,
  stageLabel,
  unselectableReasonLabel,
} from './messages'

/**
 * 같이보기 작품 화면의 표기·계산(SPEC-FDH-230-web §3.5). 전부 순수 함수다 — 상태 판정은 서버가
 * 하고(LD-6) 여기서는 작품 조회 한 벌에서 **화면이 보여 줄 숫자**만 셈한다.
 */

/** 작품 이름 — 한국어 → 영어 → 「TMDB {id}」(SD-21). */
export function titleName(title: {
  titleKo: string | null
  titleEn: string | null
  tmdbId: number
}): string {
  return title.titleKo ?? title.titleEn ?? `TMDB ${title.tmdbId}`
}

/* ─────────── 작품 종류 (SD-32) ─────────── */

/** 영화 작품인가 — 영화 동작은 `kind`가 `MOVIE`일 때만이고 그 밖은 TV로 그린다(web §3.3). */
export function isMovie(title: { kind: string }): boolean {
  return title.kind === 'MOVIE'
}

/** 회차 번호 자리 — TV는 `S1E25`, 영화는 「영화」(web §3.5 공통 표기). */
export function episodeCode(
  episode: { seasonNumber: number; episodeNumber: number },
  movie: boolean,
): string {
  return movie
    ? COWATCH_MESSAGES.movie
    : `S${episode.seasonNumber}E${episode.episodeNumber}`
}

/**
 * 영화 모양(web §5) — 회차가 하나이고 그 회차 ID가 작품 ID다. 확장은 넷플릭스 영화를 이 모양으로
 * 모은다(SPEC-288 §5.1). 판정은 규약 parse 뒤, 서버에 보내기 전이다.
 */
export function isMovieShape(collected: CollectedTitle): boolean {
  return (
    collected.episodes.length === 1 &&
    collected.episodes[0].videoId === collected.netflixTitleId
  )
}

/**
 * 확장이 모은 결과가 작품 종류와 맞는지 — TV 작품에 영화 모양이거나 영화 작품에 영화 모양이 아니면
 * 올리지 않고 던진다(ARCH LD-14). 서버도 같은 규칙으로 400을 주지만 화면이 먼저 막는다.
 */
export function assertCollectedKind(
  title: { kind: string },
  collected: CollectedTitle,
): void {
  const movieShape = isMovieShape(collected)
  if (isMovie(title) && !movieShape) {
    throw new TitleKindError('series-into-movie')
  }
  if (!isMovie(title) && movieShape) throw new TitleKindError('movie-into-tv')
}

/**
 * 영화 작품에서 확장이 `failed` `netflix-input-rejected` `MOVIE`를 줬다 — 영화를 못 읽는 옛 확장이다.
 * 그 실패를 「새 버전으로 다시 로드」 안내로 바꾼다. 그 밖의 실패와 TV 작품은 그대로 돌려준다.
 */
export function kindAwareCollectFailure(
  title: { kind: string },
  error: unknown,
): unknown {
  return isMovie(title) &&
    error instanceof NetflixExtensionError &&
    error.code === 'netflix-input-rejected' &&
    error.reason === 'MOVIE'
    ? new TitleKindError('outdated-extension')
    : error
}

/** 회차 제목 — 한국어 → 영어 → 「제목 없음」. */
export function episodeTitle(episode: {
  titleKo: string | null
  titleEn: string | null
}): string {
  return episode.titleKo ?? episode.titleEn ?? '제목 없음'
}

/** 통산 번호를 이어진 구간으로 묶는다 — `[25,26,27,30]` → 「25~27화 · 30화」, 빈 배열은 「없음」. */
export function formatRanges(numbers: readonly number[]): string {
  if (numbers.length === 0) return COWATCH_MESSAGES.none
  const sorted = [...new Set(numbers)].sort((a, b) => a - b)
  const ranges: string[] = []
  let start = sorted[0]
  let previous = sorted[0]
  for (const value of [...sorted.slice(1), Number.NaN]) {
    if (value === previous + 1) {
      previous = value
      continue
    }
    ranges.push(start === previous ? `${start}화` : `${start}~${previous}화`)
    start = value
    previous = value
  }
  return ranges.join(' · ')
}

function hasBatchim(word: string): boolean | null {
  const last = word.trim().at(-1)
  if (last === undefined) return null
  const code = last.charCodeAt(0)
  if (code < 0xac00 || code > 0xd7a3) return null
  return (code - 0xac00) % 28 !== 0
}

/** 「은/는」 — 한글이 아니면 「은(는)」으로 둔다. */
export function topicParticle(word: string): string {
  const batchim = hasBatchim(word)
  return batchim === null ? '은(는)' : batchim ? '은' : '는'
}

/** 「을/를」 — 한글이 아니면 「을(를)」으로 둔다. */
export function objectParticle(word: string): string {
  const batchim = hasBatchim(word)
  return batchim === null ? '을(를)' : batchim ? '을' : '를'
}

/** 숫자로 끝나는 말의 「이/가」 — 끝 숫자의 한자어 읽기(영·일·삼·육·칠·팔은 받침)로 가른다. */
export function subjectParticle(word: string): string {
  const last = word.trim().at(-1)
  if (last !== undefined && /\d/.test(last)) {
    return '0136789'.includes(last) ? '이' : '가'
  }
  const batchim = hasBatchim(word)
  return batchim === null ? '이(가)' : batchim ? '이' : '가'
}

/** 「{구간}은(는)」 */
export function withTopic(word: string): string {
  return `${word}${topicParticle(word)}`
}

/** 실패 사유 한 줄 — 「{단계} · {사유}」. */
export function failureLine(lastError: { stage: string; code: string }) {
  return `${stageLabel(lastError.stage)} · ${lastErrorCodeMessage(lastError.code)}`
}

/**
 * 목록의 「마지막 수집」 — 「10분 전」·「3시간 전」·「5일 전」(시안 230.0). 30일이 넘으면 공용 짧은 시각
 * `MM-DD HH:mm`(`lib/format-timestamp`). 파싱이 안 되면 받은 값을 그대로 둔다.
 */
export function relativeTime(iso: string, now: number = Date.now()): string {
  const at = new Date(iso).getTime()
  if (Number.isNaN(at)) return iso
  const minutes = Math.floor((now - at) / 60_000)
  if (minutes < 1) return '방금'
  if (minutes < 60) return `${minutes}분 전`
  const hours = Math.floor(minutes / 60)
  if (hours < 24) return `${hours}시간 전`
  const days = Math.floor(hours / 24)
  if (days <= 30) return `${days}일 전`
  return formatShortTimestamp(iso)
}

/**
 * 목록 칸의 짧은 실패 사유(시안 230.0 「페이지 구조 변경」). 모르는 코드는 긴 문구로 둔다.
 * `lastError.code`는 오류 슬러그다(api §3.3 — 서버 `recordFailure`가 슬러그를 적는다).
 */
/**
 * TVING 실패의 짧은 사유 — 넷플릭스(「넷플릭스 연결 실패」·「페이지 구조 변경」)와 같은 꼴이다
 * (SPEC-FDH-409-admin §3.11 문구 표, SD-31). 목록·정기 갱신이 같이 쓴다.
 */
export const TVING_FAILURE_SHORT = {
  unavailable: 'TVING 연결 실패',
  changed: '응답 구조 변경',
} as const

/** 쿠팡플레이 실패의 짧은 사유 — TVING과 같은 꼴(cowatch-extension#66 계약서 §5.4). */
export const COUPANG_PLAY_FAILURE_SHORT = {
  unavailable: '쿠팡플레이 연결 실패',
  changed: '응답 구조 변경',
} as const

const FAILURE_SHORT: Record<string, string> = {
  'netflix-changed': '페이지 구조 변경',
  'netflix-unavailable': '넷플릭스 연결 실패',
  'tmdb-unavailable': 'TMDB 응답 없음',
  // TMDB(서버 45초)와 넷플릭스(확장 120초)가 같은 코드를 쓴다 — 초를 적지 않는다.
  'collect-timeout': '시간 초과',
  // 고른 에피소드 그룹이 TMDB에서 못 쓰게 바뀌었다(LD-19).
  'tmdb-episode-group-unusable': '에피소드 그룹 못 씀',
  // TVING(SPEC-FDH-409-admin §3.11, SD-31) — 넷플릭스 짧은 사유와 같은 꼴.
  'tving-unavailable': TVING_FAILURE_SHORT.unavailable,
  'tving-changed': TVING_FAILURE_SHORT.changed,
  'coupang-play-unavailable': COUPANG_PLAY_FAILURE_SHORT.unavailable,
  'coupang-play-changed': COUPANG_PLAY_FAILURE_SHORT.changed,
}

export function failureShort(code: string): string {
  return FAILURE_SHORT[code] ?? lastErrorCodeMessage(code)
}

export function runtimeText(value: number | null): string {
  return value === null ? COWATCH_MESSAGES.none : value.toLocaleString('ko-KR')
}

/* ─────────── 단계 상태 (§3.5 작품 화면 머리·스테퍼) ─────────── */

export type StepNumber = 1 | 2 | 3 | 4

export const STEP_NAMES: Record<StepNumber, string> = {
  1: 'TMDB 회차',
  2: 'OTT 링크',
  3: '우리 회차 연결',
  4: '검토·공개',
}

export const STEP_MARKS: Record<StepNumber, string> = {
  1: '①',
  2: '②',
  3: '③',
  4: '④',
}

export interface StepState {
  step: StepNumber
  done: boolean
  /** 완료가 아닐 때의 이름. 완료면 「완료」(④는 「공개 중」). */
  label: string
  /** 이 작품에는 없는 단계 — 영화의 ③(「해당 없음」). */
  notApplicable?: true
}

/** 작품×OTT 상태 중 붙은 OTT(`titleCount` > 0) — 넷플릭스 → TVING → 쿠팡플레이 순(SPEC-FDH-409-admin §3.3). */
export function attachedOttStatus(title: { ottStatus: OttStatus[] }) {
  return title.ottStatus.filter((row) => row.titleCount > 0)
}

/** 붙은 OTT의 이름 — 아는 OTT만(모르는 값은 판정에서 뺀다). */
export function attachedProviders(title: {
  ottStatus: OttStatus[]
}): Provider[] {
  return attachedOttStatus(title)
    .map((row) => row.provider)
    .filter((provider): provider is Provider => isProvider(provider))
}

/** 회차에 링크 줄이 있는 OTT — 붙은 OTT를 모를 때(회차만 받은 계산)의 대신이다. */
function providersIn(episodes: Pick<CowatchEpisode, 'links'>[]): Provider[] {
  const seen = new Set<string>()
  for (const episode of episodes) {
    for (const link of episode.links) seen.add(link.provider)
  }
  return PROVIDERS.filter((provider) => seen.has(provider))
}

/** 붙은 OTT 어느 쪽에든 볼 수 있는 링크가 있는가(④ 고를 수 있는 회차, §3.3). */
export function isPlayableOnAny(
  episode: Pick<CowatchEpisode, 'links'>,
  providers: readonly Provider[],
): boolean {
  return providers.some((provider) => hasPlayableLink(episode, provider))
}

/**
 * ② 상태(SPEC-FDH-409-admin §3.11) — 붙은 OTT가 없거나 링크 0 → 「진행 중」, 붙은 OTT 중 `missing`이
 * 있으면 「확인 필요」, 그 밖 「완료」. 셈은 서버 `ottStatus`가 한다.
 */
function ottStepState(title: CowatchTitle): StepState {
  const attached = attachedOttStatus(title)
  const links = attached.reduce((sum, row) => sum + row.linkCount, 0)
  if (attached.length === 0 || links === 0) {
    return { step: 2, done: false, label: '진행 중' }
  }
  if (attached.some((row) => row.missing)) {
    return { step: 2, done: false, label: '확인 필요' }
  }
  return { step: 2, done: true, label: '완료' }
}

export function stepStates(title: CowatchTitle): StepState[] {
  const episodes = title.episodes
  const runtimeEmpty = episodes.some((episode) => episode.runtimeSec === null)
  const allConnected = episodes.every((episode) => episode.episodeId !== null)

  return [
    {
      step: 1,
      done: !runtimeEmpty,
      label: runtimeEmpty ? '확인 필요' : '완료',
    },
    ottStepState(title),
    isMovie(title)
      ? {
          step: 3,
          done: false,
          label: COWATCH_MESSAGES.notApplicable,
          notApplicable: true,
        }
      : {
          step: 3,
          done: title.anime !== null && allConnected,
          label:
            title.anime === null
              ? '미연결'
              : allConnected
                ? '완료'
                : '확인 필요',
        },
    {
      step: 4,
      done: title.published,
      label: title.published ? '공개 중' : '비공개',
    },
  ]
}

/** 스테퍼 칸 뒤의 표시 — 완료면 ✓, 아니면 상태 이름. */
export function stepMark(state: StepState): string {
  return state.done ? '✓' : state.label
}

/** 머리 칩 — 「② 확인 필요」 꼴. */
export function stepChip(state: StepState): string {
  return `${STEP_MARKS[state.step]} ${state.label}`
}

/* ─────────── ① 러닝타임 ─────────── */

/** 입력이 「1 이상 정수(초)」인가. */
export function parseRuntimeInput(value: string): number | null | 'invalid' {
  const trimmed = value.trim()
  if (trimmed === '') return null
  if (!/^\d+$/.test(trimmed)) return 'invalid'
  const seconds = Number(trimmed)
  return seconds >= 1 && seconds <= 2_147_483_647 ? seconds : 'invalid'
}

/**
 * 「저장」이 켜지는 때 — 입력이 비었으면 출처가 `MANUAL`일 때(TMDB로 되돌림), 값이 있으면 출처가
 * `TMDB`이거나 값이 다를 때(web §3.5 ①). 형식이 틀린 입력은 켜 두고 누를 때 문구를 보인다.
 */
export function canSaveRuntime(
  input: string,
  episode: Pick<CowatchEpisode, 'runtimeSec' | 'runtimeSource'>,
): boolean {
  if (input.trim() === '') return episode.runtimeSource === 'MANUAL'
  const parsed = parseRuntimeInput(input)
  if (parsed === 'invalid') return true
  return episode.runtimeSource === 'TMDB' || parsed !== episode.runtimeSec
}

/**
 * 직접 추가한 회차는 TMDB 값이 없어 비우고 저장(TMDB로 되돌림)이 없다(SD-37) — 빈 입력이면 끈다.
 * 그 밖은 `canSaveRuntime`과 같다.
 */
export function canSaveEpisodeRuntime(
  input: string,
  episode: Pick<
    CowatchEpisode,
    'runtimeSec' | 'runtimeSource' | 'manuallyAdded'
  >,
): boolean {
  if (episode.manuallyAdded && input.trim() === '') return false
  return canSaveRuntime(input, episode)
}

/**
 * 손으로 고친 러닝타임인가 — 직접 추가한 회차는 TMDB 값이 없어 러닝타임이 늘 `MANUAL`이다. 고친 값이
 * 아니라 세지 않는다(SD-37). ① 「수동」 알약과 ④ 「손으로 고친 값」이 같은 기준을 쓴다.
 */
function isRuntimeFixed(
  episode: Pick<CowatchEpisode, 'runtimeSource' | 'manuallyAdded'>,
): boolean {
  return episode.runtimeSource === 'MANUAL' && !episode.manuallyAdded
}

/**
 * ① 「회차별 러닝타임」 머리 알약 수(web §3.5 ①) — 넷을 더하면 회차 수다. 직접 추가한 회차는 「수동」이
 * 아니라 「직접 추가」로 센다.
 */
export function runtimeCounts(
  episodes: readonly Pick<
    CowatchEpisode,
    'runtimeSec' | 'runtimeSource' | 'manuallyAdded'
  >[],
) {
  const filled = episodes.filter((episode) => episode.runtimeSec !== null)
  return {
    tmdb: filled.filter((episode) => episode.runtimeSource === 'TMDB').length,
    manual: filled.filter(isRuntimeFixed).length,
    added: filled.filter((episode) => episode.manuallyAdded).length,
    empty: episodes.length - filled.length,
  }
}

/* ─────────── ① 시즌·화 번호 (SD-35~SD-38) ─────────── */

/** 「S1E29」 — 시즌·화 칸과 겹침 목록이 같이 쓴다. */
export function seasonEpisodeCode(
  seasonNumber: number | null,
  episodeNumber: number | null,
): string {
  return `S${seasonNumber ?? '?'}E${episodeNumber ?? '?'}`
}

/** 직접 고친 번호인가 — 직접 추가한 회차는 늘 `MANUAL`이라 「직접 추가」로만 그린다. */
export function isManualNumber(
  episode: Pick<CowatchEpisode, 'numberSource' | 'manuallyAdded'>,
): boolean {
  return episode.numberSource === 'MANUAL' && !episode.manuallyAdded
}

/**
 * 시즌·화 칸 아래 흐린 줄 — TMDB 원래 번호가 같이보기 번호와 다르면 「TMDB S1E29」(그룹·직접 번호).
 * 같거나 직접 추가한 회차(TMDB 번호 없음)면 null.
 */
export function tmdbNumberNote(
  episode: Pick<
    CowatchEpisode,
    'seasonNumber' | 'episodeNumber' | 'tmdbSeasonNumber' | 'tmdbEpisodeNumber'
  >,
): string | null {
  if (episode.tmdbSeasonNumber === null || episode.tmdbEpisodeNumber === null) {
    return null
  }
  if (
    episode.tmdbSeasonNumber === episode.seasonNumber &&
    episode.tmdbEpisodeNumber === episode.episodeNumber
  ) {
    return null
  }
  return `TMDB ${seasonEpisodeCode(episode.tmdbSeasonNumber, episode.tmdbEpisodeNumber)}`
}

/** 「자동 번호로 되돌리기」를 둘 행 — 직접 고친 TMDB 회차이고 자동 번호가 있다(SD-36). */
export function canRevertNumber(
  episode: Pick<
    CowatchEpisode,
    'numberSource' | 'manuallyAdded' | 'autoSeasonNumber' | 'autoEpisodeNumber'
  >,
): boolean {
  return (
    isManualNumber(episode) &&
    episode.autoSeasonNumber !== null &&
    episode.autoEpisodeNumber !== null
  )
}

/** 시즌·화 번호 범위 — 서버 본문 검사와 같다(SPEC-FDH-230-api §3.5, 정수 1~100,000). */
export const MAX_EPISODE_NUMBER = 100_000

/** 시즌·화 입력 — 「1 이상 정수」(상한 `MAX_EPISODE_NUMBER`). */
export function parseNumberInput(value: string): number | 'invalid' {
  const trimmed = value.trim()
  if (!/^\d+$/.test(trimmed)) return 'invalid'
  const parsed = Number(trimmed)
  return parsed >= 1 && parsed <= MAX_EPISODE_NUMBER ? parsed : 'invalid'
}

/**
 * 번호 「저장」이 켜지는 때 — 두 칸이 다 차 있고 지금 번호와 다를 때. 형식이 틀린 입력은 켜 두고
 * 누를 때 문구를 보인다(러닝타임과 같은 방식).
 */
export function canSaveNumber(
  seasonInput: string,
  episodeInput: string,
  episode: Pick<CowatchEpisode, 'seasonNumber' | 'episodeNumber'>,
): boolean {
  if (seasonInput.trim() === '' || episodeInput.trim() === '') return false
  const season = parseNumberInput(seasonInput)
  const number = parseNumberInput(episodeInput)
  if (season === 'invalid' || number === 'invalid') return true
  return season !== episode.seasonNumber || number !== episode.episodeNumber
}

/**
 * 회차 추가 폼의 처음 번호 — 가장 큰 시즌의 다음 화(시즌 끝, SD-37). 회차가 없으면 1시즌 1화.
 * 어드민이 고쳐 빈 번호로 넣을 수 있다.
 */
export function nextEpisodeSlot(
  episodes: Pick<CowatchEpisode, 'seasonNumber' | 'episodeNumber'>[],
): { seasonNumber: number; episodeNumber: number } {
  if (episodes.length === 0) return { seasonNumber: 1, episodeNumber: 1 }
  const seasonNumber = Math.max(
    1,
    ...episodes.map((episode) => episode.seasonNumber),
  )
  const last = Math.max(
    0,
    ...episodes
      .filter((episode) => episode.seasonNumber === seasonNumber)
      .map((episode) => episode.episodeNumber),
  )
  return { seasonNumber, episodeNumber: last + 1 }
}

export interface EpisodeAddDraft {
  seasonNumber: string
  episodeNumber: string
  runtimeSec: string
  titleKo: string
  titleEn: string
  airDate: string
}

const AIR_DATE = /^\d{4}-\d{2}-\d{2}$/

function isCalendarDate(value: string): boolean {
  if (!AIR_DATE.test(value)) return false
  const date = new Date(`${value}T00:00:00Z`)
  return !Number.isNaN(date.getTime()) && date.toISOString().startsWith(value)
}

/**
 * 회차 추가 폼 → #31 본문. 시즌·화·러닝타임은 1 이상 정수로 꼭, 제목은 앞뒤 공백을 빼고 비면 null,
 * 방영일은 비면 null·아니면 `YYYY-MM-DD`(SD-37). 어긋나면 첫 문구 하나를 돌려준다.
 */
export function parseEpisodeAddDraft(
  draft: EpisodeAddDraft,
): { input: EpisodeAddInput } | { error: string } {
  const seasonNumber = parseNumberInput(draft.seasonNumber)
  const episodeNumber = parseNumberInput(draft.episodeNumber)
  if (seasonNumber === 'invalid' || episodeNumber === 'invalid') {
    return { error: COWATCH_MESSAGES.numberFormat }
  }
  const runtimeSec = parseRuntimeInput(draft.runtimeSec)
  if (runtimeSec === null || runtimeSec === 'invalid') {
    return { error: COWATCH_MESSAGES.runtimeFormat }
  }
  const airDate = draft.airDate.trim()
  if (airDate !== '' && !isCalendarDate(airDate)) {
    return { error: COWATCH_MESSAGES.airDateFormat }
  }
  const text = (value: string) => (value.trim() === '' ? null : value.trim())
  return {
    input: {
      seasonNumber,
      episodeNumber,
      runtimeSec,
      titleKo: text(draft.titleKo),
      titleEn: text(draft.titleEn),
      airDate: airDate === '' ? null : airDate,
    },
  }
}

/** 그 회차가 든 쪽(20화씩, `lib/pagination`) — 없으면 1쪽. 통산 순으로 그린 표 기준이다. */
export function pageOfEpisode(
  episodes: Pick<CowatchEpisode, 'cowatchEpisodeId'>[],
  cowatchEpisodeId: number,
): number {
  const index = episodes.findIndex(
    (episode) => episode.cowatchEpisodeId === cowatchEpisodeId,
  )
  return index < 0 ? 1 : Math.floor(index / PAGE_SIZE) + 1
}

/** 409 `cowatch-episode-number-conflict`의 확장 칸 `conflicts` — 모양이 어긋나면 null(문구만 보인다). */
export function numberConflictsOf(error: unknown): NumberConflict[] | null {
  if (!(error instanceof ApiError)) return null
  if (error.type !== 'cowatch-episode-number-conflict') return null
  const parsed = numberConflictsSchema.safeParse(error.body?.conflicts)
  return parsed.success ? parsed.data : null
}

/** 겹친 회차 하나 — 작품 조회에 있으면 통산·제목·번호 출처, 새 TMDB 회차면 TMDB 번호만. */
function conflictEpisodeText(
  episode: NumberConflict['episodes'][number],
  episodes: CowatchEpisode[],
): string {
  const tmdb =
    episode.tmdbSeasonNumber === null || episode.tmdbEpisodeNumber === null
      ? null
      : `TMDB ${seasonEpisodeCode(episode.tmdbSeasonNumber, episode.tmdbEpisodeNumber)}`
  if (episode.cowatchEpisodeId === null) {
    // 행도 TMDB 번호도 없으면 지금 직접 추가하려는 회차다(#31).
    return tmdb === null ? '추가하려는 회차' : `새 TMDB 회차 (${tmdb})`
  }
  const known = episodes.find(
    (row) => row.cowatchEpisodeId === episode.cowatchEpisodeId,
  )
  if (known === undefined) {
    return `회차 #${episode.cowatchEpisodeId}${tmdb === null ? '' : ` (${tmdb})`}`
  }
  const origin = known.manuallyAdded
    ? COWATCH_MESSAGES.manuallyAdded
    : isManualNumber(known)
      ? `${COWATCH_MESSAGES.numberManual}${tmdb === null ? '' : ` · ${tmdb}`}`
      : tmdb
  return `통산 ${known.cumulativeNumber}화 ${episodeTitle(known)}${origin === null ? '' : ` (${origin})`}`
}

/**
 * 겹침 목록(SD-38) — 겹친 번호마다 한 줄, 「S2E1: 통산 29화 제목 (TMDB S1E29) · 새 TMDB 회차 (TMDB
 * S1E39)」 꼴. 회차는 작품 조회에서 찾아 사람이 읽는 이름으로 바꾼다.
 */
export function conflictLines(
  conflicts: NumberConflict[],
  episodes: CowatchEpisode[],
): string[] {
  return conflicts.map(
    (conflict) =>
      `${seasonEpisodeCode(conflict.seasonNumber, conflict.episodeNumber)}: ${conflict.episodes
        .map((episode) => conflictEpisodeText(episode, episodes))
        .join(' · ')}`,
  )
}

/* ─────────── 저장 전 표 (작품 추가 시안 1C) ─────────── */

export interface PreviewChips {
  episodeCount: number
  seasonCount: number
  specialsSkipped: number
  upcomingSkipped: number
  runtimeEmpty: number
}

export function previewChips(preview: {
  episodes: TmdbPreviewEpisode[]
  specialsSkipped: number
  upcomingSkipped: number
}): PreviewChips {
  return {
    episodeCount: preview.episodes.length,
    seasonCount: new Set(
      preview.episodes.map((episode) => episode.seasonNumber),
    ).size,
    specialsSkipped: preview.specialsSkipped,
    upcomingSkipped: preview.upcomingSkipped,
    runtimeEmpty: preview.episodes.filter(
      (episode) => episode.runtimeSec === null,
    ).length,
  }
}

/* ─────────── ② 넷플릭스 ─────────── */

export interface DetachCounts {
  /** 비울 링크 수(지금 링크가 있는 칸). */
  linked: number
  auto: number
  manual: number
  /** 그 작품의 사라짐 표시 수. */
  gone: number
  /** 비울 칸의 통산 번호(링크·사라짐 모두). */
  cumulativeNumbers: number[]
}

/** 그 OTT 작품이 출처인 링크 줄(링크·사라짐). */
function sourcedLinks(
  episodes: CowatchEpisode[],
  provider: Provider,
  titleId: string,
) {
  return episodes.flatMap((episode) => {
    const link = linkOf(episode, provider)
    return link !== null && link.titleId === titleId ? [{ episode, link }] : []
  })
}

/**
 * OTT 작품 떼기의 확인창 숫자 — 그 작품을 출처로 가진 칸만 센다(SD-26). 넷플릭스·TVING 같은 셈이다
 * (`titleId`는 와이어 문자열 — 넷플릭스는 10진 문자열).
 */
export function detachCounts(
  episodes: CowatchEpisode[],
  provider: Provider,
  titleId: string,
): DetachCounts {
  const own = sourcedLinks(episodes, provider, titleId)
  const linked = own.filter(({ episode }) => hasPlayableLink(episode, provider))
  return {
    linked: linked.length,
    auto: linked.filter(({ link }) => link.linkSource === 'AUTO').length,
    manual: linked.filter(({ link }) => link.linkSource === 'MANUAL').length,
    gone: own.filter(({ link }) => link.goneVideoId !== null).length,
    cumulativeNumbers: own.map(({ episode }) => episode.cumulativeNumber),
  }
}

/** 「n화 끼움」 — 그 작품이 출처이고 링크가 있는 회차 수. */
export function insertedCount(
  episodes: CowatchEpisode[],
  provider: Provider,
  titleId: string,
): number {
  return sourcedLinks(episodes, provider, titleId).filter(({ episode }) =>
    hasPlayableLink(episode, provider),
  ).length
}

/** 회차 표 칩 — 자동·직접·사라짐·빔(링크 없는 회차, 사라짐 포함) — 그 탭의 OTT로 센다. */
export function linkChips(episodes: CowatchEpisode[], provider: Provider) {
  const playable = (episode: CowatchEpisode) =>
    hasPlayableLink(episode, provider)
  const sourceOf = (episode: CowatchEpisode) =>
    linkOf(episode, provider)?.linkSource ?? null
  return {
    auto: episodes.filter(
      (episode) => playable(episode) && sourceOf(episode) === 'AUTO',
    ).length,
    manual: episodes.filter(
      (episode) => playable(episode) && sourceOf(episode) === 'MANUAL',
    ).length,
    gone: episodes.filter(
      (episode) =>
        !playable(episode) && linkOf(episode, provider)?.goneVideoId != null,
    ).length,
    empty: episodes.filter((episode) => !playable(episode)).length,
  }
}

/** 미리 모은 결과의 시즌별 화수 — 넷플릭스가 준 순서(시즌 순)를 지킨다. 이름이 없으면 「없음」. */
export function seasonCounts(
  episodes: { seasonName: string | null }[],
): { seasonName: string; count: number }[] {
  const counts: { seasonName: string; count: number }[] = []
  for (const episode of episodes) {
    const seasonName = episode.seasonName ?? COWATCH_MESSAGES.none
    const last = counts.at(-1)
    if (last && last.seasonName === seasonName) last.count += 1
    else counts.push({ seasonName, count: 1 })
  }
  return counts
}

/**
 * 넷플릭스 제목을 물을 회차 ID — 링크 ID와 붙은 작품의 남는 회차, 정렬·중복 제거(web §3.2). 제목 조회
 * 키가 이 목록이라 쓰기 응답으로 링크가 바뀌면 키도 바뀐다.
 */
export function netflixVideoIdsOf(title: CowatchTitle): number[] {
  const ids = new Set<number>()
  for (const episode of title.episodes) {
    const videoId = hasPlayableLink(episode, 'NETFLIX')
      ? linkOf(episode, 'NETFLIX')?.videoId
      : null
    if (videoId != null) ids.add(Number(videoId))
  }
  for (const attached of title.netflixTitles) {
    for (const videoId of attached.leftoverVideoIds) ids.add(videoId)
  }
  return [...ids].sort((a, b) => a - b)
}

/**
 * 다시 수집의 직접 링크 확인 대상(web §5) — 출처 작품의 이번 목록에 없는 ⓐ 직접 링크 ID와 ⓑ 사라진
 * 링크 ID. 사라진 행은 응답 `linkSource`가 null이라 종류로 거르지 않는다 — 서버가 자기 대상의 답만
 * 읽는다. 출처 작품을 이번에 모으지 않았으면(그사이 떼어짐) 대상이 아니다.
 */
export function manualCheckTargets(
  episodes: CowatchEpisode[],
  collected: CollectedTitle[],
): number[] {
  const listed = new Map(
    collected.map((title) => [
      title.netflixTitleId,
      new Set(title.episodes.map((episode) => episode.videoId)),
    ]),
  )
  const targets = new Set<number>()
  for (const episode of episodes) {
    const link = linkOf(episode, 'NETFLIX')
    if (link === null) continue
    const ids = listed.get(Number(link.titleId))
    if (ids === undefined) continue
    const videoId = link.videoId === null ? null : Number(link.videoId)
    const goneVideoId =
      link.goneVideoId === null ? null : Number(link.goneVideoId)
    if (
      hasPlayableLink(episode, 'NETFLIX') &&
      link.linkSource === 'MANUAL' &&
      videoId !== null &&
      !ids.has(videoId)
    ) {
      targets.add(videoId)
    } else if (goneVideoId !== null && !ids.has(goneVideoId)) {
      targets.add(goneVideoId)
    }
  }
  return [...targets]
}

/** 확장 `lookup` 답을 다시 수집 본문 `manualChecks`로 옮긴다. 대상 밖 줄은 싣지 않는다. */
export function toManualChecks(
  targets: readonly number[],
  videos: readonly NetflixVideo[],
): NetflixManualCheck[] {
  const wanted = new Set(targets)
  return videos
    .filter((video) => wanted.has(video.videoId))
    .map((video) => ({
      videoId: video.videoId,
      parentShowId: video.parentShowId,
      type: video.type,
    }))
}

export function netflixTitleUrl(netflixTitleId: number) {
  return `https://www.netflix.com/title/${netflixTitleId}`
}

export function netflixWatchUrl(netflixVideoId: number | string) {
  return `https://www.netflix.com/watch/${netflixVideoId}`
}

/** TVING 작품 페이지(붙은 작품 줄 코드 링크, §3.11). */
export function tvingTitleUrl(tvingTitleId: string) {
  return `https://www.tving.com/contents/${tvingTitleId}`
}

/** TVING 재생 페이지(회차 표 코드 링크, §3.11). */
export function tvingPlayerUrl(videoId: string) {
  return `https://www.tving.com/player/${videoId}`
}

/** 쿠팡플레이 작품 페이지(붙은 작품 줄 ID 링크, 계약서 §2). */
export function coupangPlayTitleUrl(coupangPlayTitleId: string) {
  return `https://www.coupangplay.com/titles?titleId=${coupangPlayTitleId}`
}

/** 쿠팡플레이 재생 페이지(회차 표 ID 링크, 계약서 §2). */
export function coupangPlayWatchUrl(videoId: string) {
  return `https://www.coupangplay.com/play/${videoId}/episode`
}

/** 긴 UUID의 앞 8자리 — 표 칸 표기(전체는 링크·제목 속성). */
export function shortUuid(id: string) {
  return id.slice(0, 8)
}

/* ─────────── ② TVING (SPEC-FDH-409-admin §3.11) ─────────── */

/** 붙은 TVING 작품(붙인 순). */
export function attachedTvingTitles(title: Pick<CowatchTitle, 'ottTitles'>) {
  return title.ottTitles.filter((attached) => attached.provider === 'TVING')
}

/**
 * 첫 작품의 시작 회차 기본값(SD-12) — TVING 링크 줄(링크·사라짐)이 없고 TMDB에서 빠지지 않은 맨 앞
 * 회차(통산 순). 빈 회차가 없으면 null.
 */
export function firstEmptyTvingEpisode(
  episodes: CowatchEpisode[],
): number | null {
  const empty = [...episodes]
    .sort((a, b) => a.cumulativeNumber - b.cumulativeNumber)
    .find(
      (episode) => linkOf(episode, 'TVING') === null && !episode.tmdbMissing,
    )
  return empty?.cowatchEpisodeId ?? null
}

/**
 * 고른 순서 `index`(0부터) 작품의 시작 회차 기본값 — 첫 작품은 빈 맨 앞 회차, 둘째부터 「앞 작품
 * 다음」(null). 어드민이 고르면 그 값이 이긴다.
 */
export function tvingStartDefault(
  episodes: CowatchEpisode[],
  index: number,
): number | null {
  return index === 0 ? firstEmptyTvingEpisode(episodes) : null
}

/* ─────────── ② 쿠팡플레이 (cowatch-extension#66 계약서 §5.4) ─────────── */

/** 붙은 쿠팡플레이 작품(붙인 순). */
export function attachedCoupangPlayTitles(
  title: Pick<CowatchTitle, 'ottTitles'>,
) {
  return title.ottTitles.filter(
    (attached) => attached.provider === 'COUPANG_PLAY',
  )
}

/**
 * 쿠팡플레이 작품의 시작 회차 기본값 — 쿠팡플레이 링크 줄(링크·사라짐)이 없고 TMDB에서 빠지지 않은 맨
 * 앞 회차(통산 순). 빈 회차가 없으면 null(「앞 작품 다음」).
 */
export function firstEmptyCoupangPlayEpisode(
  episodes: CowatchEpisode[],
): number | null {
  const empty = [...episodes]
    .sort((a, b) => a.cumulativeNumber - b.cumulativeNumber)
    .find(
      (episode) =>
        linkOf(episode, 'COUPANG_PLAY') === null && !episode.tmdbMissing,
    )
  return empty?.cowatchEpisodeId ?? null
}

/** 통산 번호를 시즌별 구간으로 — 「2기 1~5화 · 3기 1화」(미리보기 짝 요약, W6). */
export function seasonRanges(
  episodes: Pick<CowatchEpisode, 'seasonNumber' | 'episodeNumber'>[],
): string {
  const bySeason = new Map<number, number[]>()
  for (const episode of episodes) {
    const list = bySeason.get(episode.seasonNumber) ?? []
    list.push(episode.episodeNumber)
    bySeason.set(episode.seasonNumber, list)
  }
  return [...bySeason]
    .map(([season, numbers]) => `${season}기 ${formatRanges(numbers)}`)
    .join(' · ')
}

/* ─────────── ④ 검토·공개 ─────────── */

/** 붙은 OTT 링크 중 사라진 링크가 있는가(④ 사유 `GONE`, §3.3). */
function hasGoneLink(episode: CowatchEpisode, providers: readonly Provider[]) {
  return providers.some(
    (provider) => linkOf(episode, provider)?.goneVideoId != null,
  )
}

/**
 * 고를 수 없는 회차 — 붙은 OTT 어느 쪽에도 볼 수 있는 링크가 없는 회차(사라짐 포함, SPEC-FDH-409-admin
 * §3.3 ④). 러닝타임만 빈 회차·미연결은 들지 않는다. `providers`를 안 주면 회차에 링크 줄이 있는 OTT로 본다.
 */
export function unselectableOf(
  episodes: CowatchEpisode[],
  providers: readonly Provider[] = providersIn(episodes),
) {
  const empty = episodes.filter(
    (episode) => !isPlayableOnAny(episode, providers),
  )
  return {
    noLink: empty
      .filter((episode) => !hasGoneLink(episode, providers))
      .map((episode) => episode.cumulativeNumber),
    gone: empty
      .filter((episode) => hasGoneLink(episode, providers))
      .map((episode) => episode.cumulativeNumber),
  }
}

/** 「링크 없음 {구간} · 사라짐 {구간}은(는)」 — 없는 사유는 뺀다. 둘 다 없으면 null. */
function unselectablePhrase(groups: { label: string; numbers: number[] }[]) {
  const parts = groups
    .filter((group) => group.numbers.length > 0)
    .map((group) => `${group.label} ${formatRanges(group.numbers)}`)
  if (parts.length === 0) return null
  return withTopic(parts.join(' · '))
}

/** 공개 켜기 확인창 설명 — 화면 계산이다(web §5). */
export function publishConfirmDescription(
  episodes: CowatchEpisode[],
  providers?: readonly Provider[],
): string {
  const { noLink, gone } = unselectableOf(episodes, providers)
  const phrase = unselectablePhrase([
    { label: '링크 없음', numbers: noLink },
    { label: '사라짐', numbers: gone },
  ])
  return phrase === null
    ? '모든 회차를 고를 수 있다'
    : `${phrase} 같이보기에서 고를 수 없다`
}

/** 켠 뒤 안내 — 응답 `unselectableEpisodes`로 그린다. 화면 계산과 다르면 응답이 이긴다. */
export function publishedNotice(unselectable: UnselectableEpisode[]): string {
  const byReason = (reason: string) =>
    unselectable
      .filter((episode) => episode.reason === reason)
      .map((episode) => episode.cumulativeNumber)
  const known = ['NO_LINK', 'GONE']
  const groups = [
    ...known.map((reason) => ({
      label: unselectableReasonLabel(reason),
      numbers: byReason(reason),
    })),
    // 모르는 사유도 빠뜨리지 않는다 — 원문 이름으로 묶는다.
    ...[...new Set(unselectable.map((episode) => episode.reason))]
      .filter((reason) => !known.includes(reason))
      .map((reason) => ({ label: reason, numbers: byReason(reason) })),
  ]
  const phrase = unselectablePhrase(groups)
  return phrase === null
    ? '공개했다. 모든 회차를 고를 수 있다'
    : `공개했다. ${phrase} 같이보기에서 고를 수 없다`
}

export interface ReviewItem {
  key: string
  text: string
  step: StepNumber
  /** ② 이동의 탭 — OTT 실패 줄이면 그 OTT 탭으로 연다(§3.11 실패 이동). */
  ott?: OttTab
}

/** ② 탭 주소 값(`?ott=`) — 모르는 값·없음은 넷플릭스(§3.11). */
export type OttTab = 'netflix' | 'tving' | 'coupang-play'

export function ottTabOf(provider: string): OttTab {
  if (provider === 'TVING') return 'tving'
  if (provider === 'COUPANG_PLAY') return 'coupang-play'
  return 'netflix'
}

/** 사라진 링크의 OTT 이름 — 하나면 그 이름, 섞이면 「OTT」. */
function goneOttName(episodes: CowatchEpisode[], numbers: number[]) {
  const providers = new Set<string>()
  for (const episode of episodes) {
    if (!numbers.includes(episode.cumulativeNumber)) continue
    for (const link of episode.links) {
      if (link.videoId === null && link.goneVideoId !== null) {
        providers.add(link.provider)
      }
    }
  }
  return providers.size === 1 ? providerLabel([...providers][0]) : 'OTT'
}

/** 실패 이동(§3.11) — 옛 `lastError`(TMDB)면 ①, 아니면 실패한 OTT 탭의 ②. 실패가 없으면 null. */
export function failureTarget(
  title: Pick<CowatchTitle, 'lastError' | 'ottStatus'>,
): { step: StepNumber; ott?: OttTab } | null {
  if (title.lastError !== null) return { step: 1 }
  const failed = attachedOttStatus(title).find((row) => row.lastError !== null)
  return failed === undefined
    ? null
    : { step: 2, ott: ottTabOf(failed.provider) }
}

/** ③ 참고 줄 — 미연결이거나 안 이은 회차가 있을 때. 다 이었으면 null. */
function animeReviewItem(title: CowatchTitle): ReviewItem | null {
  if (title.anime === null) {
    return { key: 'anime', text: '우리 회차와 아직 안 이었다', step: 3 }
  }
  const unconnected = title.episodes
    .filter((episode) => episode.episodeId === null)
    .map((episode) => episode.cumulativeNumber)
  return unconnected.length === 0
    ? null
    : {
        key: 'anime',
        text: `${withTopic(formatRanges(unconnected))} 우리 회차와 안 이었다`,
        step: 3,
      }
}

/** 「볼 것」 목록 — 줄마다 고칠 단계 링크를 단다(web §3.5 ④). */
export function reviewItems(title: CowatchTitle): ReviewItem[] {
  const items: ReviewItem[] = []
  const { noLink, gone } = unselectableOf(
    title.episodes,
    attachedProviders(title),
  )
  if (noLink.length > 0) {
    items.push({
      key: 'no-link',
      text: `${withTopic(formatRanges(noLink))} 링크가 없어 같이보기에서 고를 수 없다`,
      step: 2,
    })
  }
  if (gone.length > 0) {
    items.push({
      key: 'gone',
      text: `${withTopic(formatRanges(gone))} ${goneOttName(title.episodes, gone)}에서 사라져 같이보기에서 고를 수 없다`,
      step: 2,
    })
  }
  const runtimeEmpty = title.episodes
    .filter((episode) => episode.runtimeSec === null)
    .map((episode) => episode.cumulativeNumber)
  if (runtimeEmpty.length > 0) {
    items.push({
      key: 'runtime',
      text: `${withTopic(formatRanges(runtimeEmpty))} 러닝타임이 없다`,
      step: 1,
    })
  }
  // 영화는 우리 회차 연결이 없다 — 참고 줄을 싣지 않는다(SD-32).
  const anime = isMovie(title) ? null : animeReviewItem(title)
  if (anime !== null) items.push(anime)
  if (title.lastError !== null) {
    items.push({
      key: 'last-error',
      text: failureLine(title.lastError),
      step: title.lastError.stage === 'TMDB' ? 1 : 2,
    })
  }
  // OTT 실패는 상태 행에 따로 남는다(SD-14) — 줄마다 그 OTT 탭으로 간다.
  for (const row of attachedOttStatus(title)) {
    if (row.lastError === null) continue
    items.push({
      key: `ott-error-${row.provider}`,
      text: failureLine(row.lastError),
      step: 2,
      ott: ottTabOf(row.provider),
    })
  }
  return items
}

export function reviewCards(title: CowatchTitle) {
  const total = title.episodes.length
  const runtimeEmpty = title.episodes.filter(
    (episode) => episode.runtimeSec === null,
  ).length
  const providers = attachedProviders(title)
  return {
    links: `${title.episodes.filter((episode) => isPlayableOnAny(episode, providers)).length} / ${total}`,
    runtime: runtimeEmpty === 0 ? '이상 없음' : `빈 ${runtimeEmpty}화`,
    manualRuntime: title.episodes.filter(isRuntimeFixed).length,
    connection: isMovie(title)
      ? COWATCH_MESSAGES.notApplicable
      : title.anime === null
        ? '미연결'
        : `${title.episodes.filter((episode) => episode.episodeId !== null).length} / ${total}`,
  }
}

/* ─────────── 포스터 칸 표기·사전 검사 ─────────── */

// 정본은 가이드 커버와 함께 쓰는 공용 포스터 부품이다(SPEC-FDH-135-form 작업 7).
export {
  MAX_POSTER_SOURCE_BYTES,
  POSTER_ACCEPT,
  POSTER_LABELS,
  POSTER_REJECTION_DETAIL,
  posterRejection,
  posterRejectionTitle,
} from '@/components/poster/poster-files'

/* ─────────── 이력 내용 칸 ─────────── */

const DETAIL_LIMIT = 100

/** `detail`의 키·값을 ` · `로 이은 한 줄(100자에서 자름). */
export function detailSummary(detail: Record<string, unknown> | null): string {
  if (detail === null) return COWATCH_MESSAGES.none
  const line = Object.entries(detail)
    .map(
      ([key, value]) =>
        `${key}: ${typeof value === 'string' ? value : JSON.stringify(value)}`,
    )
    .join(' · ')
  return line.length > DETAIL_LIMIT ? `${line.slice(0, DETAIL_LIMIT)}…` : line
}

/** 실패 줄이면 「{단계} · {사유}」, 아니면 null. */
export function failedDetailLine(
  detail: Record<string, unknown> | null,
): string | null {
  if (detail?.outcome !== 'FAILED') return null
  const stage = typeof detail.stage === 'string' ? detail.stage : ''
  const code = typeof detail.code === 'string' ? detail.code : ''
  return failureLine({ stage, code })
}
