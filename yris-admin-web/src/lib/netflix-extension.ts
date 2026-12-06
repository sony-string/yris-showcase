import {
  NETFLIX_EXTENSION_PORT_NAME,
  NETFLIX_EXTENSION_PROTOCOL,
  extensionResponseSchema,
  tvingMovieIdSchema,
  tvingTitleIdSchema,
} from '@/schemas/netflix-extension'
import type {
  CollectedTitle,
  CoupangPlayCollectedTitle,
  ExtensionFailureCode,
  ExtensionRequest,
  ExtensionResponse,
  TvingCollectedTitle,
  TvingConfig,
  VideosQuery,
} from '@/schemas/netflix-extension'

/**
 * 어드민 OTT 수집 확장과 이야기하는 유일한 자리 (SPEC-FDH-230-web §3.1, 규약 정본은
 * SPEC-FDH-230-ext §3.3 · TVING은 SPEC-FDH-409-admin §3.8 규약 4 · 쿠팡플레이는 cowatch-extension#66
 * 계약서 §5.2·§14 규약 6).
 *
 * - 작업 하나마다 포트 하나를 열고 요청 하나를 보낸 뒤, 결과를 받으면 **화면이** 닫는다. 확장은 먼저
 *   말하지 않는다.
 * - 작업 중에는 10초마다 `ping`을 보낸다 — 받은 메시지가 확장 서비스 워커의 수명을 늘린다. 확장이
 *   내보내는 진행 메시지로는 늘지 않는다(실측).
 * - 받은 메시지는 전부 규약 스키마로 검사한다. 어긋나면 결과를 쓰지 않는다.
 * - 포트가 작업 중에 끊기면(서비스 워커 종료·확장 다시 로드) 이어서 하지 않는다. 어드민이 다시 누른다.
 *
 * 전송 계층(`chrome.runtime.connect`)은 갈아 끼울 수 있다 — dev·E2E·테스트는 가짜 확장을 꽂는다
 * ({@link setNetflixExtensionConnect}). `@types/chrome`을 들이지 않고 쓰는 조각의 최소 타입만 둔다.
 */

/** 매니페스트 `key`가 정한 확장 ID(운영·개발 빌드 같음). */
export const DEFAULT_NETFLIX_EXTENSION_ID = 'nhakhfcmenccbpdephoefnneomcalcam'

/** 화면이 연결할 확장 ID — `VITE_NETFLIX_EXTENSION_ID`로 덮을 수 있다. */
export const NETFLIX_EXTENSION_ID =
  import.meta.env.VITE_NETFLIX_EXTENSION_ID || DEFAULT_NETFLIX_EXTENSION_ID

/** `hello` 답을 기다리는 상한 — 넘으면 확장이 없는 것으로 본다. */
export const PROBE_TIMEOUT_MS = 1_000

/** 작업 중 `ping` 간격. */
export const PING_INTERVAL_MS = 10_000

/** `lookup` 한 번에 묻는 ID 수 상한(규약). 넘으면 나눠 묻는다. */
export const LOOKUP_CHUNK_SIZE = 2_000

/** `chrome.runtime.Port` 중 쓰는 조각. */
export interface ExtensionPort {
  postMessage: (message: unknown) => void
  disconnect: () => void
  onMessage: { addListener: (listener: (message: unknown) => void) => void }
  onDisconnect: { addListener: (listener: () => void) => void }
}

export type ExtensionConnect = (
  extensionId: string,
  connectInfo: { name: string },
) => ExtensionPort

interface ChromeRuntime {
  connect?: ExtensionConnect
  lastError?: unknown
}

function chromeRuntime(): ChromeRuntime | undefined {
  return (globalThis as { chrome?: { runtime?: ChromeRuntime } }).chrome
    ?.runtime
}

/** `undefined` = 실물 `chrome.runtime`, `null` = 확장 없음, 함수 = 가짜. */
let connectOverride: ExtensionConnect | null | undefined

/** 전송 계층을 갈아 끼운다. `undefined`를 주면 실물로 돌아간다. */
export function setNetflixExtensionConnect(
  connect: ExtensionConnect | null | undefined,
): void {
  connectOverride = connect
}

function currentConnect(): ExtensionConnect | null {
  if (connectOverride !== undefined) return connectOverride
  // 이 확장이 없어도 `externally_connectable`이 이 화면을 받는 다른 확장(같이보기 개발판 등)이 있으면
  // `chrome.runtime`이 생긴다 — 있다는 것만으로 설치로 보지 않고 `hello` 답으로 판정한다.
  const runtime = chromeRuntime()
  const connect = runtime?.connect
  return typeof connect === 'function'
    ? (extensionId, connectInfo) =>
        connect.call(runtime, extensionId, connectInfo)
    : null
}

/** 읽어서 버린다 — 읽지 않은 `lastError`는 크롬이 콘솔 경고로 남긴다. */
function consumeLastError() {
  void chromeRuntime()?.lastError
}

function safeDisconnect(port: ExtensionPort | null) {
  try {
    port?.disconnect()
  } catch {
    // 이미 끊긴 포트다.
  }
}

/* ─────────── 설치 확인 ─────────── */

export type NetflixExtensionProbe =
  | { status: 'ready'; version: string }
  | { status: 'missing' }
  | { status: 'outdated' }
  | { status: 'disabled' }

function readHello(message: unknown): NetflixExtensionProbe {
  const parsed = extensionResponseSchema.safeParse(message)
  if (!parsed.success || parsed.data.type !== 'hello') {
    // 이 ID로 답한 것은 이 확장이다 — 모양이 다르면 규약이 다른 판이다(켜짐 여부가 없는 protocol 1 포함).
    return { status: 'outdated' }
  }
  if (parsed.data.protocol !== NETFLIX_EXTENSION_PROTOCOL) {
    return { status: 'outdated' }
  }
  // 관리자가 툴바 팝업에서 껐다(SD-29) — 미설치와 다른 안내를 보인다.
  return parsed.data.enabled
    ? { status: 'ready', version: parsed.data.version }
    : { status: 'disabled' }
}

/**
 * 확장이 있는지 `hello`로 확인한다. 연결할 수 없거나, 연결이 바로 끊기거나, 1초 안에 답이 없으면
 * `missing`. 답의 `protocol`이 화면 값과 다르면 `outdated`, `enabled`가 false면 `disabled`.
 */
export function probeNetflixExtension(): Promise<NetflixExtensionProbe> {
  const connect = currentConnect()
  if (connect === null) return Promise.resolve({ status: 'missing' })

  return new Promise((resolve) => {
    let port: ExtensionPort | null = null
    let isSettled = false
    function settle(result: NetflixExtensionProbe) {
      if (isSettled) return
      isSettled = true
      clearTimeout(timer)
      safeDisconnect(port)
      resolve(result)
    }
    const timer = setTimeout(
      () => settle({ status: 'missing' }),
      PROBE_TIMEOUT_MS,
    )
    try {
      port = connect(NETFLIX_EXTENSION_ID, {
        name: NETFLIX_EXTENSION_PORT_NAME,
      })
      port.onMessage.addListener((message) => settle(readHello(message)))
      port.onDisconnect.addListener(() => {
        consumeLastError()
        settle({ status: 'missing' })
      })
      port.postMessage({ type: 'hello' } satisfies ExtensionRequest)
    } catch {
      settle({ status: 'missing' })
    }
  })
}

/* ─────────── 작업 ─────────── */

/**
 * 확장 작업의 실패 — 서버 실패(`ApiError`)와 따로 둔다. 문구는 `describeFailure`가 `code`·`reason`으로
 * 고른다.
 *
 * - 확장이 보낸 `failed`: 그 `code`·`reason`·`netflixTitleId`. `extension-disabled`는 관리자가 팝업에서
 *   확장을 껐다는 뜻이다(SD-29) — 서버에 보고하지 않는다
 * - `disconnected`: 작업 중 포트가 끊겼다(확장 없음·서비스 워커 종료·다시 로드)
 * - `contract-violation`: 받은 메시지가 규약 스키마에 맞지 않는다
 */
export type NetflixExtensionFailureCode =
  ExtensionFailureCode | 'disconnected' | 'contract-violation'

export class NetflixExtensionError extends Error {
  readonly code: NetflixExtensionFailureCode
  readonly reason: string | null
  /** 실패한 작품 — 확장이 `collect` 실패에 싣는다. 없으면 null. */
  readonly netflixTitleId: number | null
  /** 실패한 TVING 작품 — 확장이 `tving-bundle`·`tving-collect` 실패에 싣는다. 없으면 null. */
  readonly tvingTitleId: string | null
  /** 실패한 쿠팡플레이 작품 — 확장이 `coupang-play-collect` 실패에 싣는다. 없으면 null. */
  readonly coupangPlayTitleId: string | null

  constructor(
    code: NetflixExtensionFailureCode,
    reason: string | null = null,
    netflixTitleId: number | null = null,
    tvingTitleId: string | null = null,
    coupangPlayTitleId: string | null = null,
  ) {
    super(`어드민 확장 작업이 실패했습니다 (${code})`)
    this.name = 'NetflixExtensionError'
    this.code = code
    this.reason = reason
    this.netflixTitleId = netflixTitleId
    this.tvingTitleId = tvingTitleId
    this.coupangPlayTitleId = coupangPlayTitleId
  }
}

/** 관리자가 팝업에서 확장을 꺼서 실패한 작업인가(SD-29). */
export function isExtensionDisabled(error: unknown): boolean {
  return (
    error instanceof NetflixExtensionError &&
    error.code === 'extension-disabled'
  )
}

/** 화면이 버린 작업(화면 떠나기)의 실패인가 — 문구 없이 지나간다. */
export function isAbortError(error: unknown): boolean {
  return (
    typeof error === 'object' &&
    error !== null &&
    (error as { name?: unknown }).name === 'AbortError'
  )
}

function abortReason(signal: AbortSignal): unknown {
  return signal.reason ?? new DOMException('작업을 버렸습니다', 'AbortError')
}

export interface NetflixJobOptions {
  /** 화면을 떠나면 포트를 닫고 작업을 버린다. */
  signal?: AbortSignal
  /** `collect` 진행 — 지금까지 모은 회차 수. */
  onProgress?: (found: number) => void
}

type ResponseOf<T extends ExtensionResponse['type']> = Extract<
  ExtensionResponse,
  { type: T }
>

function runJob<T extends ExtensionResponse['type']>(
  request: ExtensionRequest,
  expected: T,
  options: NetflixJobOptions,
): Promise<ResponseOf<T>> {
  const { signal, onProgress } = options
  const connect = currentConnect()
  if (connect === null) {
    return Promise.reject(new NetflixExtensionError('disconnected'))
  }
  if (signal?.aborted) return Promise.reject(abortReason(signal))

  return new Promise((resolve, reject) => {
    let port: ExtensionPort
    try {
      port = connect(NETFLIX_EXTENSION_ID, {
        name: NETFLIX_EXTENSION_PORT_NAME,
      })
    } catch {
      reject(new NetflixExtensionError('disconnected'))
      return
    }
    const opened = port
    let isDone = false
    const ping = setInterval(() => {
      try {
        opened.postMessage({ type: 'ping' } satisfies ExtensionRequest)
      } catch {
        // 끊긴 포트다 — onDisconnect가 정리한다.
      }
    }, PING_INTERVAL_MS)
    function finish(settle: () => void) {
      if (isDone) return
      isDone = true
      clearInterval(ping)
      signal?.removeEventListener('abort', onAbort)
      safeDisconnect(opened)
      settle()
    }
    function fail(error: unknown) {
      finish(() => reject(error))
    }
    function onAbort() {
      if (signal) fail(abortReason(signal))
    }
    signal?.addEventListener('abort', onAbort, { once: true })

    opened.onMessage.addListener((raw) => {
      const parsed = extensionResponseSchema.safeParse(raw)
      if (!parsed.success) {
        fail(new NetflixExtensionError('contract-violation'))
        return
      }
      const message = parsed.data
      if (message.type === 'progress') {
        onProgress?.(message.found)
        return
      }
      if (message.type === 'failed') {
        fail(
          new NetflixExtensionError(
            message.code,
            message.reason ?? null,
            message.netflixTitleId ?? null,
            message.tvingTitleId ?? null,
            message.coupangPlayTitleId ?? null,
          ),
        )
        return
      }
      if (message.type !== expected) {
        fail(new NetflixExtensionError('contract-violation'))
        return
      }
      finish(() => resolve(message as ResponseOf<T>))
    })
    opened.onDisconnect.addListener(() => {
      consumeLastError()
      fail(new NetflixExtensionError('disconnected'))
    })
    try {
      opened.postMessage(request)
    } catch {
      fail(new NetflixExtensionError('disconnected'))
    }
  })
}

/** 넷플릭스 작품 하나를 회차 목록으로 모은다(시즌 순 → 화 순). */
export async function collectNetflixTitle(
  netflixTitleId: number,
  query: VideosQuery,
  options: NetflixJobOptions = {},
): Promise<CollectedTitle> {
  const message = await runJob(
    { type: 'collect', netflixTitleId, query },
    'collected',
    options,
  )
  // 다른 작품을 모아 왔으면 그 결과는 쓰지 않는다 — 어드민이 고른 작품이 아니다.
  if (message.title.netflixTitleId !== netflixTitleId) {
    throw new NetflixExtensionError('contract-violation')
  }
  return message.title
}

export type NetflixVideo = ResponseOf<'videos'>['videos'][number]

/** 넷플릭스 회차 ID들의 제목·종류·소속 작품. 요청 ID마다 한 줄, 2,000개씩 나눠 묻는다. */
export async function lookupNetflixVideos(
  videoIds: readonly number[],
  query: VideosQuery,
  options: NetflixJobOptions = {},
): Promise<NetflixVideo[]> {
  // 같은 ID를 두 번 실으면 확장이 요청을 거절한다(규약).
  const unique = [...new Set(videoIds)]
  const videos: NetflixVideo[] = []
  for (let start = 0; start < unique.length; start += LOOKUP_CHUNK_SIZE) {
    const message = await runJob(
      {
        type: 'lookup',
        videoIds: unique.slice(start, start + LOOKUP_CHUNK_SIZE),
        query,
      },
      'videos',
      options,
    )
    videos.push(...message.videos)
  }
  return videos
}

/** 회차 ID가 넘어가는 넷플릭스 작품 ID(직접 넣기 owner). */
export async function resolveNetflixVideo(
  videoId: number,
  options: NetflixJobOptions = {},
): Promise<number> {
  const message = await runJob(
    { type: 'resolve', videoId },
    'resolved',
    options,
  )
  return message.netflixTitleId
}

/* ─────────── TVING (규약 4, SPEC-FDH-409-admin §3.8) ─────────── */

export type TvingSearchItem = ResponseOf<'tving-results'>['items'][number]
export type TvingBundle = Omit<ResponseOf<'tving-bundle'>, 'type'>
export type TvingBundleTitle = TvingBundle['titles'][number]
export type TvingResolved = Omit<ResponseOf<'tving-resolved'>, 'type'>

/** TVING 제목 검색 — 확장이 검색을 한 번 부르고 `P` 작품만 50개 이하로 준다. */
export async function searchTving(
  keyword: string,
  config: TvingConfig,
  options: NetflixJobOptions = {},
): Promise<TvingSearchItem[]> {
  const message = await runJob(
    { type: 'tving-search', keyword, config },
    'tving-results',
    options,
  )
  return message.items
}

/** 고른 TVING 작품이 속한 묶음의 작품 목록(묶음 순). 묶음이 없으면 그 작품 하나다. */
export async function fetchTvingBundle(
  tvingTitleId: string,
  config: TvingConfig,
  options: NetflixJobOptions = {},
): Promise<TvingBundle> {
  const message = await runJob(
    { type: 'tving-bundle', tvingTitleId, config },
    'tving-bundle',
    options,
  )
  return { bundleCode: message.bundleCode, titles: message.titles }
}

/** TVING 작품 하나를 회차 목록으로 모은다(화수 순). */
export async function collectTvingTitle(
  tvingTitleId: string,
  config: TvingConfig,
  options: NetflixJobOptions = {},
): Promise<TvingCollectedTitle> {
  const message = await runJob(
    { type: 'tving-collect', tvingTitleId, config },
    'tving-collected',
    options,
  )
  // 다른 작품을 모아 왔으면 그 결과는 쓰지 않는다 — 어드민이 고른 작품이 아니다.
  if (message.title.tvingTitleId !== tvingTitleId) {
    throw new NetflixExtensionError('contract-violation')
  }
  return message.title
}

/**
 * 직접 넣기 확인 — 회차 코드(`E…`)면 소속 작품·길이·구간(판 null), 영화 코드(`M…`)면 길이·판이고 작품
 * 코드가 그 영화 코드다(규약 4, SD-40·SD-41). 영화 코드에 다른 작품 코드가 오거나 회차 코드에 영화 코드가
 * 오면 쓰지 않는다 — 넣은 코드의 답이 아니다.
 */
export async function resolveTvingVideo(
  videoId: string,
  config: TvingConfig,
  options: NetflixJobOptions = {},
): Promise<TvingResolved> {
  const message = await runJob(
    { type: 'tving-resolve', videoId, config },
    'tving-resolved',
    options,
  )
  const movie = tvingMovieIdSchema.safeParse(videoId).success
  if (
    movie
      ? message.tvingTitleId !== videoId
      : !tvingTitleIdSchema.safeParse(message.tvingTitleId).success
  ) {
    throw new NetflixExtensionError('contract-violation')
  }
  return {
    tvingTitleId: message.tvingTitleId,
    runtimeSec: message.runtimeSec,
    openingSec: message.openingSec,
    recapSec: message.recapSec,
    version: message.version,
  }
}

/* ─────────── 쿠팡플레이 (규약 6, cowatch-extension#66 계약서 §5.2·§14) ─────────── */

export type CoupangPlayResolved = Omit<
  ResponseOf<'coupang-play-resolved'>,
  'type'
>

/** 쿠팡플레이 작품 하나를 회차 목록으로 모은다(시즌·화 순). 설정이 없다 — 키가 필요 없다. */
export async function collectCoupangPlayTitle(
  coupangPlayTitleId: string,
  options: NetflixJobOptions = {},
): Promise<CoupangPlayCollectedTitle> {
  const message = await runJob(
    { type: 'coupang-play-collect', coupangPlayTitleId },
    'coupang-play-collected',
    options,
  )
  // 다른 작품을 모아 왔으면 그 결과는 쓰지 않는다 — 어드민이 고른 작품이 아니다.
  if (message.title.coupangPlayTitleId !== coupangPlayTitleId) {
    throw new NetflixExtensionError('contract-violation')
  }
  return message.title
}

/** 쿠팡플레이 회차(영화면 영화) ID의 소속 작품과 길이(직접 넣기, 규약 6). 영화의 소속 작품은 그 영화 자신, 길이가 없으면 null. */
export async function resolveCoupangPlayVideo(
  videoId: string,
  options: NetflixJobOptions = {},
): Promise<CoupangPlayResolved> {
  const message = await runJob(
    { type: 'coupang-play-resolve', videoId },
    'coupang-play-resolved',
    options,
  )
  return {
    coupangPlayTitleId: message.coupangPlayTitleId,
    runtimeSec: message.runtimeSec,
  }
}
