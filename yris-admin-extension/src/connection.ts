import {
  extensionRequestSchema,
  extensionResponseSchema,
  NETFLIX_EXTENSION_PORT_NAME,
  NETFLIX_EXTENSION_PROTOCOL,
  type ExtensionRequest,
  type ExtensionResponse,
} from '@/schemas/netflix-extension'
import {
  TaskAborted,
  type ExtensionFetch,
  type ExtensionLog,
  type TaskContext,
} from './http'
// [비공개] 아래 플랫폼별 수집 구현(`coupang-play/`·`netflix/`·`tving/`)은 공개 저장소에서 제외했습니다.
import { collectCoupangPlay } from './coupang-play/collect'
import {
  changed as coupangPlayChanged,
  CoupangPlayFailure,
} from './coupang-play/failure'
import { resolveCoupangPlay } from './coupang-play/resolve'
import { LOCAL_ORIGIN } from './manifest'
import { collect } from './netflix/collect'
import { changed, NetflixFailure } from './netflix/failure'
import { resolveOwner } from './netflix/resolve'
import { lookupVideos } from './netflix/videos'
import { bundleTving } from './tving/bundle'
import { collectTving } from './tving/collect'
import { changed as tvingChanged, TvingFailure } from './tving/failure'
import { resolveTving } from './tving/resolve'
import { searchTving } from './tving/search'

/**
 * 화면이 연 포트 처리 — 출처 재확인·메시지 검사·포트별 작업·수명 유지·끊김·켜짐 여부
 * (SPEC-FDH-230-ext §3.2·§5.4, SD-29). 넷플릭스·TVING·쿠팡플레이 작업이 같은 바닥을 쓴다
 * (SPEC-FDH-409-admin §3.9, cowatch-extension#66 계약서 §5.1).
 *
 * 화면은 작업 하나마다 포트를 열고 요청 하나를 보낸 뒤 결과를 받으면 닫는다. 확장은 먼저 말하지 않고,
 * 작업 사이에 기억하는 것이 없다. `chrome` 전역을 쓰지 않는다 — 입구(`background.ts`)가 실물을 넘긴다.
 */

/** 요청을 받은 순간부터 작업 하나의 상한(§5.1의 8). */
export const TASK_LIMIT_MS = 120_000

/** 작업 중 서비스 워커를 살려 두는 확장 API 호출 간격(§5.4). */
export const KEEP_ALIVE_INTERVAL_MS = 20_000

/** `chrome.runtime.Port` 중 여기서 쓰는 것. */
export interface ExtensionPort {
  readonly name: string
  readonly sender?: { readonly origin?: string }
  postMessage(message: unknown): void
  disconnect(): void
  readonly onMessage: {
    addListener(callback: (message: unknown) => void): void
  }
  readonly onDisconnect: { addListener(callback: () => void): void }
}

/**
 * 관리자가 팝업에서 확장을 껐다는 신호(SD-29). 진행 중인 작업이 저마다 구독하고, 꺼지면 그 자리에서
 * 끊고 `extension-disabled`로 답한다.
 */
export interface DisableSignal {
  /** 구독하고 구독 해제 함수를 돌려준다. */
  subscribe(listener: () => void): () => void
}

/** 입구가 저장소 변경을 받아 `fire()`하는 신호. */
export function createDisableSignal(): DisableSignal & { fire(): void } {
  const listeners = new Set<() => void>()
  return {
    subscribe(listener) {
      listeners.add(listener)
      return () => listeners.delete(listener)
    },
    fire() {
      for (const listener of [...listeners]) listener()
    },
  }
}

/** 작업이 하나라도 있는 동안만 도는 수명 유지 타이머. */
export interface KeepAlive {
  acquire(): void
  release(): void
}

export interface ConnectionOptions {
  /** 이 빌드가 받는 화면 출처(`allowedOrigins(mode)`). */
  readonly allowedOrigins: readonly string[]
  /** `hello`에 싣는 확장 버전. */
  readonly version: string
  readonly fetch: ExtensionFetch
  readonly keepAlive: KeepAlive
  readonly log: ExtensionLog
  /** 켜짐 여부(SD-29). `hello`와 작업 요청을 받을 때마다 묻는다. */
  readonly isEnabled: () => Promise<boolean>
  /** 꺼짐 신호 — 진행 중인 작업을 끊는다. */
  readonly disabled: DisableSignal
  /** 작업 상한. 기본 120초 — 테스트가 페이지 상한(10초)보다 짧게 줄여 소속 확인의 상한 경로를 본다. */
  readonly taskLimitMs?: number
}

/**
 * 서비스 워커는 받은 이벤트 없이 30초가 지나면 크롬이 끈다. 확장이 포트로 내보내는 진행 메시지로는
 * 늘지 않고, 확장 API를 부르면 는다(실측, SD-28). 그래서 작업 중에만 `touch`(실물은
 * `chrome.runtime.getPlatformInfo()`)를 20초마다 부른다.
 */
export function createKeepAlive(
  touch: () => void,
  intervalMs = KEEP_ALIVE_INTERVAL_MS,
): KeepAlive {
  let active = 0
  let timer: ReturnType<typeof setInterval> | null = null
  return {
    acquire() {
      active++
      timer ??= setInterval(touch, intervalMs)
    },
    release() {
      active = Math.max(0, active - 1)
      if (active === 0 && timer !== null) {
        clearInterval(timer)
        timer = null
      }
    },
  }
}

const LOCAL_WITH_PORT = /^http:\/\/localhost:\d{1,5}$/

/**
 * 보낸 페이지의 출처가 허용 목록 안인지. 매니페스트 `matches`가 먼저 막고 이 검사가 한 번 더 막는다.
 * 운영 출처는 정확히 같아야 하고, 개발 빌드의 `http://localhost`만 포트를 보지 않는다.
 */
export function isAllowedOrigin(
  origin: string | undefined,
  allowed: readonly string[],
): boolean {
  if (origin === undefined) {
    return false
  }
  return allowed.some(
    (entry) =>
      entry === origin ||
      (entry === LOCAL_ORIGIN && LOCAL_WITH_PORT.test(origin)),
  )
}

type TaskRequest = Exclude<ExtensionRequest, { type: 'hello' | 'ping' }>
type Failed = Extract<ExtensionResponse, { type: 'failed' }>

export function createConnectionHandler(
  options: ConnectionOptions,
): (port: ExtensionPort) => void {
  const taskLimitMs = options.taskLimitMs ?? TASK_LIMIT_MS

  return (port) => {
    if (
      port.name !== NETFLIX_EXTENSION_PORT_NAME ||
      !isAllowedOrigin(port.sender?.origin, options.allowedOrigins)
    ) {
      port.disconnect()
      return
    }

    let closed = false
    let requested = false
    let task: AbortController | null = null

    const send = (message: ExtensionResponse) => {
      if (closed) {
        return
      }
      try {
        port.postMessage(message)
      } catch {
        // 화면이 막 닫은 포트 — 보낼 곳이 없다.
      }
    }
    const close = () => {
      closed = true
      task?.abort(new TaskAborted('disconnect'))
    }

    const run = async (request: TaskRequest) => {
      const controller = new AbortController()
      task = controller
      options.keepAlive.acquire()
      // 켜짐 여부를 읽기 전에 구독한다 — 읽는 사이에 꺼져도 놓치지 않는다.
      const unsubscribe = options.disabled.subscribe(() =>
        controller.abort(new TaskAborted('disabled')),
      )
      const deadline = setTimeout(
        () => controller.abort(new TaskAborted('timeout')),
        taskLimitMs,
      )
      const ctx: TaskContext = {
        signal: controller.signal,
        fetch: options.fetch,
        log: options.log,
      }
      try {
        if (!(await options.isEnabled())) {
          throw new TaskAborted('disabled')
        }
        controller.signal.throwIfAborted()
        const result = await perform(ctx, request, send)
        // 마지막 요청과 상한이 겹쳤으면 상한이 이긴다.
        controller.signal.throwIfAborted()
        send(result)
      } catch (error) {
        send(failure(error, request, options.log))
      } finally {
        clearTimeout(deadline)
        unsubscribe()
        options.keepAlive.release()
        task = null
      }
    }

    const hello = async () => {
      send({
        type: 'hello',
        protocol: NETFLIX_EXTENSION_PROTOCOL,
        version: options.version,
        enabled: await options.isEnabled(),
      })
    }

    port.onDisconnect.addListener(close)
    port.onMessage.addListener((message) => {
      if (closed) {
        return
      }
      const parsed = extensionRequestSchema.safeParse(message)
      const request = parsed.success ? parsed.data : null
      if (request?.type === 'ping') {
        // 받는 것만으로 서비스 워커 수명이 는다. 답하지 않는다.
        return
      }
      if (requested) {
        // 포트 하나에 요청 하나 — 두 번째 작업 요청은 진행 중인 작업까지 버리고 끊는다.
        send({ type: 'failed', code: 'invalid-request' })
        close()
        port.disconnect()
        return
      }
      requested = true
      if (request === null || hasDuplicateIds(request)) {
        send({ type: 'failed', code: 'invalid-request' })
        return
      }
      if (request.type === 'hello') {
        void hello()
        return
      }
      void run(request)
    })
  }
}

async function perform(
  ctx: TaskContext,
  request: TaskRequest,
  send: (message: ExtensionResponse) => void,
): Promise<ExtensionResponse> {
  let result: ExtensionResponse
  switch (request.type) {
    case 'tving-search':
      result = {
        type: 'tving-results',
        items: await searchTving(ctx, request.keyword, request.config),
      }
      break
    case 'tving-bundle':
      result = await bundleTving(ctx, request.tvingTitleId, request.config)
      break
    case 'tving-collect':
      result = {
        type: 'tving-collected',
        title: await collectTving(ctx, request.tvingTitleId, request.config),
      }
      break
    case 'tving-resolve':
      result = await resolveTving(ctx, request.videoId, request.config)
      break
    case 'coupang-play-collect':
      result = {
        type: 'coupang-play-collected',
        title: await collectCoupangPlay(ctx, request.coupangPlayTitleId),
      }
      break
    case 'coupang-play-resolve':
      result = await resolveCoupangPlay(ctx, request.videoId)
      break
    case 'collect':
      result = {
        type: 'collected',
        title: await collect(
          ctx,
          request.netflixTitleId,
          request.query,
          (progress) => send({ type: 'progress', ...progress }),
        ),
      }
      break
    case 'lookup':
      result = {
        type: 'videos',
        videos: await lookupVideos(ctx, request.videoIds, request.query),
      }
      break
    case 'resolve':
      result = {
        type: 'resolved',
        netflixTitleId: await resolveOwner(ctx, request.videoId),
      }
      break
  }
  // 화면도 같은 스키마로 검사한다 — OTT가 범위 밖 값(긴 제목·큰 번호 등)을 주면 여기서 막는다.
  if (!extensionResponseSchema.safeParse(result).success) {
    switch (ottOf(request)) {
      case 'tving':
        throw tvingChanged('tving answer does not fit the extension contract')
      case 'coupang-play':
        throw coupangPlayChanged(
          'coupang play answer does not fit the extension contract',
        )
      case 'netflix':
        throw changed('netflix answer does not fit the extension contract')
    }
  }
  return result
}

type Ott = 'netflix' | 'tving' | 'coupang-play'

function ottOf(request: TaskRequest): Ott {
  if (request.type.startsWith('tving-')) {
    return 'tving'
  }
  if (request.type.startsWith('coupang-play-')) {
    return 'coupang-play'
  }
  return 'netflix'
}

/** 예상 밖 오류의 코드와 로그 이름. */
const UNEXPECTED: Record<
  Ott,
  { readonly code: Failed['code']; readonly name: string }
> = {
  netflix: { code: 'netflix-changed', name: '넷플릭스' },
  tving: { code: 'tving-changed', name: 'TVING' },
  'coupang-play': { code: 'coupang-play-changed', name: '쿠팡플레이' },
}

/**
 * 실패에 싣는 요청 작품 ID — 넷플릭스 `collect`, TVING `tving-bundle`·`tving-collect`, 쿠팡플레이
 * `coupang-play-collect`만(§3.8).
 */
function titleIdOf(
  request: TaskRequest,
):
  | { netflixTitleId: number }
  | { tvingTitleId: string }
  | { coupangPlayTitleId: string }
  | object {
  switch (request.type) {
    case 'collect':
      return { netflixTitleId: request.netflixTitleId }
    case 'tving-bundle':
    case 'tving-collect':
      return { tvingTitleId: request.tvingTitleId }
    case 'coupang-play-collect':
      return { coupangPlayTitleId: request.coupangPlayTitleId }
    default:
      return {}
  }
}

/** `lookup`의 겹친 ID는 스키마 밖 규칙이다(§3.3). */
function hasDuplicateIds(request: ExtensionRequest): boolean {
  return (
    request.type === 'lookup' &&
    new Set(request.videoIds).size !== request.videoIds.length
  )
}

function failure(
  error: unknown,
  request: TaskRequest,
  log: ExtensionLog,
): Failed {
  const titleId = titleIdOf(request)
  if (error instanceof TaskAborted) {
    if (error.kind === 'disabled') {
      return { type: 'failed', code: 'extension-disabled', ...titleId }
    }
    // 끊김이면 `send`가 이미 막혀 있다 — 상한만 실제로 나간다.
    return { type: 'failed', code: 'collect-timeout', ...titleId }
  }
  if (
    error instanceof NetflixFailure ||
    error instanceof TvingFailure ||
    error instanceof CoupangPlayFailure
  ) {
    return {
      type: 'failed',
      code: error.code,
      ...(error.reason === undefined ? {} : { reason: error.reason }),
      ...titleId,
    }
  }
  // 판정 코드가 놓친 모양 — 이름만 남긴다(메시지에 페이지·응답 조각이 섞일 수 있다, NFR-2·NFR-3).
  const unexpected = UNEXPECTED[ottOf(request)]
  log.warn(
    `${unexpected.name} 작업이 예상 밖 오류로 끝났다 (${error instanceof Error ? error.name : typeof error})`,
  )
  return { type: 'failed', code: unexpected.code, ...titleId }
}
