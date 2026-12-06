/**
 * OTT 요청의 공통 바닥 — 쿠키 없음·호출 상한·작업 중단 (SPEC-FDH-230-ext §3.4, SPEC-FDH-409-admin §3.9).
 *
 * 넷플릭스(`netflix/*`)와 TVING(`tving/*`)이 같이 쓴다. 주소는 OTT마다 자기 파일의 상수뿐이고, 화면
 * 메시지에서 받은 주소는 fetch하지 않는다(NFR-1). 출처 헤더(`Origin`·`Referer`·`Cookie`·`User-Agent`)는
 * 넣지 않는다 — 크롬이 붙이는 값 그대로 나간다.
 */

/**
 * 서비스 워커의 `fetch`. 입구가 `(input, init) => fetch(input, init)`으로 넘긴다 — 떼어 낸 `fetch`를
 * 그대로 부르면 브라우저가 `Illegal invocation`으로 거절한다.
 */
export type ExtensionFetch = (
  input: string,
  init: RequestInit,
) => Promise<Response>

/** 서비스 워커 콘솔. 응답 국가와 탐색 상한 경고만 남긴다 — OTT 제목은 남기지 않는다(SD-9, NFR-2·NFR-3). */
export interface ExtensionLog {
  debug(message: string): void
  warn(message: string): void
}

/** 작업 하나가 OTT를 부를 때 쓰는 것. */
export interface TaskContext {
  /** 작업 신호 — 120초 상한·포트 끊김·꺼짐으로 중단된다(이유는 `TaskAborted`). */
  readonly signal: AbortSignal
  readonly fetch: ExtensionFetch
  readonly log: ExtensionLog
}

/**
 * 작업이 끊긴 이유 — 작업 신호(`AbortSignal.reason`)에 실린다.
 *
 * - `timeout`: 요청을 받은 뒤 120초 → `collect-timeout`으로 답한다
 * - `disconnect`: 화면이 포트를 닫았거나 확장이 끊었다 → 아무것도 보내지 않는다
 * - `disabled`: 관리자가 팝업에서 확장을 껐다(SD-29) → `extension-disabled`로 답한다
 */
export class TaskAborted extends Error {
  readonly kind: 'timeout' | 'disconnect' | 'disabled'

  constructor(kind: 'timeout' | 'disconnect' | 'disabled') {
    super(`task aborted: ${kind}`)
    this.name = 'TaskAborted'
    this.kind = kind
  }
}

/** 받은 응답. 본문은 부르는 쪽이 원할 때만 읽는다. */
export interface FetchedResponse {
  readonly status: number
  /** 넘김을 따라간 뒤의 최종 주소(`Response.url`). */
  readonly url: string
  readonly text: string | null
}

/** 요청 하나가 상한을 넘겼거나 네트워크가 끊겼다 — 어느 실패로 볼지는 부르는 쪽이 정한다. */
export class RequestFailed extends Error {
  readonly timedOut: boolean

  constructor(timedOut: boolean) {
    super(timedOut ? 'request exceeded its limit' : 'network error')
    this.name = 'RequestFailed'
    this.timedOut = timedOut
  }
}

/**
 * OTT 요청 하나. 늘 `credentials: 'omit'`이고, 본문까지 `limitMs` 안에 받아야 한다. 다시 보내지 않는다.
 *
 * 작업이 중단되면 진행 중인 요청을 끊고 작업 신호의 이유(`TaskAborted`)를 그대로 던진다 — 상한 초과·
 * 네트워크 오류(`RequestFailed`)와 섞이지 않게.
 */
export async function send(
  ctx: TaskContext,
  url: string,
  init: RequestInit,
  limitMs: number,
  readBody: (status: number) => boolean,
): Promise<FetchedResponse> {
  ctx.signal.throwIfAborted()
  const request = new AbortController()
  const abortWithTask = () => request.abort()
  ctx.signal.addEventListener('abort', abortWithTask, { once: true })
  let timedOut = false
  const timer = setTimeout(() => {
    timedOut = true
    request.abort()
  }, limitMs)
  try {
    const response = await untilAborted(
      ctx.fetch(url, { ...init, credentials: 'omit', signal: request.signal }),
      request.signal,
    )
    if (!readBody(response.status)) {
      void response.body?.cancel().catch(() => undefined)
      return { status: response.status, url: response.url, text: null }
    }
    const text = await untilAborted(response.text(), request.signal)
    return { status: response.status, url: response.url, text }
  } catch {
    if (ctx.signal.aborted) {
      throw ctx.signal.reason
    }
    throw new RequestFailed(timedOut)
  } finally {
    clearTimeout(timer)
    ctx.signal.removeEventListener('abort', abortWithTask)
  }
}

/** 작업 신호를 따르는 대기 — 중단되면 그 이유로 바로 끝난다. */
export function sleep(ms: number, signal: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    if (signal.aborted) {
      reject(signal.reason)
      return
    }
    const onAbort = () => {
      clearTimeout(timer)
      reject(signal.reason)
    }
    const timer = setTimeout(() => {
      signal.removeEventListener('abort', onAbort)
      resolve()
    }, ms)
    signal.addEventListener('abort', onAbort, { once: true })
  })
}

/**
 * 끊긴 요청을 기다리지 않는다 — `fetch` 구현이 중단 신호를 늦게 따라도 작업은 그 자리에서 끝난다.
 */
function untilAborted<T>(promise: Promise<T>, signal: AbortSignal): Promise<T> {
  return new Promise<T>((resolve, reject) => {
    if (signal.aborted) {
      reject(signal.reason)
      return
    }
    const onAbort = () => reject(signal.reason)
    signal.addEventListener('abort', onAbort, { once: true })
    promise
      .then(resolve, reject)
      .finally(() => signal.removeEventListener('abort', onAbort))
  })
}
