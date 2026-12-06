import { afterEach, describe, expect, it } from 'vitest'
import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import { renderApp } from '@/test/test-utils'

/**
 * 로그인 화면과 실패 문구 (SPEC-FDH-133-auth-fe §4 케이스 1~11).
 *
 * 문구의 유일한 기준은 `type` 슬러그다 — HTTP 상태와 `detail`은 보지 않는다.
 */

const VALID_ID = 'admin-example'
const VALID_PASSWORD = 'yris-admin'

const CREDENTIALS_MESSAGE = '아이디 또는 비밀번호가 올바르지 않습니다'
const VALIDATION_MESSAGE = '입력값을 확인해 주세요'
const FALLBACK_MESSAGE = '로그인에 실패했습니다. 잠시 후 다시 시도해 주세요'

function recordRequests() {
  const urlList: string[] = []
  server.events.on('request:start', ({ request }) => {
    urlList.push(request.url)
  })
  return urlList
}

async function submitLogin(id: string, password: string) {
  const user = userEvent.setup()
  if (id !== '') await user.type(screen.getByLabelText('아이디'), id)
  if (password !== '')
    await user.type(screen.getByLabelText('비밀번호'), password)
  await user.click(screen.getByRole('button', { name: '로그인' }))
  return user
}

afterEach(() => {
  server.events.removeAllListeners()
})

describe('로그인 화면', () => {
  it('/login 으로 진입하면 아이디·비밀번호 폼만 렌더되고 사이드바가 없다', async () => {
    await renderApp({ initialPath: '/login' })

    expect(screen.getByLabelText('아이디')).toBeInTheDocument()
    expect(screen.getByLabelText('비밀번호')).toBeInTheDocument()
    expect(
      screen.queryByRole('navigation', { name: '어드민 전역 메뉴' }),
    ).not.toBeInTheDocument()
  })

  it('시안이 정한 머리말·플레이스홀더·각주를 그대로 렌더한다', async () => {
    await renderApp({ initialPath: '/login' })

    expect(screen.getByText('ADMIN CONSOLE')).toBeInTheDocument()
    expect(
      screen.getByRole('heading', { level: 1, name: '어드민 로그인' }),
    ).toBeInTheDocument()
    expect(
      screen.getByText('등록된 운영 계정만 들어올 수 있습니다.'),
    ).toBeInTheDocument()
    expect(screen.getByLabelText('아이디')).toHaveAttribute(
      'placeholder',
      '아이디를 입력하세요',
    )
    expect(screen.getByLabelText('비밀번호')).toHaveAttribute(
      'placeholder',
      '비밀번호를 입력하세요',
    )
    expect(
      screen.getByText(
        '가입·비밀번호 재설정 경로는 없습니다. 계정 문의는 운영 담당자에게.',
      ),
    ).toBeInTheDocument()
  })

  it('올바른 값으로 제출하면 셸 루트로 이동하고 사이드바에 계정 ID가 보인다', async () => {
    const { router } = await renderApp({ initialPath: '/login' })

    await submitLogin(VALID_ID, VALID_PASSWORD)

    expect(await screen.findByText(VALID_ID)).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/anime')
  })

  it('요청이 나가 있는 동안에는 버튼이 확인 중 문구로 바뀌고 입력이 잠긴다', async () => {
    let openGate: () => void = () => {}
    const gate = new Promise<void>((resolve) => {
      openGate = resolve
    })
    server.use(
      http.post('*/auth/login', async () => {
        await gate
        return HttpResponse.json({
          accountId: VALID_ID,
          expiresAt: new Date(Date.now() + 86_400_000).toISOString(),
        })
      }),
    )
    await renderApp({ initialPath: '/login' })

    await submitLogin(VALID_ID, VALID_PASSWORD)

    // 시안 `133.1C` — 라벨이 바뀌고 필드가 잠긴다.
    expect(
      await screen.findByRole('button', { name: '확인 중…' }),
    ).toBeInTheDocument()
    expect(screen.getByLabelText('아이디')).toBeDisabled()

    openGate()
    expect(await screen.findByText(VALID_ID)).toBeInTheDocument()
  })

  it('아이디를 비운 채 제출하면 안내 문구가 뜨고 서버 요청이 나가지 않는다', async () => {
    await renderApp({ initialPath: '/login' })
    const urlList = recordRequests()

    await submitLogin('', VALID_PASSWORD)

    expect(screen.getByText('아이디를 입력해 주세요.')).toBeInTheDocument()
    expect(urlList).toStrictEqual([])
  })

  it('비밀번호를 비운 채 제출하면 안내 문구가 뜨고 서버 요청이 나가지 않는다', async () => {
    await renderApp({ initialPath: '/login' })
    const urlList = recordRequests()

    await submitLogin(VALID_ID, '')

    expect(screen.getByText('비밀번호를 입력해 주세요.')).toBeInTheDocument()
    expect(urlList).toStrictEqual([])
  })

  it('공백만 입력한 아이디로 제출하면 안내 문구가 뜨고 서버 요청이 나가지 않는다', async () => {
    await renderApp({ initialPath: '/login' })
    const urlList = recordRequests()

    await submitLogin('   ', VALID_PASSWORD)

    expect(screen.getByText('아이디를 입력해 주세요.')).toBeInTheDocument()
    expect(urlList).toStrictEqual([])
  })

  it('안내가 표시된 뒤 값을 채워 다시 제출하면 버튼이 살아 있어 요청이 나간다', async () => {
    const { router } = await renderApp({ initialPath: '/login' })

    const user = await submitLogin('', VALID_PASSWORD)
    expect(screen.getByText('아이디를 입력해 주세요.')).toBeInTheDocument()

    await user.type(screen.getByLabelText('아이디'), VALID_ID)
    expect(screen.getByRole('button', { name: '로그인' })).toBeEnabled()
    await user.click(screen.getByRole('button', { name: '로그인' }))

    expect(await screen.findByText(VALID_ID)).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/anime')
  })

  it('401 invalid-credentials 를 받으면 자격증명 문구 한 줄을 표시하고 로그인 화면에 머무른다', async () => {
    const { router } = await renderApp({ initialPath: '/login' })

    await submitLogin(VALID_ID, 'wrong-password')

    expect(await screen.findByText(CREDENTIALS_MESSAGE)).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/login')
  })

  it('400 invalid-request 를 받으면 입력값 확인 문구를 표시한다', async () => {
    server.use(
      http.post('*/auth/login', () =>
        HttpResponse.json(
          { type: 'invalid-request', status: 400, detail: 'blank id' },
          { status: 400 },
        ),
      ),
    )
    await renderApp({ initialPath: '/login' })

    await submitLogin(VALID_ID, VALID_PASSWORD)

    expect(await screen.findByText(VALIDATION_MESSAGE)).toBeInTheDocument()
  })

  it('슬러그를 얻을 수 없는 5xx 를 받으면 고정 폴백 문구를 표시한다', async () => {
    server.use(
      http.post('*/auth/login', () => new HttpResponse(null, { status: 500 })),
    )
    await renderApp({ initialPath: '/login' })

    await submitLogin(VALID_ID, VALID_PASSWORD)

    expect(await screen.findByText(FALLBACK_MESSAGE)).toBeInTheDocument()
  })

  it('네트워크가 끊겨 응답 자체가 없으면 고정 폴백 문구를 표시한다', async () => {
    server.use(http.post('*/auth/login', () => HttpResponse.error()))
    await renderApp({ initialPath: '/login' })

    await submitLogin(VALID_ID, VALID_PASSWORD)

    expect(await screen.findByText(FALLBACK_MESSAGE)).toBeInTheDocument()
  })

  it('영문 detail 이 실린 401 을 받아도 그 영문을 화면에 그리지 않는다', async () => {
    const diagnosticDetail = 'invalid id or password'
    server.use(
      http.post('*/auth/login', () =>
        HttpResponse.json(
          {
            type: 'invalid-credentials',
            status: 401,
            detail: diagnosticDetail,
          },
          { status: 401 },
        ),
      ),
    )
    await renderApp({ initialPath: '/login' })

    await submitLogin(VALID_ID, VALID_PASSWORD)

    expect(await screen.findByText(CREDENTIALS_MESSAGE)).toBeInTheDocument()
    expect(screen.queryByText(diagnosticDetail)).not.toBeInTheDocument()
  })

  it('매핑에 없는 슬러그를 받으면 폴백 문구로 떨어지고 화면이 깨지지 않는다', async () => {
    server.use(
      http.post('*/auth/login', () =>
        HttpResponse.json(
          { type: 'account-locked', status: 423, detail: 'locked' },
          { status: 423 },
        ),
      ),
    )
    const { router } = await renderApp({ initialPath: '/login' })

    await submitLogin(VALID_ID, VALID_PASSWORD)

    expect(await screen.findByText(FALLBACK_MESSAGE)).toBeInTheDocument()
    expect(screen.getByLabelText('아이디')).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/login')
  })
})
