import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, delay, http } from 'msw'
import type { ComponentProps } from 'react'
import {
  afterEach,
  beforeAll,
  beforeEach,
  describe,
  expect,
  expectTypeOf,
  it,
  vi,
} from 'vitest'
import type { MockInstance } from 'vitest'
import { ProgressDeclareButton } from '@/components/ProgressDeclareButton'
import { i18n } from '@/lib/i18n'
import { readingHistoryAdapter } from '@/lib/reading-history'
import { server } from '@/mocks/server'
import { useAuthStore } from '@/stores/auth-store'

/**
 * SPEC-FDH-7-progress-declaration §4 수용 기준 — 모킹은 네트워크 레벨(MSW)뿐이다.
 *
 * 버튼의 **계약 소유는 SPEC-FDH-121-progress-fe §3**으로 옮겨졌다(문구 키·실패 처리). 대응:
 * 아래 케이스 6이 FDH-121 케이스 25(선언 422 → 일반 오류 표시 + 축 어긋남 관측)이고,
 * 케이스 4가 FDH-121 케이스 5(비로그인 경로 서버 무호출 — NFR-2)다.
 */

function renderButton() {
  const queryClient = new QueryClient({
    defaultOptions: { mutations: { retry: false } },
  })
  return render(
    <QueryClientProvider client={queryClient}>
      <ProgressDeclareButton animeId={42} seasonNumber={2} episodeNumber={5} />
    </QueryClientProvider>,
  )
}

function givenSignedIn() {
  useAuthStore.getState().setAccessToken('test-access-token')
  useAuthStore.getState().resolveSession()
}

function givenAnonymous() {
  useAuthStore.getState().clear()
}

/** PUT 캡처 — 기본 204 응답을 유지하면서 경로·바디만 기록한다. */
function capturePut(status = 204, body: Record<string, unknown> | null = null) {
  const calls: { path: string; body: unknown }[] = []
  server.use(
    http.put('*/v1/users/me/progress/:animeId', async ({ request }) => {
      calls.push({
        path: new URL(request.url).pathname,
        body: await request.json(),
      })
      if (status === 204) return new HttpResponse(null, { status: 204 })
      return HttpResponse.json(
        body ?? { type: 'about:blank', title: 'mock', status },
        { status },
      )
    }),
  )
  return calls
}

let consoleErrorSpy: MockInstance<(...args: unknown[]) => void>

beforeAll(async () => {
  await i18n.changeLanguage('ko')
})

beforeEach(() => {
  consoleErrorSpy = vi.spyOn(console, 'error').mockImplementation(() => {})
})

afterEach(() => {
  consoleErrorSpy.mockRestore()
})

describe('진행도 선언 버튼 (SPEC-FDH-7-progress-declaration §4)', () => {
  it('케이스 1 — 로그인 클릭이면 PUT /v1/users/me/progress/42 1회(튜플 바디)와 완료 안내', async () => {
    givenSignedIn()
    const calls = capturePut()
    const user = userEvent.setup()
    renderButton()

    await user.click(screen.getByRole('button', { name: '여기까지 봤어요!' }))

    expect(
      await screen.findByText('여기까지 봤어요로 저장했어요.'),
    ).toBeInTheDocument()
    expect(calls).toEqual([
      { path: '/v1/users/me/progress/42', body: { season: 2, episode: 5 } },
    ])
  })

  it('케이스 2 — 204와 200(바디 있음) 어느 쪽이 와도 완료 안내 — 바디 비의존', async () => {
    givenSignedIn()
    const user = userEvent.setup()

    capturePut(204)
    const first = renderButton()
    await user.click(screen.getByRole('button', { name: '여기까지 봤어요!' }))
    expect(
      await screen.findByText('여기까지 봤어요로 저장했어요.'),
    ).toBeInTheDocument()
    first.unmount()
    server.resetHandlers()

    capturePut(200, { anything: 'extra' })
    renderButton()
    await user.click(screen.getByRole('button', { name: '여기까지 봤어요!' }))
    expect(
      await screen.findByText('여기까지 봤어요로 저장했어요.'),
    ).toBeInTheDocument()
  })

  it('케이스 3 — 하향 선언도 확인 다이얼로그 없이 그대로 전송한다', async () => {
    givenSignedIn()
    const calls = capturePut()
    const user = userEvent.setup()
    renderButton()

    // 컴포넌트는 비교할 진행도 자체를 모른다(D-31) — (2,5)가 하향이어도 같은 경로다.
    await user.click(screen.getByRole('button', { name: '여기까지 봤어요!' }))

    expect(screen.queryByRole('dialog')).toBeNull()
    expect(
      await screen.findByText('여기까지 봤어요로 저장했어요.'),
    ).toBeInTheDocument()
    expect(calls).toHaveLength(1)
  })

  it('케이스 4 — 비로그인 클릭이면 네트워크 요청 0, 로컬 어댑터 진행도 갱신 1회, 같은 완료 안내', async () => {
    givenAnonymous()
    const calls = capturePut()
    const user = userEvent.setup()
    renderButton()

    await user.click(screen.getByRole('button', { name: '여기까지 봤어요!' }))

    expect(
      await screen.findByText('여기까지 봤어요로 저장했어요.'),
    ).toBeInTheDocument()
    expect(calls).toHaveLength(0)
    expect(readingHistoryAdapter.landing(42)).toEqual({ season: 2, episode: 5 })
  })

  it('FDH-121 케이스 5 — 비로그인 선언 구간의 네트워크 요청이 0건이다 (→NFR-2)', async () => {
    // 오프라인 자립은 **호출 부재**가 요구라 호출자 쪽에서만 관측된다(ARCH §11 — NFR-2가
    // 이 슬라이스 몫인 이유). 특정 엔드포인트가 아니라 구간 전체의 요청 수를 센다.
    const requests: string[] = []
    const record = ({ request }: { request: Request }) => {
      requests.push(request.url)
    }
    server.events.on('request:start', record)
    givenAnonymous()
    const user = userEvent.setup()
    renderButton()

    await user.click(screen.getByRole('button', { name: '여기까지 봤어요!' }))
    await screen.findByText('여기까지 봤어요로 저장했어요.')

    expect(requests).toEqual([])
    expect(readingHistoryAdapter.snapshot()).not.toBeNull()
    server.events.removeListener('request:start', record)
  })

  it('FDH-121 케이스 4 — 로그인 상태에서는 로컬 저장분이 바뀌지 않는다(세션 미확정 동안에도)', async () => {
    // 로컬 쓰기는 비로그인 경로에만 일어난다(ARCH-FDH-121 §6 D-6). 여기가 새면 로그인 사용자의
    // 브라우저에 로컬 이력이 쌓이고, 그러면 동기화 모달이 매 진입마다 다시 뜬다.
    givenSignedIn()
    capturePut()
    const user = userEvent.setup()
    renderButton()

    await user.click(screen.getByRole('button', { name: '여기까지 봤어요!' }))
    await screen.findByText('여기까지 봤어요로 저장했어요.')
    expect(readingHistoryAdapter.snapshot()).toBeNull()

    // 세션 미확정(부팅 refresh 진행 중)도 "비로그인"이 아니다 — 그 구간에도 쓰지 않는다.
    useAuthStore.setState({ accessToken: null, isSessionResolved: false })
    await user.click(screen.getByRole('button', { name: '여기까지 봤어요!' }))
    expect(readingHistoryAdapter.snapshot()).toBeNull()
  })

  it('케이스 5 — 5xx면 오류 안내와 버튼 재활성, 재클릭이 재시도하고 페이지는 무영향', async () => {
    givenSignedIn()
    const calls = capturePut(500)
    const user = userEvent.setup()
    renderButton()

    const button = screen.getByRole('button', { name: '여기까지 봤어요!' })
    await user.click(button)
    expect(
      await screen.findByText('저장하지 못했어요. 잠시 후 다시 눌러 주세요.'),
    ).toBeInTheDocument()
    expect(button).toBeEnabled()

    // 재클릭 = 재시도. 서버가 회복되면 완료 안내로 바뀐다.
    server.resetHandlers()
    const retried = capturePut(204)
    await user.click(button)
    expect(
      await screen.findByText('여기까지 봤어요로 저장했어요.'),
    ).toBeInTheDocument()
    expect(calls).toHaveLength(1)
    expect(retried).toHaveLength(1)
  })

  it('케이스 6 — 422 episode-not-found면 일반 오류 안내와 축 드리프트 관측 이벤트 1회', async () => {
    givenSignedIn()
    capturePut(422, {
      type: 'episode-not-found',
      title: 'episode-not-found',
      status: 422,
      detail: 'mock',
      instance: '/mock',
    })
    const user = userEvent.setup()
    renderButton()

    await user.click(screen.getByRole('button', { name: '여기까지 봤어요!' }))

    expect(
      await screen.findByText('저장하지 못했어요. 잠시 후 다시 눌러 주세요.'),
    ).toBeInTheDocument()
    const driftEvents = consoleErrorSpy.mock.calls.filter(
      (call) => call[0] === '[yris:progress-axis-drift]',
    )
    expect(driftEvents).toEqual([
      ['[yris:progress-axis-drift]', { animeId: 42, season: 2, episode: 5 }],
    ])
  })

  it('케이스 7 — 진행도 조회·표시 요소가 없고 props에도 진행도가 없다(읽기 0)', () => {
    givenSignedIn()
    renderButton()

    // 동작: 렌더 시점 네트워크 0(조회가 있다면 onUnhandledRequest: error가 잡는다) ·
    // 표시 요소 0(안내 문단은 비어 있다).
    expect(
      screen.getByRole('button', { name: '여기까지 봤어요!' }),
    ).toBeEnabled()
    expect(
      screen.getByRole('region', { name: '진행도 선언' }),
    ).toHaveTextContent('여기까지 봤어요!')
    // 정적: props는 회차 좌표 3개뿐 — 진행도가 들어올 통로가 없다.
    expectTypeOf<
      keyof ComponentProps<typeof ProgressDeclareButton>
    >().toEqualTypeOf<'animeId' | 'seasonNumber' | 'episodeNumber'>()
  })

  it('케이스 8 — 진행 중 연타해도 요청은 1회, 로딩 중 비활성', async () => {
    givenSignedIn()
    const calls: unknown[] = []
    server.use(
      http.put('*/v1/users/me/progress/:animeId', async () => {
        calls.push(true)
        await delay(120)
        return new HttpResponse(null, { status: 204 })
      }),
    )
    const user = userEvent.setup()
    renderButton()

    const button = screen.getByRole('button', { name: '여기까지 봤어요!' })
    await user.dblClick(button)

    expect(
      await screen.findByText('여기까지 봤어요로 저장했어요.'),
    ).toBeInTheDocument()
    expect(calls).toHaveLength(1)
  })

  it('케이스 9 — 완료 후 같은 회차를 다시 선언해도 정상 재전송·완료 안내(FE 차단 없음)', async () => {
    givenSignedIn()
    const calls = capturePut()
    const user = userEvent.setup()
    renderButton()

    const button = screen.getByRole('button', { name: '여기까지 봤어요!' })
    await user.click(button)
    expect(
      await screen.findByText('여기까지 봤어요로 저장했어요.'),
    ).toBeInTheDocument()

    await user.click(button)
    expect(
      await screen.findByText('여기까지 봤어요로 저장했어요.'),
    ).toBeInTheDocument()
    expect(calls).toHaveLength(2)
  })
})
