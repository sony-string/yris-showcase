import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { expect, vi } from 'vitest'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { writeRecallMemo } from '@/lib/recall-session'
import { useAuthStore } from '@/stores/auth-store'
import { renderApp } from '@/test/test-utils'
import type { RecallMemo } from '@/schemas/episode-recall'
import ko from '@/locales/ko.json'

/**
 * 회차 추론 화면 테스트 공용 — 페이지 통합(SPEC-FDH-112-web §4). 목은 네트워크(MSW)에서만 덮는다.
 *
 * 진입은 실제 경로 그대로다: `/anime` 목록의 첫 카드(작품 1) → 「가이드 보기」 → 회차 모달 →
 * [장면으로 찾기] 탭. 모달 소비처가 가이드로 이동하는 것까지 함께 본다(§2.8 5).
 */

export const RECALL_ANIME_ID = 1
export const CHAT_ID = '6f1c1f2e-8f0e-4a51-9d7c-1e2b3c4d5e6f'

/** 서명 없는 가짜 AT — 화면은 payload의 `sub`만 읽는다(§3.5). */
export function fakeAccessToken(sub: string): string {
  const encode = (value: object) =>
    btoa(JSON.stringify(value))
      .replace(/=+$/, '')
      .replace(/\+/g, '-')
      .replace(/\//g, '_')
  return `${encode({ alg: 'HS256' })}.${encode({ sub, exp: 9_999_999_999 })}.sig`
}

/** 목 서버·부팅 refresh 모두 `uid` 계정으로 로그인된 상태를 세운다. */
export function signInAs(uid = 'uid-a'): void {
  setMockSignedIn(true)
  server.use(
    http.post('*/auth/refresh', () =>
      HttpResponse.json({ accessToken: fakeAccessToken(uid) }),
    ),
  )
}

export function signOut(): void {
  setMockSignedIn(false)
}

interface OpenOptions {
  /** 기본은 로그인(`uid-a`). null이면 비로그인. */
  uid?: string | null
  /** 가짜 타이머를 쓰는 테스트는 userEvent에 전진 함수를 넘긴다. */
  fakeTimers?: boolean
}

/** `/anime` 목록 첫 카드의 「가이드 보기」로 회차 모달을 연다. */
export async function openEpisodeDialog({
  uid = 'uid-a',
  fakeTimers = false,
}: OpenOptions = {}) {
  if (uid === null) signOut()
  else signInAs(uid)
  const rendered = await renderApp({ initialPath: '/anime' })
  const user = fakeTimers
    ? userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
    : userEvent.setup()
  await screen.findAllByRole('article')
  // 부팅 refresh가 끝나야 로그인 여부가 확정된다(§2.2 6).
  await waitFor(() =>
    expect(useAuthStore.getState().isSessionResolved).toBe(true),
  )
  const trigger = screen.getAllByRole('button', { name: '가이드 보기' })[0]
  await waitFor(() => expect(trigger).toBeEnabled())
  await user.click(trigger)
  const dialog = await screen.findByRole('dialog')
  return { ...rendered, user, dialog }
}

/** 모달을 열고 [장면으로 찾기] 탭으로 패널에 들어간다. */
export async function openRecallPanel(options: OpenOptions = {}) {
  const opened = await openEpisodeDialog(options)
  await opened.user.click(
    within(opened.dialog).getByRole('tab', { name: ko['recall.tab.scene'] }),
  )
  const panel = within(opened.dialog).getByRole('region', {
    name: ko['recall.title'],
  })
  return { ...opened, panel }
}

export function recallInput(): HTMLTextAreaElement {
  return screen.getByRole('textbox', { name: ko['recall.input.placeholder'] })
}

export function sendButton(): HTMLElement {
  return screen.getByRole('button', { name: ko['recall.send'] })
}

/** 입력창에 쓰고 보내기를 누른다. */
export async function sendText(
  user: ReturnType<typeof userEvent.setup>,
  text: string,
) {
  await user.type(recallInput(), text)
  await user.click(sendButton())
}

// ─────────────────────────── 스냅샷 ───────────────────────────

type Point = { seasonNumber: number; episodeNumber: number }

interface SnapshotOptions {
  chatId?: string
  seq?: number
  nextSeq?: number
  deadlineAt?: string | null
  pollAfterMs?: number
  remaining?: number
  resetsAt?: string | null
}

function envelope(last: object, options: SnapshotOptions, isFinal: boolean) {
  const seq = options.seq ?? 1
  return {
    // 비워 두면 목(`mockPost`·`mockGet`)이 요청 경로의 chatId로 채운다.
    chatId: options.chatId,
    nextSeq: options.nextSeq ?? seq + 1,
    deadlineAt:
      options.deadlineAt !== undefined
        ? options.deadlineAt
        : isFinal
          ? null
          : new Date(Date.now() + 45_000).toISOString().replace(/\.\d+Z$/, 'Z'),
    pollAfterMs: options.pollAfterMs ?? 0,
    last,
    quota: {
      remaining: options.remaining ?? 5,
      resetsAt: options.resetsAt ?? null,
    },
  }
}

export function inProgress(
  status: 'queued' | 'running',
  options: SnapshotOptions = {},
) {
  return envelope({ seq: options.seq ?? 1, status }, options, false)
}

export function succeeded(
  result: {
    status?: 'candidates' | 'need_more' | 'exhausted' | 'off_topic'
    candidates?: Point[]
    canSubmit?: boolean
    turn?: number
  } = {},
  options: SnapshotOptions = {},
) {
  const seq = options.seq ?? 1
  return envelope(
    {
      seq,
      status: 'succeeded',
      result: {
        status: result.status ?? 'candidates',
        candidates:
          result.candidates ??
          (result.status === undefined || result.status === 'candidates'
            ? [
                { seasonNumber: 1, episodeNumber: 3 },
                { seasonNumber: 2, episodeNumber: 5 },
                { seasonNumber: 1, episodeNumber: 7 },
              ]
            : []),
        canSubmit: result.canSubmit ?? true,
        turn: result.turn ?? seq,
      },
    },
    { remaining: 4, ...options },
    true,
  )
}

export function failed(
  status: 'failed' | 'timed_out',
  code: string,
  options: SnapshotOptions = {},
) {
  return envelope(
    { seq: options.seq ?? 1, status, error: { code } },
    options,
    true,
  )
}

export function problem(
  status: number,
  type: string,
  extra: Record<string, unknown> = {},
  headers: Record<string, string> = {},
) {
  return HttpResponse.json(
    { type, title: type, status, detail: 'mock', instance: '/mock', ...extra },
    {
      status,
      headers: { 'Content-Type': 'application/problem+json', ...headers },
    },
  )
}

// ─────────────────────────── 목 순서표 ───────────────────────────

type ReplyValue = Response | Record<string, unknown>
export type RecallReply =
  | ReplyValue
  | ((context: {
      chatId: string
      body: unknown
      call: number
    }) => ReplyValue | Promise<ReplyValue>)

function recallResolver(replies: RecallReply[], successStatus: number) {
  let call = 0
  return async ({
    request,
    params,
  }: {
    request: Request
    params: Record<string, string | readonly string[] | undefined>
  }) => {
    const chatId = String(params.chatId)
    const body =
      request.method === 'POST'
        ? await request
            .clone()
            .json()
            .catch(() => undefined)
        : undefined
    const reply = replies[Math.min(call, replies.length - 1)]
    call += 1
    if (reply === undefined) throw new Error('목 응답이 없다')
    const value =
      typeof reply === 'function' ? await reply({ chatId, body, call }) : reply
    // 같은 응답 객체를 여러 번 돌려주면 두 번째부터 본문이 이미 읽혀 있다 — 매번 복제한다.
    if (value instanceof Response) return value.clone()
    return HttpResponse.json(
      { ...value, chatId: value.chatId ?? chatId },
      { status: successStatus },
    )
  }
}

/** POST 응답을 차례로 준다 — 마지막 응답은 반복된다. 객체면 202 스냅샷(chatId는 요청 경로 값). */
export function mockPost(...replies: RecallReply[]): void {
  server.use(
    http.post(
      '*/v1/episode-recall/chats/:chatId/messages',
      recallResolver(replies, 202),
    ),
  )
}

/** GET 응답을 차례로 준다 — 마지막 응답은 반복된다. 객체면 200 스냅샷. */
export function mockGet(...replies: RecallReply[]): void {
  server.use(
    http.get('*/v1/episode-recall/chats/:chatId', recallResolver(replies, 200)),
  )
}

export function mockQuota(
  reply:
    { remaining: number; resetsAt?: string | null; limit?: number } | Response,
): void {
  server.use(
    http.get('*/v1/episode-recall/quota', () =>
      reply instanceof Response
        ? reply
        : HttpResponse.json({
            remaining: reply.remaining,
            limit: reply.limit ?? 5,
            resetsAt: reply.resetsAt ?? null,
          }),
    ),
  )
}

// ─────────────────────────── 요청 기록 ───────────────────────────

export interface RecordedRequest {
  method: string
  path: string
  body: unknown
  at: number
}

/**
 * recall 요청을 전부 기록한다 — 「요청 0건」·「같은 seq·본문」·간격 단언의 원천.
 * `request:start`는 핸들러보다 먼저 불려 응답 전 요청도 센다.
 */
export function recordRequests(): RecordedRequest[] {
  const requests: RecordedRequest[] = []
  server.events.on('request:start', async ({ request }) => {
    const url = new URL(request.url)
    requests.push({
      method: request.method,
      path: url.pathname,
      body:
        request.method === 'POST' || request.method === 'PUT'
          ? await request
              .clone()
              .json()
              .catch(() => undefined)
          : undefined,
      at: Date.now(),
    })
  })
  return requests
}

export function stopRecording(): void {
  server.events.removeAllListeners('request:start')
}

/**
 * 대화 요청(POST 전송·GET 조회)만 — 한도 조회는 뺀다. 한도까지 세려면 {@link allRecallRequests}.
 */
export function recallRequests(
  requests: RecordedRequest[],
  method?: 'GET' | 'POST',
): RecordedRequest[] {
  return requests.filter(
    (request) =>
      request.path.startsWith('/v1/episode-recall/chats/') &&
      (method === undefined || request.method === method),
  )
}

/** 한도 조회까지 포함한 recall 요청 전부. */
export function allRecallRequests(
  requests: RecordedRequest[],
): RecordedRequest[] {
  return requests.filter((request) =>
    request.path.startsWith('/v1/episode-recall/'),
  )
}

/** 복구 정보가 있는 대화 메모를 심는다(새로고침 뒤를 흉내 — 탭 sessionStorage). */
export function seedMemo(overrides: Partial<RecallMemo> = {}): RecallMemo {
  const memo: RecallMemo = {
    chatId: CHAT_ID,
    uid: 'uid-a',
    lang: 'ko',
    nextSeq: 1,
    answered: false,
    bubbles: [],
    pending: {
      seq: 1,
      text: '기차에서 싸우는 장면',
      sentAt: new Date().toISOString(),
    },
    ...overrides,
  }
  writeRecallMemo(RECALL_ANIME_ID, memo)
  return memo
}
