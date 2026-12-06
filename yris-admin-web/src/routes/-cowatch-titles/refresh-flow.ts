import {
  refreshCoupangPlay,
  refreshNetflix,
  refreshTving,
  reportCoupangPlayRefreshFailure,
  reportNetflixRefreshFailure,
  reportTvingRefreshFailure,
} from '@/api/cowatch-titles'
import { hasPlayableLink, linkOf } from '@/lib/cowatch-links'
import type { Provider } from '@/lib/cowatch-links'
import { NetflixExtensionError } from '@/lib/netflix-extension'
import type { NetflixVideo } from '@/lib/netflix-extension'
import type {
  CoupangPlayCollect,
  CowatchEpisode,
  CowatchTitle,
  CowatchTitleWrite,
  NetflixCollect,
  TmdbRefresh,
  TvingCollect,
} from '@/schemas/cowatch-titles'
import type {
  CollectedTitle,
  CoupangPlayCollectedTitle,
  TvingCollectedTitle,
} from '@/schemas/netflix-extension'
import {
  assertCollectedKind,
  attachedProviders,
  episodeCode,
  episodeTitle,
  failureShort,
  isMovie,
  isPlayableOnAny,
  kindAwareCollectFailure,
  manualCheckTargets,
  toManualChecks,
} from './display'
import {
  REFRESH_MESSAGES,
  describeFailure,
  linkSourceLabel,
  slugOf,
} from './messages'
import type { FailureContext } from './messages'
import type { NetflixExtension } from './use-netflix-extension'

/**
 * OTT 다시 수집 한 번과 정기 갱신 한 작품의 결과 계산(SPEC-FDH-230-web §3.1·§5, ARCH LD-20,
 * TVING은 SPEC-FDH-409-admin §3.11 「정기 갱신」).
 *
 * 작품 화면 「넷플릭스 다시 수집」과 정기 갱신 화면이 **같은 함수**를 부른다 — 붙은 작품마다 확장
 * `collect` → 실패면 #23 보고 → 직접 링크 확인 `lookup` → #11. 서버가 받는 길은 작품 화면과 같고,
 * 정기 갱신 전용 서버 API는 없다.
 */

/** 다시 수집 실패 보고(#23)가 받는 코드 — 끊김·꺼짐·규약 어긋남·`invalid-request`는 보고하지 않는다. */
const REPORTED_CODES = [
  'netflix-unavailable',
  'netflix-changed',
  'collect-timeout',
  'netflix-input-rejected',
]
/** #23이 받는 입력 거부 사유. `NOT_EPISODE`는 `collect`에서 나지 않는다. */
const REPORTED_REASONS = ['NOT_FOUND', 'NOT_TITLE', 'MOVIE', 'NOT_AVAILABLE']

function isReportable(error: unknown): error is NetflixExtensionError {
  if (!(error instanceof NetflixExtensionError)) return false
  if (!REPORTED_CODES.includes(error.code)) return false
  return (
    error.code !== 'netflix-input-rejected' ||
    (error.reason !== null && REPORTED_REASONS.includes(error.reason))
  )
}

/** 다시 수집 중 확장이 실패해 서버에 보고까지 마친 실패 — 보고 응답 `result`로 실패 상태를 그린다. */
export class ReportedRefreshFailure extends Error {
  readonly failure: NetflixExtensionError
  readonly result: CowatchTitle

  constructor(failure: NetflixExtensionError, result: CowatchTitle) {
    super(failure.message)
    this.name = 'ReportedRefreshFailure'
    this.failure = failure
    this.result = result
  }
}

/** 다시 수집이 쓰는 확장 조각 — 작품 화면·정기 갱신 화면의 확장 훅이 같은 것을 준다. */
export type NetflixRefreshExtension = Pick<
  NetflixExtension,
  'requireVersion' | 'collect' | 'lookup'
>

/** TVING 다시 수집이 쓰는 확장 조각. */
export type TvingRefreshExtension = Pick<
  NetflixExtension,
  'requireVersion' | 'tvingCollect'
>

export interface NetflixRefreshDone {
  response: NetflixCollect
  collected: CollectedTitle[]
  videos: NetflixVideo[]
}

/**
 * 넷플릭스 다시 수집 한 번. 붙인 순서로 하나씩 모으고, 하나라도 실패하면 남은 작품은 모으지 않는다
 * (SD-8). 보고할 수 있는 확장 실패는 #23으로 보고하고 {@link ReportedRefreshFailure}로 던진다. 종류와
 * 모양이 어긋나면 올리지도 보고하지도 않는다(ARCH LD-14).
 *
 * `onUpload`는 모으기를 다 마치고 올리기 전에 부른다 — 정기 갱신 진행 줄의 「올리는 중」.
 */
export async function refreshNetflixOnce(
  cowatchTitleId: number,
  title: CowatchTitle,
  extension: NetflixRefreshExtension,
  options: { onUpload?: () => void } = {},
): Promise<NetflixRefreshDone> {
  const extensionVersion = extension.requireVersion()
  const collected: CollectedTitle[] = []
  for (const attached of title.netflixTitles) {
    let one: CollectedTitle
    try {
      one = await extension.collect(attached.netflixTitleId, 'refresh')
    } catch (caught) {
      // 영화 작품에서 옛 확장이 영화를 거부했다 — 넷플릭스 실패가 아니라 보고하지 않는다.
      const error = kindAwareCollectFailure(title, caught)
      if (!isReportable(error)) throw error
      const failure = new NetflixExtensionError(
        error.code,
        error.reason,
        attached.netflixTitleId,
      )
      let reported: CowatchTitleWrite
      try {
        reported = await reportNetflixRefreshFailure(cowatchTitleId, {
          code: failure.code,
          reason: failure.reason,
          netflixTitleId: attached.netflixTitleId,
          extensionVersion,
        })
      } catch (reportError) {
        // 모으는 사이 그 작품이 떼어졌으면(다른 어드민·다른 탭) 보고가 400 `invalid-request`다. 거절
        // 문구 대신 넷플릭스 실패를 보인다.
        throw slugOf(reportError) === 'invalid-request' ? failure : reportError
      }
      throw new ReportedRefreshFailure(failure, reported.result)
    }
    assertCollectedKind(title, one)
    collected.push(one)
  }
  options.onUpload?.()
  const targets = manualCheckTargets(title.episodes, collected)
  const videos = targets.length === 0 ? [] : await extension.lookup(targets)
  const response = await refreshNetflix(cowatchTitleId, {
    collected,
    manualChecks: toManualChecks(targets, videos),
    extensionVersion,
  })
  return { response, collected, videos }
}

/** TVING 실패 보고(T5)가 받는 코드 — 끊김·꺼짐·규약 어긋남·`invalid-request`는 보고하지 않는다. */
const TVING_REPORTED_CODES = [
  'tving-unavailable',
  'tving-changed',
  'collect-timeout',
  'tving-input-rejected',
]

function isTvingReportable(error: unknown): error is NetflixExtensionError {
  if (!(error instanceof NetflixExtensionError)) return false
  if (!TVING_REPORTED_CODES.includes(error.code)) return false
  // T5는 입력 거부 사유로 `NOT_FOUND`만 받는다(§3.2).
  return error.code !== 'tving-input-rejected' || error.reason === 'NOT_FOUND'
}

export interface TvingRefreshDone {
  response: TvingCollect
  collected: TvingCollectedTitle[]
}

/**
 * 다시 수집할 TVING 작품 코드 — 붙인 순서(§3.3 `ottTitles` OTT 안은 붙인 순). 영화 작품은 늘 비어 TVING
 * 다시 수집·정기 갱신 TVING 단계를 건너뛴다 — 영화는 직접 넣기만 열고 T4·T5는 422 `MOVIE`다(SD-40).
 */
export function attachedTvingTitleIds(title: CowatchTitle): string[] {
  if (isMovie(title)) return []
  return title.ottTitles
    .filter((attached) => attached.provider === 'TVING')
    .map((attached) => attached.titleId)
}

/**
 * TVING 다시 수집 한 번(SPEC-FDH-409-admin §3.11) — 작품 화면 「TVING 다시 수집」과 정기 갱신이 같은
 * 함수를 부른다. 붙인 순으로 `tving-collect` → 실패면 보고할 수 있는 코드일 때 T5 →
 * {@link ReportedRefreshFailure} / 모두 모이면 T4.
 */
export async function refreshTvingOnce(
  cowatchTitleId: number,
  title: CowatchTitle,
  extension: TvingRefreshExtension,
  options: { onUpload?: () => void } = {},
): Promise<TvingRefreshDone> {
  const extensionVersion = extension.requireVersion()
  const collected: TvingCollectedTitle[] = []
  for (const tvingTitleId of attachedTvingTitleIds(title)) {
    let one: TvingCollectedTitle
    try {
      one = await extension.tvingCollect(tvingTitleId, 'refresh')
    } catch (error) {
      if (!isTvingReportable(error)) throw error
      const failure = new NetflixExtensionError(
        error.code,
        error.reason,
        null,
        tvingTitleId,
      )
      let reported: CowatchTitleWrite
      try {
        reported = await reportTvingRefreshFailure(cowatchTitleId, {
          code: failure.code,
          reason: failure.reason,
          tvingTitleId,
          extensionVersion,
        })
      } catch (reportError) {
        // 모으는 사이 그 작품이 떼어졌으면 보고가 400이다 — 거절 문구 대신 TVING 실패를 보인다.
        throw slugOf(reportError) === 'invalid-request' ? failure : reportError
      }
      throw new ReportedRefreshFailure(failure, reported.result)
    }
    collected.push(one)
  }
  options.onUpload?.()
  const response = await refreshTving(cowatchTitleId, {
    collected,
    extensionVersion,
  })
  return { response, collected }
}

/** 쿠팡플레이 다시 수집이 쓰는 확장 조각. */
export type CoupangPlayRefreshExtension = Pick<
  NetflixExtension,
  'requireVersion' | 'coupangPlayCollect'
>

/** 쿠팡플레이 실패 보고가 받는 코드 — 끊김·꺼짐·규약 어긋남·`invalid-request`는 보고하지 않는다. */
const COUPANG_PLAY_REPORTED_CODES = [
  'coupang-play-unavailable',
  'coupang-play-changed',
  'collect-timeout',
  'coupang-play-input-rejected',
]

function isCoupangPlayReportable(
  error: unknown,
): error is NetflixExtensionError {
  if (!(error instanceof NetflixExtensionError)) return false
  if (!COUPANG_PLAY_REPORTED_CODES.includes(error.code)) return false
  // 보고는 입력 거부 사유로 `NOT_FOUND`만 받는다(TVING T5와 같은 꼴).
  return (
    error.code !== 'coupang-play-input-rejected' || error.reason === 'NOT_FOUND'
  )
}

export interface CoupangPlayRefreshDone {
  response: CoupangPlayCollect
  collected: CoupangPlayCollectedTitle[]
}

/**
 * 다시 수집할 쿠팡플레이 작품 ID — 붙인 순서(`ottTitles` OTT 안은 붙인 순). 영화 작품은 늘 비어 쿠팡플레이
 * 다시 수집·정기 갱신 쿠팡플레이 단계를 건너뛴다 — 영화는 직접 넣기만 열고 수집은 422 `MOVIE`다(계약서 §14).
 */
export function attachedCoupangPlayTitleIds(title: CowatchTitle): string[] {
  if (isMovie(title)) return []
  return title.ottTitles
    .filter((attached) => attached.provider === 'COUPANG_PLAY')
    .map((attached) => attached.titleId)
}

/**
 * 쿠팡플레이 다시 수집 한 번(cowatch-extension#66 계약서 §5.4) — 작품 화면 「쿠팡플레이 다시 수집」과
 * 정기 갱신이 같은 함수를 부른다. 붙인 순으로 `coupang-play-collect` → 실패면 보고할 수 있는 코드일 때
 * 실패 보고 → {@link ReportedRefreshFailure} / 모두 모이면 다시 수집.
 */
export async function refreshCoupangPlayOnce(
  cowatchTitleId: number,
  title: CowatchTitle,
  extension: CoupangPlayRefreshExtension,
  options: { onUpload?: () => void } = {},
): Promise<CoupangPlayRefreshDone> {
  const extensionVersion = extension.requireVersion()
  const collected: CoupangPlayCollectedTitle[] = []
  for (const coupangPlayTitleId of attachedCoupangPlayTitleIds(title)) {
    let one: CoupangPlayCollectedTitle
    try {
      one = await extension.coupangPlayCollect(coupangPlayTitleId, 'refresh')
    } catch (error) {
      if (!isCoupangPlayReportable(error)) throw error
      const failure = new NetflixExtensionError(
        error.code,
        error.reason,
        null,
        null,
        coupangPlayTitleId,
      )
      let reported: CowatchTitleWrite
      try {
        reported = await reportCoupangPlayRefreshFailure(cowatchTitleId, {
          code: failure.code,
          reason: failure.reason,
          coupangPlayTitleId,
          extensionVersion,
        })
      } catch (reportError) {
        // 모으는 사이 그 작품이 떼어졌으면 보고가 400이다 — 거절 문구 대신 쿠팡플레이 실패를 보인다.
        throw slugOf(reportError) === 'invalid-request' ? failure : reportError
      }
      throw new ReportedRefreshFailure(failure, reported.result)
    }
    collected.push(one)
  }
  options.onUpload?.()
  const response = await refreshCoupangPlay(cowatchTitleId, {
    collected,
    extensionVersion,
  })
  return { response, collected }
}

/* ─────────── 정기 갱신 한 작품의 결과 (§3.4 결과 칸 · §5 정기 갱신 결과) ─────────── */

/** 「자세히」 표 한 줄 — 이번에 더한 회차와 새로 링크가 생긴 회차. */
export interface RefreshDetailRow {
  cumulativeNumber: number
  /** 작품 화면 회차 표기 — `S1E25`, 영화는 「영화」. */
  code: string
  tmdbTitle: string
  /** #11 `netflixEpisodeTitles`에서 찾은 넷플릭스 제목. 없으면 null(「—」). */
  netflixTitle: string | null
  /** 넷플릭스 링크 출처 표기. 링크가 없으면 null(「비어 있음」). */
  linkLabel: string | null
  /** T4 `tvingEpisodeTitles`에서 찾은 TVING 제목. 없으면 null. */
  tvingTitle: string | null
  /** TVING 링크 출처 표기. 링크가 없으면 null. */
  tvingLinkLabel: string | null
  /** 쿠팡플레이 다시 수집 `coupangPlayEpisodeTitles`에서 찾은 제목. 없으면 null. */
  coupangPlayTitle: string | null
  /** 쿠팡플레이 링크 출처 표기. 링크가 없으면 null. */
  coupangPlayLinkLabel: string | null
}

/**
 * 한 OTT 단계의 결과(SPEC-FDH-409-admin §3.11 `RefreshOutcome`) — 새로 끼운 수, 실패면 짧은 사유,
 * 붙은 작품이 없으면 null(칩이 없다).
 */
export type OttOutcome =
  | { kind: 'linked'; newLinks: number }
  | { kind: 'failed'; reason: string }
  | null

export type RefreshOutcome =
  | {
      /** `ott-failed` — TMDB는 성공했고 붙은 OTT 중 하나라도 실패(행 칩 「실패」). */
      kind: 'done' | 'unchanged' | 'ott-failed'
      /** 회차 증가 — #6 `summary.added` 길이. */
      added: number
      netflix: OttOutcome
      tving: OttOutcome
      coupangPlay: OttOutcome
      /** 마지막 응답 `result` — 작품 캐시·왼쪽 행의 마지막 수집을 그린다. */
      result: CowatchTitle
      details: RefreshDetailRow[]
      /** 「자세히」 행 중 링크가 있는 행 수(a). */
      detailLinked: number
      /** 이번에 더한 회차 중 붙은 OTT 어디에도 링크가 없는 회차 수(k). */
      missingLinks: number
    }
  | { kind: 'conflict' }
  | { kind: 'tmdb-failed'; reason: string }

export type RefreshOutcomeKind = RefreshOutcome['kind']

/** 새로 끼운 수 — 실패·붙은 작품 없음은 0. */
export function newLinksOf(outcome: OttOutcome): number {
  return outcome?.kind === 'linked' ? outcome.newLinks : 0
}

/** OTT 단계 응답(T4·#11)에서 대조용 제목 표. */
interface OttStep {
  result: CowatchTitle | null
  titles: Map<string, string>
}

function playableBefore(
  episodes: CowatchEpisode[],
  provider: Provider,
): Map<number, boolean> {
  return new Map(
    episodes.map((episode) => [
      episode.cumulativeNumber,
      hasPlayableLink(episode, provider),
    ]),
  )
}

/**
 * 「자세히」 행 — #6 `summary.added`의 회차와, #6 `result`에서 그 OTT 링크가 비었다가 마지막 `result`에서
 * 생긴 회차(통산 번호로 찾음, 통산 순). OTT 단계가 없으면 #6 `result`로만 센다.
 */
export function refreshDetails(
  tmdb: TmdbRefresh,
  netflix: NetflixCollect | null,
  tving: TvingCollect | null = null,
  final: CowatchTitle = tving?.result ?? netflix?.result ?? tmdb.result,
  coupangPlay: CoupangPlayCollect | null = null,
): { rows: RefreshDetailRow[]; linked: number; missing: number } {
  const added = new Set(tmdb.summary.added)
  const before = {
    NETFLIX: playableBefore(tmdb.result.episodes, 'NETFLIX'),
    TVING: playableBefore(tmdb.result.episodes, 'TVING'),
    COUPANG_PLAY: playableBefore(tmdb.result.episodes, 'COUPANG_PLAY'),
  }
  const steps: Record<Provider, OttStep> = {
    NETFLIX: {
      result: netflix?.result ?? null,
      titles: new Map(
        (netflix?.netflixEpisodeTitles ?? []).map((row) => [
          String(row.netflixVideoId),
          row.title,
        ]),
      ),
    },
    TVING: {
      result: tving?.result ?? null,
      titles: new Map(
        (tving?.tvingEpisodeTitles ?? []).flatMap((row) =>
          row.title === null ? [] : [[row.videoId, row.title] as const],
        ),
      ),
    },
    COUPANG_PLAY: {
      result: coupangPlay?.result ?? null,
      titles: new Map(
        (coupangPlay?.coupangPlayEpisodeTitles ?? []).flatMap((row) =>
          row.title === null ? [] : [[row.videoId, row.title] as const],
        ),
      ),
    },
  }
  const isNew = (episode: CowatchEpisode, provider: Provider) =>
    before[provider].get(episode.cumulativeNumber) === false &&
    hasPlayableLink(episode, provider)
  const movie = isMovie(final)
  const titleOf = (episode: CowatchEpisode, provider: Provider) => {
    const videoId = hasPlayableLink(episode, provider)
      ? linkOf(episode, provider)?.videoId
      : null
    return videoId == null
      ? null
      : (steps[provider].titles.get(videoId) ?? null)
  }
  const labelOf = (episode: CowatchEpisode, provider: Provider) =>
    hasPlayableLink(episode, provider)
      ? linkSourceLabel(linkOf(episode, provider)?.linkSource ?? null, null)
      : null
  const rows = [...final.episodes]
    .sort((a, b) => a.cumulativeNumber - b.cumulativeNumber)
    .filter(
      (episode) =>
        added.has(episode.cumulativeNumber) ||
        isNew(episode, 'NETFLIX') ||
        isNew(episode, 'TVING') ||
        isNew(episode, 'COUPANG_PLAY'),
    )
    .map((episode) => ({
      cumulativeNumber: episode.cumulativeNumber,
      code: episodeCode(episode, movie),
      tmdbTitle: episodeTitle(episode),
      netflixTitle: titleOf(episode, 'NETFLIX'),
      linkLabel: labelOf(episode, 'NETFLIX'),
      tvingTitle: titleOf(episode, 'TVING'),
      tvingLinkLabel: labelOf(episode, 'TVING'),
      coupangPlayTitle: titleOf(episode, 'COUPANG_PLAY'),
      coupangPlayLinkLabel: labelOf(episode, 'COUPANG_PLAY'),
    }))
  // 붙은 OTT — 그 OTT 단계가 돌았으면 붙은 것이다(응답 `result`가 늦게 와도).
  const providers = [
    ...new Set<Provider>([
      ...attachedProviders(final),
      ...(netflix === null ? [] : (['NETFLIX'] as const)),
      ...(tving === null ? [] : (['TVING'] as const)),
      ...(coupangPlay === null ? [] : (['COUPANG_PLAY'] as const)),
    ]),
  ]
  const missing = final.episodes.filter(
    (episode) =>
      added.has(episode.cumulativeNumber) &&
      !isPlayableOnAny(episode, providers),
  ).length
  return {
    rows,
    linked: rows.filter(
      (row) =>
        row.linkLabel !== null ||
        row.tvingLinkLabel !== null ||
        row.coupangPlayLinkLabel !== null,
    ).length,
    missing,
  }
}

/** 한 OTT 단계의 응답이나 실패. 붙은 작품이 없어 건너뛰었으면 null. */
export type OttStepResult<T> =
  { ok: true; response: T } | { ok: false; error: unknown } | null

/**
 * TMDB(#6)가 성공한 작품의 결과 — 넷플릭스·TVING 단계마다 성공·실패·건너뜀을 받아 칩을 정한다. 행
 * 전체는 어느 OTT든 실패면 「실패」다(§3.11).
 */
export function tmdbDoneOutcome(
  tmdb: TmdbRefresh,
  netflix: OttStepResult<NetflixCollect>,
  tving: OttStepResult<TvingCollect>,
  coupangPlay: OttStepResult<CoupangPlayCollect> = null,
): RefreshOutcome {
  const netflixResponse = netflix?.ok ? netflix.response : null
  const tvingResponse = tving?.ok ? tving.response : null
  const coupangPlayResponse = coupangPlay?.ok ? coupangPlay.response : null
  const failedResult = (step: OttStepResult<unknown>) =>
    step !== null && !step.ok && step.error instanceof ReportedRefreshFailure
      ? step.error.result
      : null
  const result =
    coupangPlayResponse?.result ??
    failedResult(coupangPlay) ??
    tvingResponse?.result ??
    failedResult(tving) ??
    netflixResponse?.result ??
    failedResult(netflix) ??
    tmdb.result
  const ott = (
    step: OttStepResult<NetflixCollect | TvingCollect | CoupangPlayCollect>,
    context: FailureContext,
  ): OttOutcome => {
    if (step === null) return null
    if (step.ok)
      return { kind: 'linked', newLinks: step.response.summary.linked }
    return { kind: 'failed', reason: ottFailureReason(step.error, context) }
  }
  const netflixOutcome = ott(netflix, 'netflix-refresh')
  const tvingOutcome = ott(tving, 'tving-refresh')
  const coupangPlayOutcome = ott(coupangPlay, 'coupang-play-refresh')
  const added = tmdb.summary.added.length
  const details = refreshDetails(
    tmdb,
    netflixResponse,
    tvingResponse,
    result,
    coupangPlayResponse,
  )
  const failed =
    netflixOutcome?.kind === 'failed' ||
    tvingOutcome?.kind === 'failed' ||
    coupangPlayOutcome?.kind === 'failed'
  const changed =
    added > 0 ||
    newLinksOf(netflixOutcome) > 0 ||
    newLinksOf(tvingOutcome) > 0 ||
    newLinksOf(coupangPlayOutcome) > 0
  return {
    kind: failed ? 'ott-failed' : changed ? 'done' : 'unchanged',
    added,
    netflix: netflixOutcome,
    tving: tvingOutcome,
    coupangPlay: coupangPlayOutcome,
    result,
    details: details.rows,
    detailLinked: details.linked,
    missingLinks: details.missing,
  }
}

/** 두 단계가 성공했거나 붙은 넷플릭스 작품이 없어 #6만 돈 작품의 결과(넷플릭스만 본 옛 부름). */
export function completedOutcome(
  tmdb: TmdbRefresh,
  netflix: NetflixCollect | null,
): RefreshOutcome {
  return tmdbDoneOutcome(
    tmdb,
    netflix === null ? null : { ok: true, response: netflix },
    null,
  )
}

/** #6 실패 — 409 번호 겹침은 「확인 필요」, 그 밖은 「실패」(§3.4). */
export function tmdbFailedOutcome(error: unknown): RefreshOutcome {
  if (slugOf(error) === 'cowatch-episode-number-conflict') {
    return { kind: 'conflict' }
  }
  return { kind: 'tmdb-failed', reason: describeFailure(error) }
}

/**
 * OTT 단계 실패의 짧은 사유 — 보고한 실패와 서버 실패는 목록의 짧은 사유(§3.5), 보고하지 않은 확장
 * 실패는 확장 실패 표 문구(§3.4).
 */
function ottFailureReason(error: unknown, context: FailureContext): string {
  if (error instanceof ReportedRefreshFailure) {
    return failureShort(error.failure.code)
  }
  const slug = slugOf(error)
  if (slug !== null) return failureShort(slug)
  return describeFailure(error, context)
}

/** #6은 성공하고 넷플릭스 단계(확장 모으기·#23·#11)가 실패한 작품의 결과(TVING 단계 없음). */
export function netflixFailedOutcome(
  tmdb: TmdbRefresh,
  error: unknown,
): RefreshOutcome {
  return tmdbDoneOutcome(tmdb, { ok: false, error }, null)
}

/** 결과 칸 아래 줄의 실패·확인 필요 문구(§3.4). 없으면 null. */
export function outcomeLine(outcome: RefreshOutcome): string | null {
  switch (outcome.kind) {
    case 'conflict':
      return REFRESH_MESSAGES.conflict
    case 'tmdb-failed':
      return `TMDB 다시 받기 실패: ${outcome.reason}`
    case 'ott-failed': {
      const lines: string[] = []
      if (outcome.netflix?.kind === 'failed') {
        lines.push(
          `넷플릭스 수집 실패: ${outcome.netflix.reason} · ${REFRESH_MESSAGES.netflixFailedTail}`,
        )
      }
      if (outcome.tving?.kind === 'failed') {
        lines.push(
          `TVING 수집 실패: ${outcome.tving.reason} · ${REFRESH_MESSAGES.netflixFailedTail}`,
        )
      }
      if (outcome.coupangPlay?.kind === 'failed') {
        lines.push(
          `쿠팡플레이 수집 실패: ${outcome.coupangPlay.reason} · ${REFRESH_MESSAGES.netflixFailedTail}`,
        )
      }
      return lines.join(' · ')
    }
    default:
      return null
  }
}

/** 요약 줄 — 칩별 수와 새 회차·OTT별 새 링크 합(§3.5). */
export function summarizeOutcomes(outcomes: readonly RefreshOutcome[]) {
  const counts: Record<RefreshOutcomeKind, number> = {
    done: 0,
    unchanged: 0,
    conflict: 0,
    'tmdb-failed': 0,
    'ott-failed': 0,
  }
  let added = 0
  let netflixLinked = 0
  let tvingLinked = 0
  let coupangPlayLinked = 0
  for (const outcome of outcomes) {
    counts[outcome.kind] += 1
    if ('added' in outcome) {
      added += outcome.added
      netflixLinked += newLinksOf(outcome.netflix)
      tvingLinked += newLinksOf(outcome.tving)
      coupangPlayLinked += newLinksOf(outcome.coupangPlay)
    }
  }
  return {
    done: counts.done,
    unchanged: counts.unchanged,
    conflict: counts.conflict,
    failed: counts['tmdb-failed'] + counts['ott-failed'],
    added,
    netflixLinked,
    tvingLinked,
    coupangPlayLinked,
  }
}

/** 걸린 시간 — 「6분 12초」, 1분이 안 되면 「12초」. */
export function formatElapsed(milliseconds: number): string {
  const seconds = Math.max(0, Math.floor(milliseconds / 1000))
  const minutes = Math.floor(seconds / 60)
  const rest = seconds % 60
  return minutes === 0 ? `${rest}초` : `${minutes}분 ${rest}초`
}
