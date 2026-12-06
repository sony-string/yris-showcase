import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, delay, http } from 'msw'
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import ko from '@/locales/ko.json'
import en from '@/locales/en.json'
import { readingHistoryAdapter } from '@/lib/reading-history'
import { STORAGE_KEYS } from '@/lib/storage'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { useAuthStore } from '@/stores/auth-store'
import { renderApp } from '@/test/test-utils'

/**
 * 읽음 이력 동기화 모달 (SPEC-FDH-121-progress-fe §4 케이스 11~24·27·28 — 컴포넌트 계층).
 *
 * 페이지 통합으로 검증한다 — 호스트가 `__root`에 살아서 라우트와 무관하게 서는 것이 계약의
 * 일부다(§3). 모킹은 네트워크 레벨(MSW)뿐이고 훅·저장소는 실물을 쓴다.
 *
 * 케이스 1~10·26(로컬 저장 모듈)은 `lib/reading-history.test.ts`, 케이스 25(선언 422 관측)는
 * `ProgressDeclareButton.test.tsx` 케이스 6이 진다.
 */

const ANIME = 42
const syncRequests: string[] = []

beforeEach(() => {
  syncRequests.length = 0
  server.events.on('request:start', ({ request }) => {
    if (request.url.includes('/reading-history')) syncRequests.push(request.url)
  })
})

afterEach(() => {
  server.events.removeAllListeners('request:start')
})

function givenLocalHistory() {
  readingHistoryAdapter.declareProgress(ANIME, { season: 2, episode: 5 })
}

function givenSignedIn() {
  setMockSignedIn(true)
  useAuthStore.getState().setAccessToken('test-access-token')
}

function storedRaw(): string | null {
  return window.localStorage.getItem(STORAGE_KEYS.readingHistory)
}

/** 로그인 + 로컬 이력이 있는 상태로 띄운다 — 트리거가 성립하는 기본형. */
async function renderWithHistory() {
  givenLocalHistory()
  givenSignedIn()
  const rendered = await renderApp({ initialPath: '/' })
  const user = userEvent.setup()
  const dialog = await screen.findByRole('dialog')
  return { ...rendered, user, dialog }
}

function submitButton(dialog: HTMLElement) {
  return within(dialog).getByRole('button', {
    name: ko['sync.prompt.submit'],
  })
}

/** 제출 응답을 테스트가 정하는 목 — 기본 목은 전량 수용이라 실패·제외는 여기서 만든다. */
function givenSyncResponds(responder: Parameters<typeof http.post>[1]): {
  calls: number[]
} {
  const calls: number[] = []
  server.use(
    http.post('*/v1/users/me/reading-history/sync', async (info) => {
      calls.push(1)
      return responder(info)
    }),
  )
  return { calls }
}

describe('동기화 모달', () => {
  it('케이스 11 — 로그인 + 로컬 항목이 있으면 뜨고, 서버 값과 비교하지 않는다', async () => {
    const { dialog } = await renderWithHistory()

    expect(
      within(dialog).getByRole('heading', { name: ko['sync.prompt.title'] }),
    ).toBeInTheDocument()
    // 표시 판정에 서버 상태가 끼지 않는다 — 띄우기 전 읽음 이력 왕복이 0건이다.
    expect(syncRequests).toHaveLength(0)
  })

  it('케이스 12 — 로컬이 비었거나 비로그인이면 뜨지 않는다', async () => {
    givenSignedIn()
    await renderApp({ initialPath: '/' })
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())

    useAuthStore.getState().clear()
    givenLocalHistory()
    await renderApp({ initialPath: '/' })
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
  })

  it('케이스 13 — 닫지 않고 이탈했다가 다시 진입해도 다시 잡힌다', async () => {
    const { router } = await renderWithHistory()

    await router.navigate({ to: '/anime' })

    // "방금 로그인했는가"가 아니라 상태로 판정하므로 이동해도 트리거가 풀리지 않는다.
    expect(await screen.findByRole('dialog')).toBeInTheDocument()
    expect(storedRaw()).not.toBeNull()
  })

  it('케이스 14 — 수락하면 저장분을 그대로 올리고 완료로 전이한다', async () => {
    let submitted: unknown = null
    server.use(
      http.post('*/v1/users/me/reading-history/sync', async ({ request }) => {
        submitted = await request.json()
        return HttpResponse.json({ items: [], skipped: [] })
      }),
    )
    const { dialog, user } = await renderWithHistory()

    await user.click(submitButton(dialog))

    expect(
      await within(dialog).findByRole('heading', {
        name: ko['sync.done.title'],
      }),
    ).toBeInTheDocument()
    expect(submitted).toEqual({
      v: 1,
      progress: {
        '42': { season: 2, episode: 5, updatedAt: expect.any(Number) },
      },
      recentView: {},
    })
  })

  it('케이스 15 — 제출 중에는 모달을 유지하고 재클릭해도 요청은 1건이다', async () => {
    const { calls } = givenSyncResponds(async () => {
      await delay(50)
      return HttpResponse.json({ items: [], skipped: [] })
    })
    const { dialog, user } = await renderWithHistory()

    const button = submitButton(dialog)
    await user.click(button)
    await user.click(button)
    await user.click(button)

    expect(dialog).toBeInTheDocument()
    await within(dialog).findByRole('heading', { name: ko['sync.done.title'] })
    expect(calls).toHaveLength(1)
  })

  it('케이스 16 — 서버가 건너뛴 항목이 있으면 완료 화면이 무엇이 빠졌는지 알린다', async () => {
    server.use(
      http.post('*/v1/users/me/reading-history/sync', () =>
        HttpResponse.json({
          items: [],
          skipped: [
            {
              axis: 'progress',
              animeId: 99,
              season: 1,
              episode: 3,
              reason: 'anime-not-found',
            },
            {
              axis: 'recentView',
              animeId: 98,
              season: 2,
              episode: 1,
              reason: 'episode-not-found',
            },
          ],
        }),
      ),
    )
    const { dialog, user } = await renderWithHistory()

    await user.click(submitButton(dialog))

    await within(dialog).findByRole('heading', { name: ko['sync.done.title'] })
    // 노출되지 않은 소멸이 곧 유실이다 — 건수가 문구에 실려야 한다.
    expect(within(dialog).getByText(/2건/)).toBeInTheDocument()
  })

  it('케이스 16b — 제외 안내가 영어에서도 건수까지 렌더된다', async () => {
    // `{{count}}`는 i18next가 복수형 키(`_one`·`_other`)로 먼저 찾는 특별 취급 변수다. 번들에
    // 복수형 변형이 없으므로 기본 키로 폴백해야 하는데, 그 폴백이 안 되면 화면에 **키 문자열이
    // 그대로** 노출된다. 한국어는 복수형이 없어 이 사고가 안 드러나므로 영어로 고정한다.
    server.use(
      http.post('*/v1/users/me/reading-history/sync', () =>
        HttpResponse.json({
          items: [],
          skipped: [
            {
              axis: 'progress',
              animeId: 99,
              season: 1,
              episode: 3,
              reason: 'anime-not-found',
            },
          ],
        }),
      ),
    )
    givenLocalHistory()
    givenSignedIn()
    await renderApp({ initialPath: '/', language: 'en' })
    const user = userEvent.setup()
    const dialog = await screen.findByRole('dialog')

    await user.click(
      within(dialog).getByRole('button', { name: en['sync.prompt.submit'] }),
    )

    await within(dialog).findByRole('heading', { name: en['sync.done.title'] })
    expect(within(dialog).getByText(/\(1\)/)).toBeInTheDocument()
    expect(dialog).not.toHaveTextContent('sync.done.skipped')
  })

  it('케이스 17 — 로컬은 종료 조작 시점에 지운다. 응답 직후에는 남아 있다', async () => {
    const { dialog, user } = await renderWithHistory()

    await user.click(submitButton(dialog))
    await within(dialog).findByRole('heading', { name: ko['sync.done.title'] })
    // 완료 화면이 뜬 뒤에도 아직 남아 있어야 한다 — 여기서 지우면 그 직전 새로고침에서
    // 사용자가 무슨 일이 있었는지 알 길이 없다.
    expect(storedRaw()).not.toBeNull()

    await user.click(
      within(dialog).getByRole('button', { name: ko['sync.done.submit'] }),
    )

    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(storedRaw()).toBeNull()
  })

  it('케이스 18 — 제출이 실패하면 제안을 유지하고 재시도를 주며 로컬을 보존한다', async () => {
    givenSyncResponds(() =>
      HttpResponse.json({ title: 'boom', status: 500 }, { status: 500 }),
    )
    const { dialog, user } = await renderWithHistory()

    await user.click(submitButton(dialog))

    expect(
      await within(dialog).findByText(ko['sync.error.failed']),
    ).toBeInTheDocument()
    expect(
      within(dialog).getByRole('heading', { name: ko['sync.prompt.title'] }),
    ).toBeInTheDocument()
    expect(submitButton(dialog)).toBeEnabled()
    expect(storedRaw()).not.toBeNull()
  })

  it('케이스 19 — 실패 후 재시도가 성공하면 완료로 가고 제출은 총 2회다', async () => {
    const calls: number[] = []
    server.use(
      http.post('*/v1/users/me/reading-history/sync', () => {
        calls.push(1)
        if (calls.length === 1) {
          return HttpResponse.json(
            { title: 'boom', status: 500 },
            { status: 500 },
          )
        }
        return HttpResponse.json({ items: [], skipped: [] })
      }),
    )
    const { dialog, user } = await renderWithHistory()

    await user.click(submitButton(dialog))
    await within(dialog).findByText(ko['sync.error.failed'])
    await user.click(submitButton(dialog))

    await within(dialog).findByRole('heading', { name: ko['sync.done.title'] })
    expect(calls).toHaveLength(2)
  })

  it('케이스 20 — 400은 안내만 하고 재시도를 주지 않으며 로컬을 보존한다', async () => {
    givenSyncResponds(() =>
      HttpResponse.json(
        { type: 'invalid-request', title: 'Bad Request', status: 400 },
        { status: 400 },
      ),
    )
    const { dialog, user } = await renderWithHistory()

    await user.click(submitButton(dialog))

    expect(
      await within(dialog).findByText(ko['sync.error.unsupported']),
    ).toBeInTheDocument()
    // 같은 스냅샷의 재전송은 결과가 같다 — 버튼을 남기면 같은 실패를 반복할 뿐이다.
    expect(
      within(dialog).queryByRole('button', { name: ko['sync.prompt.submit'] }),
    ).toBeNull()
    expect(storedRaw()).not.toBeNull()
  })

  it('케이스 21 — 닫기 시도는 경고를 세우고, 취소하면 제안으로 돌아온다', async () => {
    const { dialog, user } = await renderWithHistory()
    const before = storedRaw()

    await user.click(
      within(dialog).getByRole('button', { name: ko['common.close'] }),
    )
    expect(
      await within(dialog).findByRole('heading', {
        name: ko['sync.closeWarn.title'],
      }),
    ).toBeInTheDocument()

    await user.click(
      within(dialog).getByRole('button', { name: ko['common.cancel'] }),
    )

    expect(
      await within(dialog).findByRole('heading', {
        name: ko['sync.prompt.title'],
      }),
    ).toBeInTheDocument()
    expect(storedRaw()).toBe(before)
  })

  it('케이스 22 — 거부를 확정하면 저장분을 즉시 폐기하고 닫는다', async () => {
    const { dialog, user } = await renderWithHistory()

    await user.click(
      within(dialog).getByRole('button', { name: ko['common.close'] }),
    )
    await within(dialog).findByRole('heading', {
      name: ko['sync.closeWarn.title'],
    })
    await user.click(
      within(dialog).getByRole('button', { name: ko['common.confirm'] }),
    )

    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(storedRaw()).toBeNull()
    // 제출 없이 끝난 경로다 — 서버로 아무것도 나가지 않는다.
    expect(syncRequests.filter((url) => url.includes('/sync'))).toHaveLength(0)
  })

  it('케이스 23 — 경고를 거치지 않고 지나가는 경로가 없다', async () => {
    const { dialog, user } = await renderWithHistory()

    await user.keyboard('{Escape}')

    // ESC도 닫힘이 아니라 경고로 간다. 여기서 그냥 닫히면 로컬이 남은 채 모달만 사라져
    // 다음 진입에 다시 뜨는 유령이 된다.
    expect(
      await within(dialog).findByRole('heading', {
        name: ko['sync.closeWarn.title'],
      }),
    ).toBeInTheDocument()
    expect(storedRaw()).not.toBeNull()
  })

  it('케이스 24 — 수락 종료·거부 확정·로그아웃 어느 경로로도 키가 남지 않는다', async () => {
    // ① 수락 종료
    const accepted = await renderWithHistory()
    await accepted.user.click(submitButton(accepted.dialog))
    await within(accepted.dialog).findByRole('heading', {
      name: ko['sync.done.title'],
    })
    await accepted.user.click(
      within(accepted.dialog).getByRole('button', {
        name: ko['sync.done.submit'],
      }),
    )
    expect(storedRaw()).toBeNull()

    // ② 거부 확정
    const refused = await renderWithHistory()
    await refused.user.click(
      within(refused.dialog).getByRole('button', { name: ko['common.close'] }),
    )
    await within(refused.dialog).findByRole('heading', {
      name: ko['sync.closeWarn.title'],
    })
    await refused.user.click(
      within(refused.dialog).getByRole('button', {
        name: ko['common.confirm'],
      }),
    )
    expect(storedRaw()).toBeNull()

    // ③ 로그아웃 — 호출 지점은 FDH-28이고 이 모듈은 `clear()`를 제공한다.
    givenLocalHistory()
    expect(storedRaw()).not.toBeNull()
    readingHistoryAdapter.clear()
    expect(storedRaw()).toBeNull()
  })

  it('케이스 27 — 제출이 401이고 세션 복구도 실패하면 모달이 닫히고 로컬은 남는다', async () => {
    givenSyncResponds(() =>
      HttpResponse.json(
        { type: 'unauthenticated', title: 'Unauthorized', status: 401 },
        { status: 401 },
      ),
    )
    const { dialog, user } = await renderWithHistory()
    // 복구 실패를 만든다 — refresh 목이 401을 준다.
    setMockSignedIn(false)

    await user.click(submitButton(dialog))

    // 래퍼가 비로그인으로 확정하면 트리거가 풀린다(로그인 상태 + 로컬 존재의 파생).
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(storedRaw()).not.toBeNull()
  })

  it('케이스 28 — 표면의 문구가 전부 번들 값이다(하드코딩 0)', async () => {
    const { dialog, user } = await renderWithHistory()

    // 제안 — 제목·부제·안내·실행 버튼
    expect(dialog).toHaveTextContent(ko['sync.prompt.title'])
    expect(dialog).toHaveTextContent(ko['sync.prompt.description'])
    // `toHaveTextContent`는 요소 쪽 공백만 정규화한다 — 줄바꿈이 든 기대값도 맞춰서 편다.
    expect(dialog).toHaveTextContent(ko['sync.prompt.note'].replace(/\n/g, ' '))
    expect(submitButton(dialog)).toBeInTheDocument()

    // 경고 — 제목·본문
    await user.click(
      within(dialog).getByRole('button', { name: ko['common.close'] }),
    )
    await within(dialog).findByRole('heading', {
      name: ko['sync.closeWarn.title'],
    })
    expect(dialog).toHaveTextContent(ko['sync.closeWarn.body'])

    // 완료 — 제목·부제·이동 버튼
    await user.click(
      within(dialog).getByRole('button', { name: ko['common.cancel'] }),
    )
    await user.click(submitButton(dialog))
    await within(dialog).findByRole('heading', { name: ko['sync.done.title'] })
    expect(dialog).toHaveTextContent(ko['sync.done.description'])
    expect(
      within(dialog).getByRole('button', { name: ko['sync.done.submit'] }),
    ).toBeInTheDocument()
  })
})
