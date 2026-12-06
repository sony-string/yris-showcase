import { setNetflixExtensionConnect } from '@/lib/netflix-extension'
import {
  createFakePort,
  fakeNetflixReplies,
  isFakeNetflixMovie,
} from '@/mocks/netflix-extension'
import type { FakeExtensionSide } from '@/mocks/netflix-extension'
import {
  NETFLIX_EXTENSION_PROTOCOL,
  extensionRequestSchema,
} from '@/schemas/netflix-extension'
import type { ExtensionRequest } from '@/schemas/netflix-extension'

/**
 * 테스트용 가짜 어드민 OTT 수집 확장 (SPEC-FDH-230-web §3.6 · TVING은 SPEC-FDH-409-admin §3.8 규약 4).
 *
 * 설치 상태·`progress`·끊김·`failed`·규약 밖 메시지를 테스트가 정하고, 화면이 보낸 요청을 기록한다.
 * 정하지 않은 작업은 dev 가짜 확장과 같은 답(목 넷플릭스 픽스처)을 곧바로 보낸다. 화면 쪽 코드는
 * 실물과 같은 포트 래퍼(`lib/netflix-extension.ts`)를 그대로 지난다 — 갈아 끼우는 것은 전송 계층뿐이다.
 */

/**
 * `ready` 답함 · `disabled` 팝업에서 꺼짐(`hello` `enabled` false, 작업은 `extension-disabled`) ·
 * `missing` 연결할 런타임 없음 · `drop` 연결이 바로 끊김 · `silent` `hello`에 답 없음 ·
 * `{ protocol }` 다른 규약 번호로 답함
 *
 * `drop`은 실물 크롬 순서를 따른다 — 연결 직후 포트는 열려 있어 `postMessage`가 던지지 않고, 끊김
 * 알림(`onDisconnect`)이 뒤따른다.
 */
export type FakeInstallation =
  'ready' | 'disabled' | 'missing' | 'drop' | 'silent' | { protocol: number }

type JobType = Exclude<ExtensionRequest['type'], 'hello' | 'ping'>

/** 화면이 연 포트 하나의 작업. */
export interface FakeJob {
  readonly request: ExtensionRequest
  /** 이 작업 동안 받은 `ping` 수. */
  readonly pings: number
  /** 화면이 닫았거나 확장이 끊었다. */
  readonly isClosed: boolean
  /** 확장이 보낸다 — 규약 밖 값도 그대로 보낸다. */
  send: (message: unknown) => void
  /** 확장이 포트를 끊는다(서비스 워커 종료 흉내). */
  drop: () => void
  /** 목 픽스처 답을 보낸다. */
  replyDefault: () => void
}

export interface TestNetflixExtension {
  /** 받은 작업 전부(`hello`·`ping` 제외), 받은 순서. */
  readonly jobs: readonly FakeJob[]
  jobsOf: (type: JobType) => FakeJob[]
  /** 받은 `hello` 수. */
  hellos: () => number
  /** 그 종류 작업에 이렇게 답한다. 처리기가 아무것도 보내지 않으면 작업이 붙잡힌다. */
  on: (type: JobType, handler: (job: FakeJob) => void) => void
  /** 그 종류 작업을 붙잡는다 — 테스트가 나중에 `send`·`replyDefault`·`drop`한다. */
  hold: (type: JobType) => void
  setInstallation: (installation: FakeInstallation) => void
  /**
   * 영화를 못 읽는 옛 확장(0.3.0 전)처럼 — 넷플릭스 영화의 `collect`를 `failed`
   * `netflix-input-rejected` `MOVIE`로 거절한다(SPEC-FDH-230-web §3.4 종류 어긋남).
   */
  rejectMoviesAsLegacy: () => void
}

export function installTestNetflixExtension(
  initial: FakeInstallation = 'ready',
): TestNetflixExtension {
  let installation = initial
  let legacyMovies = false
  let helloCount = 0
  const jobs: FakeJob[] = []
  const handlers = new Map<JobType, (job: FakeJob) => void>()

  function answerHello(side: FakeExtensionSide) {
    helloCount += 1
    if (installation === 'silent') return
    const protocol =
      typeof installation === 'object'
        ? installation.protocol
        : NETFLIX_EXTENSION_PROTOCOL
    side.send({
      type: 'hello',
      protocol,
      version: '0.1.0',
      enabled: installation !== 'disabled',
    })
  }

  function connect() {
    let job: (FakeJob & { pings: number }) | null = null
    const { port, side } = createFakePort((message, portSide) => {
      const parsed = extensionRequestSchema.safeParse(message)
      if (!parsed.success) {
        portSide.send({ type: 'failed', code: 'invalid-request' })
        portSide.drop()
        return
      }
      const request = parsed.data
      if (request.type === 'ping') {
        if (job) job.pings += 1
        return
      }
      if (request.type === 'hello') {
        answerHello(portSide)
        return
      }
      if (job !== null) {
        // 한 포트에 두 번째 작업 — 실물 확장처럼 거절하고 끊는다.
        portSide.send({ type: 'failed', code: 'invalid-request' })
        portSide.drop()
        return
      }
      const created = {
        request,
        pings: 0,
        get isClosed() {
          return portSide.isClosed
        },
        send: portSide.send,
        drop: portSide.drop,
        replyDefault: () => {
          for (const reply of fakeNetflixReplies(request)) portSide.send(reply)
        },
      }
      job = created
      jobs.push(created)
      const handler = handlers.get(request.type)
      if (handler) handler(created)
      else if (
        legacyMovies &&
        request.type === 'collect' &&
        isFakeNetflixMovie(request.netflixTitleId)
      ) {
        portSide.send({
          type: 'failed',
          code: 'netflix-input-rejected',
          reason: 'MOVIE',
          netflixTitleId: request.netflixTitleId,
        })
      } else if (installation === 'disabled') {
        // 꺼진 확장은 넷플릭스를 부르지 않고 거절한다(SPEC-FDH-230-ext 케이스 34).
        portSide.send({
          type: 'failed',
          code: 'extension-disabled',
          ...(request.type === 'collect'
            ? { netflixTitleId: request.netflixTitleId }
            : {}),
          // TVING 묶음·수집 실패에는 그 작품 코드를 싣는다(규약 3).
          ...(request.type === 'tving-bundle' ||
          request.type === 'tving-collect'
            ? { tvingTitleId: request.tvingTitleId }
            : {}),
          // 쿠팡플레이 수집 실패에는 그 작품 ID를 싣는다(규약 4).
          ...(request.type === 'coupang-play-collect'
            ? { coupangPlayTitleId: request.coupangPlayTitleId }
            : {}),
        })
      } else created.replyDefault()
    })
    if (installation === 'drop') queueMicrotask(() => side.drop())
    return port
  }

  function apply() {
    setNetflixExtensionConnect(installation === 'missing' ? null : connect)
  }
  apply()

  return {
    jobs,
    jobsOf: (type) => jobs.filter((job) => job.request.type === type),
    hellos: () => helloCount,
    on: (type, handler) => handlers.set(type, handler),
    hold: (type) => handlers.set(type, () => {}),
    setInstallation: (next) => {
      installation = next
      apply()
    },
    rejectMoviesAsLegacy: () => {
      legacyMovies = true
    },
  }
}

/** 실물 전송 계층으로 되돌린다(jsdom에는 `chrome.runtime`이 없어 「확장 없음」이다). */
export function resetTestNetflixExtension(): void {
  setNetflixExtensionConnect(undefined)
}
