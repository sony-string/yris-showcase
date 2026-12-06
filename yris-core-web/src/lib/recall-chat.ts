import type { QueryClient } from '@tanstack/react-query'
import {
  fetchRecallChat,
  postRecallMessage,
  recallQuotaQueryKey,
} from '@/api/episode-recall'
import { fetchEpisodes, episodesQueryOptions } from '@/api/episodes'
import { track } from '@/lib/analytics'
import { isApiError } from '@/lib/api-client'
import {
  clearRecallMemos,
  currentRecallUid,
  readRecallMemo,
  removeRecallMemo,
  uidFromAccessToken,
  writeRecallMemo,
} from '@/lib/recall-session'
import {
  RECALL_ERROR_TYPES,
  type RecallBubble,
  type RecallPending,
  type RecallPoint,
  type RecallQuota,
  type RecallSnapshot,
} from '@/schemas/episode-recall'
import type { EpisodeList } from '@/schemas/episodes'
import type { Language } from '@/lib/i18n'
import type { EpisodeRef } from '@/lib/reading-history'

/**
 * 회차 추론 대화의 상태 기계 (SPEC-FDH-112-web §2.4~§2.9 · §5 · ARCH-FDH-112 §3 Frontend).
 *
 * React 밖의 순수 객체다 — 전송·조회 루프·재전송·복귀가 전부 `await` 사이에서 순번·상태 순위·
 * 복구 정보를 대조해야 해서, 렌더 주기에 묶인 effect로 쪼개면 「어느 응답이 최신인가」를
 * 판정하는 자리가 흩어진다. 화면은 `useRecallChat`이 `useSyncExternalStore`로 구독한다.
 *
 * 불변식
 * - 탭당 활성 요청(POST·GET)은 1개다. 새 흐름을 시작하면 이전 흐름을 끊는다(`startRun`).
 * - `await` 뒤에는 늘 `isCurrent(run)`을 본다 — 끊긴 흐름의 늦은 응답은 화면에 닿지 않는다.
 * - 복구 정보(`pending`)는 POST 전에 쓰고 결과 반영 뒤 지운다(ARCH §3 상태 자리).
 * - 새 요청은 사용자가 보내기·[다시 보내기]를 누를 때만 만든다. 자동 재전송은 같은 순번뿐이다(FR-12).
 */

export type RecallNoticeKind =
  | 'reconnecting'
  | 'failed'
  | 'failedFinal'
  | 'timedOut'
  | 'expired'
  | 'otherAccount'
  | 'quotaExhausted'

export interface RecallNotice {
  kind: RecallNoticeKind
  /** 소진 알림의 충전 시각(§2.3 4). */
  resetsAt?: string | null
  /** [다시 보내기]가 보낼 글 — 실패한 요청의 원문이다(§2.5 10). */
  resendText?: string
}

export interface RecallConversation {
  chatId: string
  /** 첫 전송 때의 계정. 대화 메모의 `uid`다. */
  uid: string | null
  /** 첫 전송 때의 표시 언어로 고정된다(§2.4 4). */
  lang: Language | null
  nextSeq: number
  /** 첫 succeeded를 받아 차감된 대화 — 한도 0이어도 이어진다(§2.3 3). */
  answered: boolean
  /** 확정된 말풍선. 보내는 중인 사용자 말풍선은 `pending`에서 파생한다. */
  bubbles: RecallBubble[]
  pending: RecallPending | null
  /** 409 `recall-turn-limit`로 입력이 닫힌 대화(§5.3). */
  turnLimited: boolean
}

/**
 * - `searching`: 찾는 중·연결 확인 중(보내던 요청이 있고 루프가 돈다)
 * - `loginRequired`: 401 재발급 실패(§2.2 4) — 입력·버튼 막힘, 메모 유지
 * - `checking`: 후보 클릭 직전 목록 재확인(§2.8 4)
 */
export type RecallPhase = 'idle' | 'searching' | 'loginRequired' | 'checking'

export interface RecallChatState {
  conversation: RecallConversation
  phase: RecallPhase
  notice: RecallNotice | null
  draft: string
  /** NotReady로 판정된 후보 — `${seq}:${season}:${episode}`. */
  notReady: ReadonlySet<string>
}

export interface RecallChatDeps {
  animeId: number
  queryClient: QueryClient
  /** 지금 표시 언어 — 새 대화의 `lang`과 회차 목록 키가 이 값이다. */
  language: () => Language
  onSelect: (ref: EpisodeRef) => void
}

/** 자동 재전송(혼잡 429·응답 없음 복귀)은 연속 5회까지(§2.7 · §5.3). */
export const RECALL_MAX_RESENDS = 5
/** 결과 보관 24시간(SD-17) — 같은 브라우저 시계끼리 비교한다(§8). */
const RESULT_TTL_MS = 24 * 60 * 60 * 1000
/** 재조회·재전송 간격표(초) — `Retry-After`가 없을 때만 쓰고 이 표에만 ±20% 지터(§5.2). */
const BACKOFF_SECONDS = [1, 2, 4, 8]
const BACKOFF_CAP_SECONDS = 10

const RANK = { queued: 0, running: 1, succeeded: 2, failed: 2, timed_out: 2 }
const FINAL_RANK = 2

/** 지금 기다리는 순번과, 그 순번에서 받은 가장 높은 상태 순위·최종 반영 여부(§2.5 2~4). */
export interface SnapshotGate {
  seq: number
  rank: number
  finalApplied: boolean
}

export function openSnapshotGate(seq: number): SnapshotGate {
  return { seq, rank: -1, finalApplied: false }
}

/**
 * 활성 대화의 스냅샷 하나를 받을지 판정한다(§2.5 2~4). 받으면 `gate`를 올린다.
 * - `drop`: 기다리는 순번보다 앞이거나, 같은 순번에서 순위가 낮거나(`queued` < `running` < 최종),
 *   이미 반영한 최종 — 최종은 순번당 1번만 반영한다
 * - `superseded`: 기다리는 순번보다 뒤 — 다른 탭이 이어 보냈다
 * - `progress`: 진행 중 — 루프를 잇는다
 * - `final`: 이 순번의 첫 최종
 */
export function admitSnapshot(
  gate: SnapshotGate,
  last: Pick<RecallSnapshot['last'], 'seq' | 'status'>,
): 'drop' | 'superseded' | 'progress' | 'final' {
  if (last.seq < gate.seq) return 'drop'
  if (last.seq > gate.seq) return 'superseded'
  const rank = RANK[last.status]
  if (rank < gate.rank || (rank === FINAL_RANK && gate.finalApplied)) {
    return 'drop'
  }
  gate.rank = rank
  if (rank < FINAL_RANK) return 'progress'
  gate.finalApplied = true
  return 'final'
}

export function recallInterval(
  retryAfterSeconds: number | null,
  attempt: number,
): number {
  if (retryAfterSeconds !== null) return retryAfterSeconds * 1000
  const base = BACKOFF_SECONDS[attempt] ?? BACKOFF_CAP_SECONDS
  return Math.round(base * 1000 * (0.8 + Math.random() * 0.4))
}

export function candidateKey(seq: number, point: RecallPoint): string {
  return `${seq}:${point.seasonNumber}:${point.episodeNumber}`
}

/** NotReady 판정(LD-9 · §2.8 2) — 목록에 없거나, 상한이 없거나, 상한보다 뒤(시즌 먼저)면 열 수 없다. */
export function isCandidateOpenable(
  list: EpisodeList,
  point: RecallPoint,
): boolean {
  const season = list.seasons.find(
    (entry) => entry.seasonNumber === point.seasonNumber,
  )
  const listed = season?.episodes.some(
    (episode) => episode.episodeNumber === point.episodeNumber,
  )
  if (!listed) return false
  const ceiling = list.publishedCeiling
  if (!ceiling) return false
  if (point.seasonNumber !== ceiling.seasonNumber) {
    return point.seasonNumber < ceiling.seasonNumber
  }
  return point.episodeNumber <= ceiling.episodeNumber
}

function newConversation(): RecallConversation {
  return {
    chatId: crypto.randomUUID(),
    uid: null,
    lang: null,
    nextSeq: 1,
    answered: false,
    bubbles: [],
    pending: null,
    turnLimited: false,
  }
}

/** 5번째 결과를 받았거나 입력 수 초과로 닫힌 대화 — 폼에 다녀오면 새 대화다(§2.1 7). */
export function isConversationSpent(conversation: RecallConversation): boolean {
  if (conversation.turnLimited) return true
  const lastBot = conversation.bubbles.findLast(
    (bubble) => bubble.role === 'bot',
  )
  return (
    lastBot !== undefined && 'result' in lastBot && !lastBot.result.canSubmit
  )
}

type PostErrorAction =
  | { kind: 'busy'; retryAfter: number | null }
  | { kind: 'noResponse' }
  | { kind: 'login' }
  | { kind: 'failed' }
  | { kind: 'failedFinal' }
  | { kind: 'expired' }
  | { kind: 'turnLimit' }
  | { kind: 'quota'; resetsAt: string | null }

type GetErrorAction =
  | { kind: 'reconnect'; retryAfter: number | null }
  | { kind: 'notFound' }
  | { kind: 'login' }
  | { kind: 'failedFinal' }

/** POST 오류 → 화면(§5.3 표). `ApiError`가 아닌 예외(본문 읽기·JSON·202 스키마 위반)는 응답 없음이다. */
function classifyPostError(error: unknown): PostErrorAction {
  if (!isApiError(error)) return { kind: 'noResponse' }
  const { status, type } = error
  if (status === 0) return { kind: 'noResponse' }
  if (status === 401) return { kind: 'login' }
  if (status === 429 && type === RECALL_ERROR_TYPES.quotaExhausted) {
    return { kind: 'quota', resetsAt: error.problem.resetsAt ?? null }
  }
  if (status === 429 && type === RECALL_ERROR_TYPES.busy) {
    return { kind: 'busy', retryAfter: error.retryAfterSeconds }
  }
  if (
    (status === 400 && type === RECALL_ERROR_TYPES.stateInvalid) ||
    (status === 409 && type === RECALL_ERROR_TYPES.stateStale) ||
    (status === 409 && type === RECALL_ERROR_TYPES.requestConflict)
  ) {
    return { kind: 'expired' }
  }
  if (status === 409 && type === RECALL_ERROR_TYPES.turnLimit) {
    return { kind: 'turnLimit' }
  }
  if (
    (status === 400 && type === RECALL_ERROR_TYPES.invalidRequest) ||
    (status === 409 && type === RECALL_ERROR_TYPES.inProgress) ||
    status === 503
  ) {
    return { kind: 'failed' }
  }
  // 500·502·504와 그 밖의 5xx는 서버가 받았는지 모른다 — 복귀 순서로 묻는다(ARCH §3 통신 오류).
  if (status >= 500) return { kind: 'noResponse' }
  return { kind: 'failedFinal' }
}

/** GET 오류 → 화면(§5.3 표). 네트워크·429·5xx·스키마 위반은 포기하지 않는다. */
function classifyGetError(error: unknown): GetErrorAction {
  if (!isApiError(error)) return { kind: 'reconnect', retryAfter: null }
  const { status } = error
  if (status === 0 || status === 429 || status >= 500) {
    return { kind: 'reconnect', retryAfter: error.retryAfterSeconds }
  }
  if (status === 401) return { kind: 'login' }
  if (status === 404) return { kind: 'notFound' }
  return { kind: 'failedFinal' }
}

type ApplyOutcome = 'continue' | 'drop' | 'final' | 'superseded' | 'foreign'

export class RecallChatController {
  private state: RecallChatState
  private readonly listeners = new Set<() => void>()
  private readonly deps: RecallChatDeps
  private runId = 0
  private abortController: AbortController | null = null
  /** 지금 기다리는 순번의 반영 관문(§2.5 2~4). 최종을 반영하거나 요청을 접으면 null이다. */
  private waiting: SnapshotGate | null = null
  private resends = 0
  /** 방문 분석에 센 질문(`대화:순번`) — 자동 재전송이 같은 순번을 다시 보내도 한 번만 센다. */
  private readonly trackedSends = new Set<string>()
  private errorAttempts = 0
  private overdueAttempts = 0
  /** 메모에 복구 정보가 있는 채로 열렸다 — 첫 활성화에서 복귀를 시작한다(§2.1 5). */
  private recoverOnActivate: boolean

  constructor(deps: RecallChatDeps) {
    this.deps = deps
    const memo = readRecallMemo(deps.animeId)
    let conversation: RecallConversation
    if (memo?.pending) {
      conversation = {
        chatId: memo.chatId,
        uid: memo.uid,
        lang: memo.lang,
        nextSeq: memo.nextSeq,
        answered: memo.answered,
        bubbles: memo.bubbles,
        pending: memo.pending,
        turnLimited: false,
      }
    } else {
      // 복구 정보가 없는 메모는 열 때 지우고 새 대화로 둔다(§2.1 5).
      if (memo) removeRecallMemo(deps.animeId)
      conversation = newConversation()
    }
    this.recoverOnActivate = conversation.pending !== null
    this.state = {
      conversation,
      phase: conversation.pending ? 'searching' : 'idle',
      notice: null,
      draft: '',
      notReady: new Set(),
    }
  }

  readonly subscribe = (listener: () => void): (() => void) => {
    this.listeners.add(listener)
    return () => this.listeners.delete(listener)
  }

  readonly getState = (): RecallChatState => this.state

  setOnSelect(onSelect: (ref: EpisodeRef) => void): void {
    this.deps.onSelect = onSelect
  }

  private setState(patch: Partial<RecallChatState>): void {
    this.state = { ...this.state, ...patch }
    this.listeners.forEach((listener) => listener())
  }

  // ─────────────────────────── 생명주기 ───────────────────────────

  /** 패널이 보이고 세션이 확정됐다(§2.2 6) — 보내던 요청이 있으면 다시 조회한다. */
  activate(): void {
    const { conversation, phase } = this.state
    if (!conversation.pending) return
    if (
      this.recoverOnActivate ||
      phase === 'searching' ||
      phase === 'loginRequired'
    ) {
      this.recoverOnActivate = false
      this.resume()
    }
  }

  /** 폼으로 가기·모달 닫기·언마운트 — 요청을 끊고 메모는 둔다(§2.6 2). */
  deactivate(): void {
    this.stopRun()
    const { phase, notice } = this.state
    if (phase === 'checking') this.setState({ phase: 'idle' })
    if (notice?.kind === 'reconnecting') this.setState({ notice: null })
  }

  /** 모달이 닫힌다 — 복구 정보가 없는 메모는 지운다(§2.1 6). */
  dispose(): void {
    this.stopRun()
    if (!this.state.conversation.pending) removeRecallMemo(this.deps.animeId)
  }

  /** 트리거로 패널에 들어온다 — 5회를 다 쓴 대화면 새 대화다(§2.1 7). */
  enterPanel(): void {
    if (this.state.phase !== 'idle') return
    if (isConversationSpent(this.state.conversation)) {
      removeRecallMemo(this.deps.animeId)
      this.setState({
        conversation: newConversation(),
        notice: null,
        draft: '',
        notReady: new Set(),
      })
    }
  }

  /**
   * [대화 초기화] — 화면에서만 새 대화로 바꾼다(SD-19). 서버 호출은 없고, 차감은 새 대화의 첫
   * 결과 때다(FR-13). 보내던 요청이 남아 있으면 하지 않는다 — 나머지 비활성 조건(시작 전·남은
   * 대화 0·미지원)은 한도를 아는 훅이 판정한다.
   */
  resetConversation(): void {
    const { conversation, phase } = this.state
    if (phase !== 'idle' || conversation.pending) return
    this.waiting = null
    this.stopRun()
    removeRecallMemo(this.deps.animeId)
    this.setState({
      conversation: newConversation(),
      notice: null,
      draft: '',
      notReady: new Set(),
    })
  }

  setDraft(draft: string): void {
    this.setState({ draft })
  }

  // ─────────────────────────── 전송 (§2.4) ───────────────────────────

  send(): void {
    const text = this.state.draft.trim()
    if (text === '' || this.state.phase !== 'idle') return
    this.dispatch(text)
  }

  /** [다시 보내기] — 같은 글을 그때의 `nextSeq`로(§2.5 10). */
  resend(): void {
    const text = this.state.notice?.resendText
    if (text === undefined || this.state.phase !== 'idle') return
    this.dispatch(text)
  }

  private dispatch(text: string): void {
    const uid = currentRecallUid()
    if (uid === null) return
    const { conversation } = this.state
    if (conversation.uid !== null && conversation.uid !== uid) {
      this.handleOtherAccount()
      return
    }
    // ① 순번 ② 복구 정보 기록 ③ 말풍선·잠금 ④ POST — 이 순서가 계약이다(§2.4 3).
    const pending: RecallPending = {
      seq: conversation.nextSeq,
      text,
      sentAt: new Date().toISOString(),
    }
    const next: RecallConversation = {
      ...conversation,
      uid,
      lang: conversation.lang ?? this.deps.language(),
      pending,
    }
    this.persist(next)
    this.resends = 0
    this.errorAttempts = 0
    this.overdueAttempts = 0
    this.waiting = openSnapshotGate(pending.seq)
    this.setState({
      conversation: next,
      phase: 'searching',
      notice: null,
      draft: '',
    })
    const run = this.startRun()
    void this.postLoop(run, pending)
  }

  // ─────────────────────────── 복귀 (§2.7) ───────────────────────────

  private resume(): void {
    const { conversation } = this.state
    const { pending } = conversation
    if (!pending) return
    const uid = currentRecallUid()
    // 1행 — AT 없음: 로그인 안내, 메모 유지.
    if (uid === null) {
      this.stopRun()
      this.setState({ phase: 'loginRequired', notice: null })
      return
    }
    // 2행 — 다른 계정.
    if (conversation.uid !== null && conversation.uid !== uid) {
      this.handleOtherAccount()
      return
    }
    // 3행 — 보낸 지 24시간: 결과 만료, 조회 없음.
    if (Date.now() - Date.parse(pending.sentAt) >= RESULT_TTL_MS) {
      this.expire(pending.text)
      return
    }
    this.resends = 0
    this.errorAttempts = 0
    this.overdueAttempts = 0
    this.waiting = openSnapshotGate(pending.seq)
    this.setState({ phase: 'searching', notice: null })
    const run = this.startRun()
    void this.getLoop(run, pending, 'recover', 0)
  }

  // ─────────────────────────── 루프 ───────────────────────────

  private async postLoop(run: number, pending: RecallPending): Promise<void> {
    const { conversation } = this.state
    const lang = conversation.lang ?? this.deps.language()
    for (;;) {
      let snapshot: RecallSnapshot
      try {
        snapshot = await postRecallMessage(
          conversation.chatId,
          {
            seq: pending.seq,
            animeId: this.deps.animeId,
            lang,
            text: pending.text,
          },
          this.signal(),
        )
      } catch (error) {
        // 끊은 요청은 오류 종류와 무관하게 무시한다 — 래퍼는 abort도 network-error로 던진다(§5.3).
        if (!this.isCurrent(run)) return
        const action = classifyPostError(error)
        switch (action.kind) {
          case 'busy':
            if (this.resends >= RECALL_MAX_RESENDS) {
              this.failRequest(pending, 'failed', false)
              return
            }
            this.resends += 1
            await this.sleep(
              recallInterval(action.retryAfter, this.resends - 1),
            )
            if (!this.isCurrent(run) || !this.accountStillMatches()) return
            continue
          case 'noResponse':
            // 서버가 받았는지 모른다 — 먼저 묻는다(§2.7 4행부터).
            return this.getLoop(run, pending, 'recover', 0)
          case 'login':
            this.requireLogin()
            return
          case 'failed':
            this.failRequest(pending, 'failed', false)
            return
          case 'failedFinal':
            this.failRequest(pending, 'failedFinal', false)
            return
          case 'expired':
            this.expire(pending.text)
            return
          case 'turnLimit':
            this.closeByTurnLimit(pending)
            return
          case 'quota':
            this.exhaustQuota(pending, action.resetsAt)
            return
        }
      }
      if (!this.isCurrent(run)) return
      this.resends = 0
      this.trackSend(pending.seq)
      const outcome = this.applySnapshot(snapshot)
      if (outcome !== 'continue' && outcome !== 'drop') return
      return this.getLoop(run, pending, 'follow', snapshot.pollAfterMs)
    }
  }

  /**
   * 대화 조회 루프 — 응답 전 다음 요청 없음, 화면 타임아웃 없음(ARCH §3 전송·조회).
   * `recover`면 첫 응답에 §2.7 표 4~6행을 먼저 적용한다.
   */
  private async getLoop(
    run: number,
    pending: RecallPending,
    mode: 'recover' | 'follow',
    firstDelayMs: number,
  ): Promise<void> {
    const { chatId } = this.state.conversation
    let delayMs = firstDelayMs
    let recovering = mode === 'recover'
    for (;;) {
      if (delayMs > 0) {
        await this.sleep(delayMs)
        if (!this.isCurrent(run)) return
      }
      const requestedAt = Date.now()
      let snapshot: RecallSnapshot
      try {
        snapshot = await fetchRecallChat(chatId, this.signal())
      } catch (error) {
        if (!this.isCurrent(run)) return
        const action = classifyGetError(error)
        switch (action.kind) {
          case 'reconnect':
            this.setState({ notice: { kind: 'reconnecting' } })
            delayMs = recallInterval(action.retryAfter, this.errorAttempts)
            this.errorAttempts += 1
            continue
          case 'notFound':
            // 7행 — 서버에 없다: 같은 순번·본문으로 재전송.
            return this.autoResend(run, pending)
          case 'login':
            this.requireLogin()
            return
          case 'failedFinal':
            this.failAndRestart(pending)
            return
        }
      }
      if (!this.isCurrent(run)) return
      // 응답을 받으면 간격을 처음으로 돌린다(§5.2).
      this.errorAttempts = 0
      if (this.state.notice?.kind === 'reconnecting') {
        this.setState({ notice: null })
      }
      if (recovering) {
        recovering = false
        if (snapshot.chatId === chatId && snapshot.last.seq !== pending.seq) {
          // 5행 — 보내던 순번이 아직 등록되지 않았다.
          if (pending.seq >= snapshot.nextSeq) {
            return this.autoResend(run, pending)
          }
          // 6행 — 다른 탭이 이어 보냈다(§2.5 3).
          this.supersede()
          return
        }
      }
      const outcome = this.applySnapshot(snapshot)
      if (outcome !== 'continue' && outcome !== 'drop') return
      // 기한이 지난 뒤 보낸 GET도 최종이 아니면 알림 없이 §5.2 간격으로(§2.6 3).
      const overdue =
        snapshot.deadlineAt !== null &&
        requestedAt > Date.parse(snapshot.deadlineAt)
      if (overdue) {
        delayMs = recallInterval(null, this.overdueAttempts)
        this.overdueAttempts += 1
      } else {
        delayMs = snapshot.pollAfterMs
      }
    }
  }

  /** 같은 순번·본문 자동 재전송 — 간격을 두고 연속 5회까지, 넘으면 서버 실패·복구 정보 유지(§2.7). */
  private async autoResend(run: number, pending: RecallPending): Promise<void> {
    if (this.resends >= RECALL_MAX_RESENDS) {
      this.failRequest(pending, 'failed', true)
      return
    }
    this.resends += 1
    await this.sleep(recallInterval(null, this.resends - 1))
    if (!this.isCurrent(run) || !this.accountStillMatches()) return
    return this.postLoop(run, pending)
  }

  // ─────────────────────────── 스냅샷 반영 (§2.5) ───────────────────────────

  /** POST 202와 GET 200을 같은 함수로 반영한다(§2.5 1). */
  private applySnapshot(snapshot: RecallSnapshot): ApplyOutcome {
    const { conversation } = this.state
    if (snapshot.chatId.toLowerCase() !== conversation.chatId.toLowerCase()) {
      return 'foreign'
    }
    if (!this.waiting) return 'drop'
    const verdict = admitSnapshot(this.waiting, snapshot.last)
    if (verdict === 'drop') return 'drop'
    if (verdict === 'superseded') {
      this.supersede()
      return 'superseded'
    }
    this.overwriteQuota(snapshot.quota)
    if (verdict === 'progress') return 'continue'
    this.applyFinal(snapshot)
    return 'final'
  }

  private applyFinal(snapshot: RecallSnapshot): void {
    const { conversation } = this.state
    const { last } = snapshot
    const text = conversation.pending?.text ?? ''
    const userBubble: RecallBubble = { role: 'user', seq: last.seq, text }
    this.waiting = null
    this.stopRun()

    if (last.status === 'succeeded') {
      const next: RecallConversation = {
        ...conversation,
        bubbles: [
          ...conversation.bubbles,
          userBubble,
          { role: 'bot', seq: last.seq, result: last.result },
        ],
        nextSeq: snapshot.nextSeq,
        answered: true,
        pending: null,
      }
      this.persist(next)
      this.setState({
        conversation: next,
        phase: 'idle',
        notice: null,
        notReady: this.judgeCandidates(last.seq, last.result.candidates),
      })
      track('recall_result', {
        result_status: last.result.status,
        turn: last.result.turn,
      })
      return
    }

    if (
      last.status === 'failed' &&
      last.error.code === RECALL_ERROR_TYPES.unsupported
    ) {
      // 미지원 작품: 알림 대신 봇 말풍선, 이 대화의 입력을 닫는다(SD-14).
      const next: RecallConversation = {
        ...conversation,
        bubbles: [
          ...conversation.bubbles,
          userBubble,
          { role: 'bot', seq: last.seq, unsupported: true },
        ],
        nextSeq: snapshot.nextSeq,
        pending: null,
      }
      this.persist(next)
      this.setState({ conversation: next, phase: 'idle', notice: null })
      track('recall_result', { result_status: 'unsupported' })
      return
    }

    // 서버 실패·시간 초과: 글 복원, 직전 응답의 버튼은 그대로(SD-10).
    const next: RecallConversation = {
      ...conversation,
      nextSeq: snapshot.nextSeq,
      pending: null,
    }
    this.persist(next)
    this.setState({
      conversation: next,
      phase: 'idle',
      draft: text,
      notice: {
        kind: last.status === 'timed_out' ? 'timedOut' : 'failed',
        resendText: text,
      },
    })
  }

  /** 서버가 질문을 받았다(202) — 방문 분석의 질문 수. */
  private trackSend(seq: number): void {
    const key = `${this.state.conversation.chatId}:${seq}`
    if (this.trackedSends.has(key)) return
    this.trackedSends.add(key)
    track('chat_send', { chat_type: 'recall', anime_id: this.deps.animeId })
  }

  /** 그 순번의 답이 몇 번째 답이었는가 — 후보를 고른 답을 찾는다. */
  private answerTurn(seq: number): number | undefined {
    for (const bubble of this.state.conversation.bubbles) {
      if (bubble.role === 'bot' && bubble.seq === seq && 'result' in bubble) {
        return bubble.result.turn
      }
    }
    return undefined
  }

  /** 스냅샷의 `quota`는 한도 캐시가 있을 때만 덮어쓴다(`limit`은 그대로, §2.5 8). */
  private overwriteQuota(quota: RecallSnapshot['quota']): void {
    this.deps.queryClient.setQueryData<RecallQuota>(
      recallQuotaQueryKey,
      (previous) =>
        previous === undefined
          ? undefined
          : {
              ...previous,
              remaining: quota.remaining,
              resetsAt: quota.resetsAt,
            },
    )
  }

  /** 결과를 받을 때 캐시된 회차 목록으로 판정한다 — 목록이 없으면 Default로 두고 클릭 때 판정(§2.8 3). */
  private judgeCandidates(
    seq: number,
    candidates: RecallPoint[],
  ): ReadonlySet<string> {
    const list = this.deps.queryClient.getQueryData(
      episodesQueryOptions(this.deps.animeId, this.deps.language()).queryKey,
    )
    const notReady = new Set(this.state.notReady)
    if (list === undefined) return notReady
    candidates.forEach((point) => {
      if (!isCandidateOpenable(list, point)) {
        notReady.add(candidateKey(seq, point))
      }
    })
    return notReady
  }

  // ─────────────────────────── 요청 상태 전이 (§5.1) ───────────────────────────

  /**
   * 서버 실패 — 글 복원, 복구 정보 삭제. `keepPending`은 응답 없음 재전송이 5회를 넘긴 경우뿐이다
   * (서버가 받았는지 끝내 모른다 — 다시 열면 복귀가 묻는다, §2.7).
   */
  private failRequest(
    pending: RecallPending,
    kind: 'failed' | 'failedFinal',
    keepPending: boolean,
  ): void {
    this.waiting = null
    this.stopRun()
    const next: RecallConversation = {
      ...this.state.conversation,
      pending: keepPending ? pending : null,
    }
    this.persist(next)
    this.setState({
      conversation: next,
      phase: 'idle',
      draft: pending.text,
      notice: kind === 'failed' ? { kind, resendText: pending.text } : { kind },
    })
  }

  /** GET 400·표 밖 4xx — 서버 실패(다시 보내기 없음), 메모 삭제, 새 대화(§5.3). */
  private failAndRestart(pending: RecallPending): void {
    this.waiting = null
    this.stopRun()
    removeRecallMemo(this.deps.animeId)
    this.setState({
      conversation: newConversation(),
      phase: 'idle',
      draft: pending.text,
      notice: { kind: 'failedFinal' },
      notReady: new Set(),
    })
  }

  /** 결과 만료 — 글은 입력창에, 새 대화, 자동 재전송·[다시 보내기] 없음(SD-18). */
  private expire(text: string): void {
    this.waiting = null
    this.stopRun()
    removeRecallMemo(this.deps.animeId)
    this.setState({
      conversation: newConversation(),
      phase: 'idle',
      draft: text,
      notice: { kind: 'expired' },
      notReady: new Set(),
    })
  }

  /** 다른 탭이 이어 보냈다 — 루프를 끝내고 메모를 지운 뒤 새 대화, 알림 없음(§2.5 3). */
  private supersede(): void {
    this.waiting = null
    this.stopRun()
    removeRecallMemo(this.deps.animeId)
    this.setState({
      conversation: newConversation(),
      phase: 'idle',
      notice: null,
      draft: '',
      notReady: new Set(),
    })
  }

  private closeByTurnLimit(pending: RecallPending): void {
    this.waiting = null
    this.stopRun()
    const next: RecallConversation = {
      ...this.state.conversation,
      pending: null,
      turnLimited: true,
    }
    this.persist(next)
    this.setState({
      conversation: next,
      phase: 'idle',
      notice: null,
      draft: pending.text,
    })
  }

  /** POST 429 소진 — 게이지 0, 입력 막힘, 쓴 글은 막힌 입력창에 그대로(§2.3 6). */
  private exhaustQuota(pending: RecallPending, resetsAt: string | null): void {
    track('chat_quota_exhausted', { chat_type: 'recall' })
    this.waiting = null
    this.stopRun()
    this.deps.queryClient.setQueryData<RecallQuota>(
      recallQuotaQueryKey,
      (previous) =>
        previous === undefined
          ? undefined
          : { ...previous, remaining: 0, resetsAt },
    )
    const next: RecallConversation = {
      ...this.state.conversation,
      pending: null,
    }
    this.persist(next)
    this.setState({
      conversation: next,
      phase: 'idle',
      draft: pending.text,
      notice: { kind: 'quotaExhausted', resetsAt },
    })
  }

  /** 충전 시각이 지나 한도가 돌아왔다(§2.3 5). */
  clearQuotaNotice(): void {
    if (this.state.notice?.kind === 'quotaExhausted') {
      this.setState({ notice: null })
    }
  }

  /** 401 재발급 실패 — 로그인 안내를 말풍선 끝에, 입력·버튼 막힘, 메모 유지(§2.2 4). */
  private requireLogin(): void {
    this.stopRun()
    this.setState({ phase: 'loginRequired', notice: null })
  }

  // ─────────────────────────── 계정 대조 (§2.9) ───────────────────────────

  /** AT가 새 값으로 바뀐 직후 — 래퍼의 재시도보다 먼저 불린다(§2.9 4). */
  handleAccessTokenChange(accessToken: string | null): void {
    if (accessToken === null) return
    const { uid } = this.state.conversation
    if (uid === null) return
    if (uidFromAccessToken(accessToken) !== uid) this.handleOtherAccount()
  }

  /** 자동 재전송 직전 대조(§2.9 2). 다르면 정리까지 하고 false. */
  private accountStillMatches(): boolean {
    const current = currentRecallUid()
    const { uid } = this.state.conversation
    if (current === null || uid === null || current === uid) return true
    this.handleOtherAccount()
    return false
  }

  private handleOtherAccount(): void {
    this.waiting = null
    this.stopRun()
    clearRecallMemos()
    // 한도 캐시는 전 계정의 값이다 — 다시 받는다.
    void this.deps.queryClient.invalidateQueries({
      queryKey: recallQuotaQueryKey,
    })
    this.setState({
      conversation: newConversation(),
      phase: 'idle',
      notice: { kind: 'otherAccount' },
      draft: '',
      notReady: new Set(),
    })
  }

  // ─────────────────────────── 후보 선택 (§2.8) ───────────────────────────

  /**
   * Default 후보 클릭 — 입력·버튼을 잠그고 목록을 다시 받아 판정한다(§2.8 4~7). 상태 알림은 다음
   * 전송·응답·대화 초기화에서만 내린다(§5.1) — 서버 실패·시간 초과 알림과 [다시 보내기]는 확인
   * 중에도, NotReady로 끝난 뒤에도 그대로다. 다시 받기 실패만 새 알림으로 바꾼다(§2.8 7).
   */
  async selectCandidate(seq: number, point: RecallPoint): Promise<void> {
    if (this.state.phase !== 'idle') return
    this.setState({ phase: 'checking' })
    const run = this.startRun()
    const lang = this.deps.language()
    let list: EpisodeList
    try {
      list = await fetchEpisodes(this.deps.animeId, lang)
    } catch {
      if (!this.isCurrent(run)) return
      this.setState({ phase: 'idle', notice: { kind: 'failedFinal' } })
      return
    }
    if (!this.isCurrent(run)) return
    this.deps.queryClient.setQueryData(
      episodesQueryOptions(this.deps.animeId, lang).queryKey,
      list,
    )
    if (isCandidateOpenable(list, point)) {
      this.setState({ phase: 'idle' })
      track('episode_select', {
        anime_id: this.deps.animeId,
        season: point.seasonNumber,
        episode: point.episodeNumber,
        select_method: 'recall',
        turn: this.answerTurn(seq),
      })
      // 진행도 쓰기 없음 — 모달이 닫히고 모달을 연 쪽이 가이드로 이동한다(SD-3).
      this.deps.onSelect({
        season: point.seasonNumber,
        episode: point.episodeNumber,
      })
      return
    }
    const notReady = new Set(this.state.notReady)
    notReady.add(candidateKey(seq, point))
    this.setState({ phase: 'idle', notReady })
  }

  // ─────────────────────────── 기반 ───────────────────────────

  private persist(conversation: RecallConversation): void {
    if (conversation.uid === null || conversation.lang === null) return
    writeRecallMemo(this.deps.animeId, {
      chatId: conversation.chatId,
      uid: conversation.uid,
      lang: conversation.lang,
      nextSeq: conversation.nextSeq,
      answered: conversation.answered,
      bubbles: conversation.bubbles,
      pending: conversation.pending,
    })
  }

  /** 새 흐름 — 이전 흐름의 요청·대기를 끊는다(탭당 활성 요청 1개). */
  private startRun(): number {
    this.abortController?.abort()
    this.abortController = new AbortController()
    this.runId += 1
    return this.runId
  }

  private stopRun(): void {
    this.abortController?.abort()
    this.abortController = null
    this.runId += 1
  }

  private isCurrent(run: number): boolean {
    return run === this.runId
  }

  private signal(): AbortSignal | undefined {
    return this.abortController?.signal
  }

  /** 끊기면 곧바로 풀린다 — 풀린 뒤 호출부가 `isCurrent`로 거른다. */
  private sleep(ms: number): Promise<void> {
    const signal = this.signal()
    return new Promise((resolve) => {
      if (ms <= 0 || signal?.aborted) {
        resolve()
        return
      }
      const timer = setTimeout(resolve, ms)
      signal?.addEventListener(
        'abort',
        () => {
          clearTimeout(timer)
          resolve()
        },
        { once: true },
      )
    })
  }
}
