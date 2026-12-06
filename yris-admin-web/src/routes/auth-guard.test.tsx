import { afterEach, describe, expect, it } from 'vitest'
import { act, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import { createMockSession } from '@/mocks/handlers'
import { renderApp, TEST_ACCOUNT_ID } from '@/test/test-utils'

/**
 * root 라우트 가드 (SPEC-FDH-133-auth-fe §4 케이스 12~21·40).
 *
 * 화이트리스트가 `/login` 하나뿐이라 나머지 전 경로가 보호 대상이다 — 후속 스토리는 라우트
 * 파일만 더하면 자동으로 보호된다.
 */

function session() {
  return createMockSession(TEST_ACCOUNT_ID)
}

/** 목 계정으로 로그인 폼을 채워 제출한다 — 복귀 경로 검증 케이스가 공유한다. */
async function signIn() {
  const user = userEvent.setup()
  await user.type(screen.getByLabelText('아이디'), TEST_ACCOUNT_ID)
  await user.type(screen.getByLabelText('비밀번호'), 'yris-admin')
  await user.click(screen.getByRole('button', { name: '로그인' }))
}

function recordSessionRequests() {
  const urlList: string[] = []
  server.events.on('request:start', ({ request }) => {
    if (new URL(request.url).pathname === '/auth/session') {
      urlList.push(request.url)
    }
  })
  return urlList
}

afterEach(() => {
  server.events.removeAllListeners()
})

describe('root 라우트 가드', () => {
  it('세션 없이 보호 경로로 진입하면 로그인 화면이 뜨고 어드민 내용이 한 프레임도 그려지지 않는다', async () => {
    const { router } = await renderApp({ initialPath: '/anime' })

    expect(router.state.location.pathname).toBe('/login')
    expect(screen.getByLabelText('아이디')).toBeInTheDocument()
    expect(
      screen.queryByRole('heading', { level: 1, name: '작품 대시보드' }),
    ).not.toBeInTheDocument()
    expect(
      screen.queryByRole('navigation', { name: '어드민 전역 메뉴' }),
    ).not.toBeInTheDocument()
  })

  it('세션 조회가 끝나기 전에는 보호 페이지가 렌더되지 않는다', async () => {
    let openGate: () => void = () => {}
    const gate = new Promise<void>((resolve) => {
      openGate = resolve
    })
    server.use(
      http.get('*/auth/session', async () => {
        await gate
        return HttpResponse.json(session())
      }),
    )

    const rendering = renderApp({ initialPath: '/anime', session: session() })

    // 가드가 조회를 await 하므로 렌더 자체가 아직 일어나지 않았다.
    expect(document.body).toBeEmptyDOMElement()

    openGate()
    await rendering

    expect(
      await screen.findByRole('heading', { level: 1, name: '작품 대시보드' }),
    ).toBeInTheDocument()
  })

  it('세션 없이 진입한 원래 경로가 search param 으로 보존되고 로그인 성공 뒤 그리로 돌아간다', async () => {
    const { router } = await renderApp({ initialPath: '/curation' })

    expect(router.state.location.pathname).toBe('/login')
    // TanStack이 파싱한 search는 프로토타입 없는 객체라 `toStrictEqual`이 성립하지 않는다.
    expect(router.state.location.search).toMatchObject({
      redirect: '/curation',
    })

    await signIn()

    expect(
      await screen.findByRole('heading', {
        level: 1,
        name: '메인화면 큐레이션 설정',
      }),
    ).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/curation')
  })

  it('복귀 경로가 외부 절대 URL 이면 그리로 가지 않고 셸 루트로 보낸다', async () => {
    const { router } = await renderApp({
      initialPath: '/login?redirect=https://evil.example/steal',
      session: session(),
    })

    await signIn()

    expect(await screen.findByText(TEST_ACCOUNT_ID)).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/anime')
  })

  it('복귀 경로가 프로토콜 상대 URL 이면 그리로 가지 않고 셸 루트로 보낸다', async () => {
    const { router } = await renderApp({
      initialPath: '/login?redirect=//evil.example/steal',
      session: session(),
    })

    await signIn()

    expect(await screen.findByText(TEST_ACCOUNT_ID)).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/anime')
  })

  it('복귀 경로가 없으면 셸 루트로 보낸다', async () => {
    const { router } = await renderApp({
      initialPath: '/login',
      session: session(),
    })

    await signIn()

    expect(await screen.findByText(TEST_ACCOUNT_ID)).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/anime')
  })

  it('화이트리스트 밖 임의 경로도 세션이 없으면 로그인 화면으로 보낸다', async () => {
    const { router } = await renderApp({ initialPath: '/nope' })

    expect(router.state.location.pathname).toBe('/login')
    expect(
      screen.queryByRole('heading', {
        level: 1,
        name: '페이지를 찾을 수 없습니다',
      }),
    ).not.toBeInTheDocument()
  })

  it('유효한 세션으로 로그인 경로에 오면 폼 대신 셸 루트로 되돌린다', async () => {
    const { router } = await renderApp({
      initialPath: '/anime',
      session: session(),
    })

    await act(async () => {
      await router.navigate({ to: '/login' })
    })

    expect(router.state.location.pathname).toBe('/anime')
    expect(screen.queryByLabelText('아이디')).not.toBeInTheDocument()
  })

  it('쿠키만 남고 캐시가 빈 상태에서 라우터를 새로 만들어 렌더해도 로그인이 유지된다', async () => {
    const { router } = await renderApp({
      initialPath: '/anime/manage',
      session: createMockSession(TEST_ACCOUNT_ID),
    })

    expect(router.state.location.pathname).toBe('/anime/manage')
    expect(screen.getByText(TEST_ACCOUNT_ID)).toBeInTheDocument()
    // 남은 시간이 이어진다 — 정확한 값의 검증은 훅 유닛 테스트 몫이다.
    expect(screen.getByText(/^세션 .+ 남음$/)).toBeInTheDocument()
  })

  it('세션 조회가 401 이면 재시도 없이 요청 한 번으로 끝내고 곧바로 로그인 화면으로 보낸다', async () => {
    const urlList = recordSessionRequests()

    const { router } = await renderApp({ initialPath: '/anime' })

    expect(urlList).toHaveLength(1)
    expect(router.state.location.pathname).toBe('/login')
  })
})
