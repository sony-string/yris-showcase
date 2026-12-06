import { afterEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { guideAnime, setMockSignedIn } from '@/mocks/handlers'
import {
  RECALL_MEMO_PREFIX,
  readRecallMemo,
  recallMemoKey,
  writeRecallMemo,
} from '@/lib/recall-session'
import { useAuthStore } from '@/stores/auth-store'
import { renderApp } from '@/test/test-utils'
import {
  CHAT_ID,
  RECALL_ANIME_ID,
  fakeAccessToken,
  failed,
  inProgress,
  mockGet,
  mockPost,
  openEpisodeDialog,
  openRecallPanel,
  problem,
  recallInput,
  recallRequests,
  recordRequests,
  seedMemo,
  sendText,
  stopRecording,
  succeeded,
  type RecallReply,
} from '@/test/recall'
import ko from '@/locales/ko.json'

/**
 * 회차 추론 복귀·계정·대화 메모 (SPEC-FDH-112-web §2.1·§2.2·§2.7·§2.9 — 케이스 37(복귀)·43~56·59·61·
 * 63·66·70·78).
 *
 * 새로고침은 「메모를 심은 뒤 앱을 새로 띄우는 것」으로 흉내 낸다 — 메모가 탭 sessionStorage에
 * 있는 것이 복귀의 전부이기 때문이다(SD-16).
 */

afterEach(() => {
  stopRecording()
})

const acceptQueued: RecallReply = ({ body }) =>
  inProgress('queued', { seq: (body as { seq: number }).seq })

const previousExchange = [
  { role: 'user' as const, seq: 1, text: '첫 설명' },
  {
    role: 'bot' as const,
    seq: 1,
    result: {
      status: 'candidates' as const,
      candidates: [{ seasonNumber: 1, episodeNumber: 3 }],
      canSubmit: true,
      turn: 1,
    },
  },
]

function panelRegion() {
  return screen.getByRole('region', { name: ko['recall.title'] })
}

function recallKeys(): string[] {
  const keys: string[] = []
  for (let index = 0; index < window.sessionStorage.length; index += 1) {
    const key = window.sessionStorage.key(index)
    if (key?.startsWith(RECALL_MEMO_PREFIX)) keys.push(key)
  }
  return keys
}

function deferred() {
  let release: () => void = () => {}
  const gate = new Promise<void>((resolve) => {
    release = resolve
  })
  return { gate, release }
}

describe('새로고침 뒤 복귀 (§2.7)', () => {
  it('케이스 43 — 찾는 중에 새로고침하면 패널로 열려 이전 말풍선과 잠긴 입력·버튼을 보이고 POST 없이 결과를 1회 반영한다', async () => {
    const requests = recordRequests()
    seedMemo({
      nextSeq: 2,
      answered: true,
      bubbles: previousExchange,
      pending: { seq: 2, text: '둘째 설명', sentAt: new Date().toISOString() },
    })
    const { gate, release } = deferred()
    mockGet(inProgress('running', { seq: 2 }), async () => {
      await gate
      return succeeded({}, { seq: 2 })
    })

    await openEpisodeDialog()

    const panel = panelRegion()
    expect(within(panel).getByText('첫 설명')).toBeInTheDocument()
    expect(within(panel).getByText('둘째 설명')).toBeInTheDocument()
    expect(within(panel).getByText(ko['recall.searching'])).toBeInTheDocument()
    await waitFor(() => expect(recallRequests(requests, 'GET')).toHaveLength(2))
    expect(recallInput()).toBeDisabled()
    expect(
      within(panel).getByRole('button', { name: '시즌 1 · 3화' }),
    ).toBeDisabled()

    release()
    await within(panel).findByText('입력 2 / 5')
    expect(
      within(panel).getAllByText(ko['recall.result.candidates']),
    ).toHaveLength(2)
    expect(recallRequests(requests, 'POST')).toHaveLength(0)
  })

  it('케이스 86 — 새로고침 뒤 복귀(running)를 기다리는 동안 [대화 초기화]는 비활성이다', async () => {
    seedMemo({
      nextSeq: 2,
      answered: true,
      bubbles: previousExchange,
      pending: { seq: 2, text: '둘째 설명', sentAt: new Date().toISOString() },
    })
    mockGet(
      inProgress('running', { seq: 2 }),
      () => new Promise<never>(() => {}),
    )

    await openEpisodeDialog()

    const panel = panelRegion()
    expect(within(panel).getByText('첫 설명')).toBeInTheDocument()
    await within(panel).findByText(ko['recall.searching'])
    expect(
      within(panel).getByRole('button', { name: ko['recall.reset'] }),
    ).toBeDisabled()
  })

  it('케이스 44 — 끊긴 뒤 GET이 succeeded면 결과를 반영하고 복구 정보를 지우며 입력 수는 서버 값 그대로다', async () => {
    const requests = recordRequests()
    seedMemo()
    mockGet(succeeded({}, { seq: 1 }))

    await openEpisodeDialog()

    const panel = panelRegion()
    await within(panel).findByText(ko['recall.result.candidates'])
    expect(within(panel).getByText('입력 1 / 5')).toBeInTheDocument()
    expect(readRecallMemo(RECALL_ANIME_ID)?.pending).toBeNull()
    expect(recallRequests(requests, 'POST')).toHaveLength(0)
  })

  it.each([
    ['failed', 'recall-upstream-failed', 'recall.notice.failed'],
    ['timed_out', 'recall-timeout', 'recall.notice.timedOut'],
  ] as const)(
    '케이스 45 — 복귀 GET이 %s면 문구를 구분하고 글을 복원하며 자동 재전송이 없다',
    async (status, code, messageKey) => {
      const requests = recordRequests()
      seedMemo()
      mockGet(failed(status, code))

      await openEpisodeDialog()

      const panel = panelRegion()
      expect(await within(panel).findByText(ko[messageKey])).toBeInTheDocument()
      expect(recallInput()).toHaveValue('기차에서 싸우는 장면')
      expect(recallRequests(requests, 'POST')).toHaveLength(0)
    },
  )

  it('케이스 46 — sentAt이 24시간 전이면 조회 없이 결과 만료 알림, 글은 입력창에, 새 대화다', async () => {
    const requests = recordRequests()
    seedMemo({
      pending: {
        seq: 1,
        text: '어제 물어본 장면',
        sentAt: new Date(
          Date.now() - 24 * 60 * 60 * 1000 - 1_000,
        ).toISOString(),
      },
    })

    await openEpisodeDialog()

    const panel = panelRegion()
    expect(
      await within(panel).findByText(ko['recall.notice.expired']),
    ).toBeInTheDocument()
    expect(recallInput()).toHaveValue('어제 물어본 장면')
    expect(within(panel).getByText('입력 0 / 5')).toBeInTheDocument()
    expect(recallRequests(requests)).toHaveLength(0)
    expect(readRecallMemo(RECALL_ANIME_ID)).toBeNull()
  })

  it('케이스 47 — 메모 uid와 AT sub가 다르면 조회 없이 yris.recall. 키를 모두 지우고 다른 계정 알림과 새 대화다', async () => {
    const requests = recordRequests()
    seedMemo({ uid: 'uid-b' })
    writeRecallMemo(2, {
      chatId: CHAT_ID,
      uid: 'uid-b',
      lang: 'ko',
      nextSeq: 2,
      answered: true,
      bubbles: [],
      pending: null,
    })

    await openEpisodeDialog({ uid: 'uid-a' })

    const panel = panelRegion()
    expect(
      await within(panel).findByText(ko['recall.notice.otherAccount']),
    ).toBeInTheDocument()
    expect(recallKeys()).toHaveLength(0)
    expect(recallRequests(requests)).toHaveLength(0)
    expect(within(panel).getByText('입력 0 / 5')).toBeInTheDocument()
    expect(recallInput()).toHaveValue('')
  })

  it('케이스 48 — GET 200에서 보내던 seq가 nextSeq와 같으면(미등록) 같은 seq·본문으로 POST한다', async () => {
    const requests = recordRequests()
    seedMemo({
      nextSeq: 2,
      answered: true,
      bubbles: previousExchange,
      pending: { seq: 2, text: '둘째 설명', sentAt: new Date().toISOString() },
    })
    mockGet(succeeded({}, { seq: 1, nextSeq: 2 }), succeeded({}, { seq: 2 }))
    mockPost(acceptQueued)

    await openEpisodeDialog()

    await waitFor(
      () => expect(recallRequests(requests, 'POST')).toHaveLength(1),
      {
        timeout: 3_000,
      },
    )
    expect(recallRequests(requests, 'POST')[0]?.body).toEqual({
      seq: 2,
      animeId: RECALL_ANIME_ID,
      lang: 'ko',
      text: '둘째 설명',
    })
    await within(panelRegion()).findByText('입력 2 / 5')
  })

  it('케이스 49 — 보내던 seq가 last.seq보다 작으면(다른 탭이 이어 보냄) 메모를 지우고 새 대화다', async () => {
    const requests = recordRequests()
    seedMemo()
    mockGet(succeeded({}, { seq: 2 }))

    await openEpisodeDialog()

    const panel = panelRegion()
    await waitFor(() =>
      expect(within(panel).queryByText(ko['recall.searching'])).toBeNull(),
    )
    expect(readRecallMemo(RECALL_ANIME_ID)).toBeNull()
    expect(within(panel).getByText('입력 0 / 5')).toBeInTheDocument()
    expect(panel.querySelector('[data-notice]')).toBeNull()
    expect(recallRequests(requests)).toHaveLength(1)
  })

  it('케이스 37 — 복귀 재전송이 409 recall-state-stale이면 결과 만료이고 자동 재전송이 더 없다', async () => {
    const requests = recordRequests()
    seedMemo({
      nextSeq: 2,
      answered: true,
      bubbles: previousExchange,
      pending: { seq: 2, text: '둘째 설명', sentAt: new Date().toISOString() },
    })
    mockGet(problem(404, 'recall-chat-not-found'))
    mockPost(problem(409, 'recall-state-stale'))

    await openEpisodeDialog()

    const panel = panelRegion()
    expect(
      await within(panel).findByText(ko['recall.notice.expired'], undefined, {
        timeout: 3_000,
      }),
    ).toBeInTheDocument()
    expect(recallInput()).toHaveValue('둘째 설명')
    expect(within(panel).getByText('입력 0 / 5')).toBeInTheDocument()
    expect(
      within(panel).queryByRole('button', { name: ko['recall.resend'] }),
    ).toBeNull()
    expect(recallRequests(requests, 'POST')).toHaveLength(1)
  })

  it('케이스 63 — 복귀 GET이 400이면 메모를 지우고 서버 실패 알림(다시 보내기 없음)과 새 대화다', async () => {
    seedMemo()
    mockGet(problem(400, 'invalid-request'))

    await openEpisodeDialog()

    const panel = panelRegion()
    expect(
      await within(panel).findByText(ko['recall.notice.failed']),
    ).toBeInTheDocument()
    expect(
      within(panel).queryByRole('button', { name: ko['recall.resend'] }),
    ).toBeNull()
    expect(readRecallMemo(RECALL_ANIME_ID)).toBeNull()
    expect(within(panel).getByText('입력 0 / 5')).toBeInTheDocument()
  })

  it('케이스 59 — 메모 lang이 en이고 표시가 ko면 문구는 ko, 다음 POST의 lang은 en이다', async () => {
    const requests = recordRequests()
    seedMemo({ lang: 'en' })
    mockGet(
      succeeded({ status: 'need_more' }, { seq: 1 }),
      succeeded({}, { seq: 2 }),
    )
    mockPost(acceptQueued)

    const { user } = await openEpisodeDialog()
    const panel = panelRegion()
    await within(panel).findByText(ko['recall.result.needMore'])

    await sendText(user, 'more')

    await within(panel).findByText(ko['recall.result.candidates'])
    expect(recallRequests(requests, 'POST')[0]?.body).toMatchObject({
      seq: 2,
      lang: 'en',
    })
  })

  it('케이스 61 — 메모 JSON이 깨졌으면 지우고 새 대화다', async () => {
    window.sessionStorage.setItem(recallMemoKey(RECALL_ANIME_ID), '{"chatId":')

    const { dialog, user } = await openEpisodeDialog()

    // 복구 정보가 없으니 폼으로 열린다.
    expect(
      within(dialog).getByRole('tab', { name: ko['recall.tab.scene'] }),
    ).toBeInTheDocument()
    expect(
      window.sessionStorage.getItem(recallMemoKey(RECALL_ANIME_ID)),
    ).toBeNull()
    await user.click(
      within(dialog).getByRole('tab', { name: ko['recall.tab.scene'] }),
    )
    expect(within(panelRegion()).getByText('입력 0 / 5')).toBeInTheDocument()
  })
})

describe('세션과 로그인 (§2.2)', () => {
  it('케이스 70 — 세션 확인 중이면 복구 정보가 있어도 로그인 안내·조회가 없고 확인이 끝난 뒤 판정한다', async () => {
    const requests = recordRequests()
    // 목록의 「가이드 보기」는 세션 확정 전 막혀 있다(SPEC-FDH-27-entry E-d) — 확정 전에도 열리는
    // 진입은 가이드 머리글의 「회차 변경」이다. 그 작품(가이드 목 501)에 메모를 심는다.
    writeRecallMemo(guideAnime.animeId, {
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
    })
    setMockSignedIn(true)
    const { gate, release } = deferred()
    server.use(
      http.post('*/auth/refresh', async () => {
        await gate
        return HttpResponse.json({ accessToken: fakeAccessToken('uid-a') })
      }),
    )
    mockGet(succeeded({}, { seq: 1 }))
    await renderApp({ initialPath: '/anime/501/guide/2/3' })
    const user = userEvent.setup()
    await user.click(await screen.findByRole('button', { name: '회차 변경' }))
    await screen.findByRole('dialog')

    const panel = panelRegion()
    expect(useAuthStore.getState().isSessionResolved).toBe(false)
    expect(within(panel).queryByText(ko['recall.login.prompt'])).toBeNull()
    expect(recallRequests(requests)).toHaveLength(0)

    release()
    await within(panel).findByText(ko['recall.result.candidates'])
    expect(recallRequests(requests, 'GET')).toHaveLength(1)
  })

  it('케이스 50 — GET 401에 재발급도 실패하면 오류 문구가 아닌 로그인 안내, 입력 막힘, 메모 유지다', async () => {
    let refreshCalls = 0
    mockPost(acceptQueued)
    mockGet(problem(401, 'unauthenticated'))
    const { user, panel } = await openRecallPanel()
    server.use(
      http.post('*/auth/refresh', () => {
        refreshCalls += 1
        return problem(401, 'refresh-rejected')
      }),
    )

    await sendText(user, '장면')

    expect(
      await within(panel).findByText(ko['recall.login.prompt']),
    ).toBeInTheDocument()
    // 재발급은 거절 뒤 1회 다시 보내 2건이다(SPEC-FDH-234-web-refresh §2) — 세 번째는 없다.
    expect(refreshCalls).toBe(2)
    expect(within(panel).queryByText(ko['recall.notice.failed'])).toBeNull()
    expect(recallInput()).toBeDisabled()
    expect(readRecallMemo(RECALL_ANIME_ID)?.pending).toMatchObject({
      seq: 1,
      text: '장면',
    })
  })

  it('케이스 51 — 로그인이 풀린 뒤 같은 sub로 다시 로그인해 모달을 열면 같은 대화로 돌아가고 진행 중이면 POST가 더 없다', async () => {
    const requests = recordRequests()
    mockPost(acceptQueued)
    mockGet(problem(401, 'unauthenticated'))
    const { user, panel } = await openRecallPanel()
    server.use(
      http.post('*/auth/refresh', () => problem(401, 'refresh-rejected')),
    )
    await sendText(user, '장면')
    await within(panel).findByText(ko['recall.login.prompt'])
    await user.click(
      within(screen.getByRole('dialog')).getByRole('button', {
        name: ko['episodeDialog.close'],
      }),
    )
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())

    // 같은 계정으로 다시 로그인.
    useAuthStore.getState().setAccessToken(fakeAccessToken('uid-a'))
    mockGet(inProgress('running'), () => new Promise<never>(() => {}))
    await user.click(
      screen.getAllByRole('button', { name: '가이드 보기' })[0] as HTMLElement,
    )

    const reopened = panelRegion()
    expect(within(reopened).getByText('장면')).toBeInTheDocument()
    expect(
      within(reopened).getByText(ko['recall.searching']),
    ).toBeInTheDocument()
    await waitFor(() =>
      expect(recallRequests(requests, 'GET').length).toBeGreaterThanOrEqual(3),
    )
    expect(recallRequests(requests, 'POST')).toHaveLength(1)
  })
})

describe('모달 닫기·폼 다녀오기 (§2.1·§2.6)', () => {
  it('케이스 52 — 복구 정보가 없으면 모달을 닫을 때 메모를 지우고 다시 열면 새 대화다', async () => {
    const { user, panel } = await openRecallPanel()
    await sendText(user, '첫 설명')
    await within(panel).findByText('입력 1 / 5')
    expect(readRecallMemo(RECALL_ANIME_ID)).not.toBeNull()

    await user.click(
      within(screen.getByRole('dialog')).getByRole('button', {
        name: ko['episodeDialog.close'],
      }),
    )
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(readRecallMemo(RECALL_ANIME_ID)).toBeNull()

    await user.click(
      screen.getAllByRole('button', { name: '가이드 보기' })[0] as HTMLElement,
    )
    const dialog = await screen.findByRole('dialog')
    await user.click(
      within(dialog).getByRole('tab', { name: ko['recall.tab.scene'] }),
    )
    expect(within(panelRegion()).getByText('입력 0 / 5')).toBeInTheDocument()
    expect(within(panelRegion()).queryByText('첫 설명')).toBeNull()
  })

  it('케이스 53 — 찾는 중에 ✕로 닫으면 요청을 끊고 메모는 둔다', async () => {
    let getSignal: AbortSignal | undefined
    mockPost(acceptQueued)
    server.use(
      http.get('*/v1/episode-recall/chats/:chatId', ({ request }) => {
        getSignal = request.signal
        return new Promise<never>(() => {})
      }),
    )
    const { user } = await openRecallPanel()
    await sendText(user, '장면')
    await waitFor(() => expect(getSignal).toBeDefined())

    await user.click(
      within(screen.getByRole('dialog')).getByRole('button', {
        name: ko['episodeDialog.close'],
      }),
    )

    await waitFor(() => expect(getSignal?.aborted).toBe(true))
    expect(readRecallMemo(RECALL_ANIME_ID)?.pending).toMatchObject({
      seq: 1,
      text: '장면',
    })
  })

  it('케이스 56 — 찾는 중에 폼에 다녀오면 GET을 끊고 다시 조회하며 POST는 더 없다', async () => {
    const requests = recordRequests()
    mockPost(acceptQueued)
    mockGet(() => new Promise<never>(() => {}))
    const { user, dialog } = await openRecallPanel()
    await sendText(user, '장면')
    await waitFor(() => expect(recallRequests(requests, 'GET')).toHaveLength(1))

    await user.click(
      within(dialog).getByRole('tab', { name: ko['recall.tab.pick'] }),
    )
    mockGet(succeeded({}))
    await user.click(
      within(dialog).getByRole('tab', { name: ko['recall.tab.scene'] }),
    )

    await within(panelRegion()).findByText(ko['recall.result.candidates'])
    expect(recallRequests(requests, 'GET')).toHaveLength(2)
    expect(recallRequests(requests, 'POST')).toHaveLength(1)
  })

  it('케이스 66 — 찾는 중에 [회차 직접 고르기]를 누르면 알림 없이 뒤따르는 recall 요청이 0건이고 메모는 남는다', async () => {
    const requests = recordRequests()
    mockPost(acceptQueued)
    mockGet(problem(503, 'recall-unavailable', {}, { 'Retry-After': '1' }))
    const { user, panel, dialog } = await openRecallPanel()
    await sendText(user, '장면')
    await within(panel).findByText(ko['recall.notice.reconnecting'])
    const before = recallRequests(requests).length

    await user.click(
      within(dialog).getByRole('tab', { name: ko['recall.tab.pick'] }),
    )

    // 재조회 간격(1초)을 넘겨 기다려도 더 나가지 않는다.
    await new Promise((resolve) => setTimeout(resolve, 1_300))
    expect(recallRequests(requests)).toHaveLength(before)
    expect(dialog.querySelector('[data-notice]')).toBeNull()
    expect(readRecallMemo(RECALL_ANIME_ID)?.pending).toMatchObject({ seq: 1 })
  })

  it('케이스 54 — A 작품에 복구 정보를 둔 채 B에서 보내도 A 메모는 그대로고 A 모달에서 A 결과를 반영한다', async () => {
    seedMemo()
    const seeded = window.sessionStorage.getItem(recallMemoKey(RECALL_ANIME_ID))
    mockPost(acceptQueued)
    mockGet(({ chatId }) =>
      chatId === CHAT_ID
        ? succeeded(
            { candidates: [{ seasonNumber: 1, episodeNumber: 1 }] },
            { seq: 1 },
          )
        : succeeded({}, { seq: 1 }),
    )
    signInAsA()
    await renderApp({ initialPath: '/anime' })
    const user = userEvent.setup()
    await screen.findAllByRole('article')
    await waitFor(() =>
      expect(useAuthStore.getState().isSessionResolved).toBe(true),
    )

    // B(작품 2)의 모달 — 복구 정보가 없어 폼으로 열린다.
    await user.click(
      screen.getAllByRole('button', { name: '가이드 보기' })[1] as HTMLElement,
    )
    const dialogB = await screen.findByRole('dialog')
    await user.click(
      within(dialogB).getByRole('tab', { name: ko['recall.tab.scene'] }),
    )
    await sendText(user, 'B의 장면')
    await within(panelRegion()).findByText(ko['recall.result.candidates'])
    expect(window.sessionStorage.getItem(recallMemoKey(RECALL_ANIME_ID))).toBe(
      seeded,
    )
    await user.click(
      within(screen.getByRole('dialog')).getByRole('button', {
        name: ko['episodeDialog.close'],
      }),
    )
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())

    // A(작품 1)의 모달 — 복구 정보가 있어 패널로 열리고 A의 결과를 받는다.
    await user.click(
      screen.getAllByRole('button', { name: '가이드 보기' })[0] as HTMLElement,
    )
    await screen.findByRole('dialog')
    expect(
      await within(panelRegion()).findByRole('button', {
        name: '시즌 1 · 1화',
      }),
    ).toBeInTheDocument()
    expect(
      within(panelRegion()).getByText('기차에서 싸우는 장면'),
    ).toBeInTheDocument()
  })
})

describe('계정 (§2.9)', () => {
  it('케이스 55 — 로그아웃하면 메모 2개가 있어도 yris.recall. 키가 0개다', async () => {
    seedMemo()
    writeRecallMemo(2, {
      chatId: CHAT_ID,
      uid: 'uid-a',
      lang: 'ko',
      nextSeq: 2,
      answered: true,
      bubbles: [],
      pending: null,
    })
    expect(recallKeys()).toHaveLength(2)
    setMockSignedIn(true)
    await renderApp({ initialPath: '/' })
    const user = userEvent.setup()

    await user.click(await screen.findByRole('button', { name: 'meowing' }))
    await user.click(
      screen.getByRole('menuitem', { name: ko['account.logout'] }),
    )

    await waitFor(() => expect(useAuthStore.getState().accessToken).toBeNull())
    expect(recallKeys()).toHaveLength(0)
  })

  it('케이스 78 — 루프 중 401 재발급 AT의 sub가 다르면 재요청 0건, yris.recall. 키 0개, 다른 계정 알림, 새 대화다', async () => {
    const requests = recordRequests()
    mockPost(acceptQueued)
    mockGet(problem(401, 'unauthenticated'), succeeded({}))
    const { user, panel } = await openRecallPanel({ uid: 'uid-a' })
    server.use(
      http.post('*/auth/refresh', () =>
        HttpResponse.json({ accessToken: fakeAccessToken('uid-b') }),
      ),
    )

    await sendText(user, '장면')

    expect(
      await within(panel).findByText(ko['recall.notice.otherAccount']),
    ).toBeInTheDocument()
    expect(recallRequests(requests, 'GET')).toHaveLength(1)
    expect(recallKeys()).toHaveLength(0)
    expect(within(panel).getByText('입력 0 / 5')).toBeInTheDocument()
    expect(within(panel).queryByText('장면')).toBeNull()
  })

  it('케이스 78 — 혼잡 재전송 전에 sub가 바뀌면 재전송하지 않고 다른 계정 알림과 새 대화다', async () => {
    const requests = recordRequests()
    mockPost(
      problem(429, 'recall-busy', {}, { 'Retry-After': '1' }),
      acceptQueued,
    )
    const { user, panel } = await openRecallPanel({ uid: 'uid-a' })
    await sendText(user, '장면')
    await waitFor(() =>
      expect(recallRequests(requests, 'POST')).toHaveLength(1),
    )

    useAuthStore.getState().setAccessToken(fakeAccessToken('uid-b'))

    expect(
      await within(panel).findByText(ko['recall.notice.otherAccount']),
    ).toBeInTheDocument()
    await new Promise((resolve) => setTimeout(resolve, 1_300))
    expect(recallRequests(requests, 'POST')).toHaveLength(1)
    expect(recallKeys()).toHaveLength(0)
  })
})

function signInAsA() {
  setMockSignedIn(true)
  server.use(
    http.post('*/auth/refresh', () =>
      HttpResponse.json({ accessToken: fakeAccessToken('uid-a') }),
    ),
  )
}
