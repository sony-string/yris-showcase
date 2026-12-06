import {
  afterEach,
  beforeAll,
  beforeEach,
  describe,
  expect,
  it,
  vi,
} from 'vitest'
import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import { useAuthStore } from '@/stores/auth-store'
import type * as CowatchLaunch from '@/lib/cowatch-launch'
import ko from '@/locales/ko.json'
import en from '@/locales/en.json'

/**
 * 공개 스위치가 꺼진 배포 — 같이보기 준비중 페이지·메인 배너와 알림 신청 제출 흐름.
 *
 * 스위치를 이 파일에서만 끈다 — 네트워크와 무관한 빌드 상수 모듈이라 목 대상으로 허용된다. 두 주소
 * 상수는 원본을 살린다. 공개 때 이 파일은 준비중 페이지·배너와 함께 걷힌다.
 *
 * **문구 자체는 검증하지 않는다** — 단언은 전부 번들 값(`ko.json`·`en.json`)을 참조한다.
 */

vi.mock('@/lib/cowatch-launch', async (importOriginal) => ({
  ...(await importOriginal<typeof CowatchLaunch>()),
  isCowatchEnabled: () => false,
}))

/** 이 파일이 실제로 내보낸 cowatch 요청 — 스위치가 꺼져 있으면 0이어야 한다. */
const cowatchRequests: Request[] = []

/** 이 파일이 실제로 내보낸 알림 신청 요청 수 — "요청 전 차단"은 화면만 봐서는 확인할 수 없다. */
const signupRequests: Request[] = []

// 테스트 도중 같이보기 라우트로 옮겨 간다 — 그 청크의 첫 로드를 테스트 대기 밖에서 끝낸다.
beforeAll(async () => {
  await preloadCowatchRoutes()
})

beforeEach(() => {
  signupRequests.length = 0
  cowatchRequests.length = 0
  server.events.on('request:start', ({ request }) => {
    if (request.url.includes('/v1/notify-signups')) {
      signupRequests.push(request)
    }
    if (request.url.includes('/v1/visitors/rooms')) {
      cowatchRequests.push(request)
    }
  })
})

afterEach(() => {
  // 이벤트명을 반드시 지정한다 — 인자 없이 부르면 서버의 모든 리스너가 날아간다.
  server.events.removeAllListeners('request:start')
})

function emailInput() {
  return screen.getByRole('textbox', { name: ko['notify.form.emailLabel'] })
}

function submitButton() {
  return screen.getByRole('button', { name: ko['notify.form.submit'] })
}

describe('/cowatch 준비중 페이지', () => {
  it('페이지 진입 시 예고 안내와 알림 신청 CTA가 렌더되고 실기능 표면이 없다', async () => {
    await renderApp({ initialPath: '/cowatch' })

    const page = screen.getByRole('region', {
      name: ko['cowatch.page.title'],
    })
    expect(
      within(page).getByRole('heading', { name: ko['cowatch.page.title'] }),
    ).toBeInTheDocument()
    expect(
      within(page).getByRole('form', { name: ko['notify.form.regionLabel'] }),
    ).toBeInTheDocument()

    // 실기능 미노출(US-4.4): 이 페이지의 인터랙티브 표면은 알림 신청 제출 하나가 전부다 —
    // 방 목록·매칭·참여자 수 같은 표면이 생기면 버튼·링크가 늘어나 여기서 걸린다.
    expect(within(page).getAllByRole('button')).toHaveLength(1)
    expect(within(page).queryAllByRole('link')).toHaveLength(0)
  })

  it('같이보기 준비중 배너는 메인 전용이라 다른 경로에서 노출되지 않는다', async () => {
    await renderApp({ initialPath: '/cowatch' })

    expect(
      screen.queryByRole('region', { name: ko['cowatch.banner.regionLabel'] }),
    ).not.toBeInTheDocument()
  })

  it('유효한 이메일을 제출하면 접수 완료 상태가 표시된다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/cowatch' })

    await user.type(emailInput(), 'fan@example.com')
    await user.click(submitButton())

    // 문면으로 찾는다 — 셸 헤더의 Astryx Button이 빈 `role="status"` live region을 상시
    // 들고 있어 role 단수 조회가 항상 둘을 문다(FDH-105 auth 표면 도착분).
    expect(
      await screen.findByText(ko['notify.form.success']),
    ).toBeInTheDocument()
    expect(signupRequests).toHaveLength(1)
  })

  it('형식 위반 입력은 요청 전에 차단되고 검증 안내가 표시된다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/cowatch' })

    await user.type(emailInput(), 'not-an-email')
    await user.click(submitButton())

    expect(
      await screen.findByText(ko['notify.form.invalidEmail']),
    ).toBeInTheDocument()
    // 요청 전 차단이 계약이다 — 안내만 보고 요청이 나갔으면 검증이 아니라 장식이다.
    expect(signupRequests).toHaveLength(0)
  })

  it('서버 오류 시 error 안내가 표시되고 재제출이 허용된다', async () => {
    const user = userEvent.setup()
    server.use(
      http.post(
        '*/v1/notify-signups',
        () => new HttpResponse(null, { status: 500 }),
      ),
    )
    await renderApp({ initialPath: '/cowatch' })

    await user.type(emailInput(), 'fan@example.com')
    await user.click(submitButton())

    expect(await screen.findByRole('alert')).toHaveTextContent(
      ko['notify.form.error'],
    )

    // 재제출 — 서버가 회복되면(202) 같은 폼에서 다시 제출해 성공에 도달한다.
    server.use(
      http.post(
        '*/v1/notify-signups',
        () => new HttpResponse(null, { status: 202 }),
      ),
    )
    await user.click(submitButton())

    expect(
      await screen.findByText(ko['notify.form.success']),
    ).toBeInTheDocument()
  })

  it('비로그인 상태의 제출은 인증 헤더 없이 나가고 정상 접수된다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/cowatch' })

    await user.type(emailInput(), 'fan@example.com')
    await user.click(submitButton())

    await screen.findByText(ko['notify.form.success'])
    expect(signupRequests).toHaveLength(1)
    // 공개 fetch — auth 래퍼 미경유 계약. 토큰이 실리기 시작하면 여기서 걸린다.
    expect(signupRequests[0]?.headers.get('Authorization')).toBeNull()
  })

  it('영어 표시 언어에서 페이지·CTA 카피가 영어 번들 값으로 렌더된다', async () => {
    await renderApp({ initialPath: '/cowatch', language: 'en' })

    expect(
      screen.getByRole('heading', { name: en['cowatch.page.title'] }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: en['notify.form.submit'] }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('textbox', { name: en['notify.form.emailLabel'] }),
    ).toBeInTheDocument()
  })
})

describe('공개 스위치 꺼짐', () => {
  it('/cowatch는 준비중 페이지 그대로이고 cowatch 요청이 0회다', async () => {
    await renderApp({ initialPath: '/cowatch?visibility=public' })

    expect(
      screen.getByRole('heading', { name: ko['cowatch.page.title'] }),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('heading', { name: ko['cowatch.lobby.title'] }),
    ).not.toBeInTheDocument()
    expect(cowatchRequests).toHaveLength(0)
  })

  it('메인은 준비중 배너 그대로이고 같이보기 블록과 cowatch 요청이 없다', async () => {
    useAuthStore.getState().clear()
    await renderApp({ initialPath: '/' })

    expect(
      await screen.findByRole('region', {
        name: ko['cowatch.banner.regionLabel'],
      }),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('heading', { name: ko['cowatch.spotlight.title'] }),
    ).not.toBeInTheDocument()
    expect(cowatchRequests).toHaveLength(0)
  })
})

/** 같이보기 준비중 배너 — 메인 소속이지만 스위치가 꺼진 배포에서만 보여 이 파일에 둔다. */
function givenAnonymousSession() {
  useAuthStore.getState().clear()
}

function findCurationArea() {
  return screen.findByRole('region', { name: ko['curation.regionLabel'] })
}

describe('같이보기 배너', () => {
  it('메인 진입 시 배너가 큐레이션 위에 고정 노출되고 dismiss 컨트롤이 없다', async () => {
    givenAnonymousSession()
    await renderApp({ initialPath: '/' })

    const banner = await screen.findByRole('region', {
      name: ko['cowatch.banner.regionLabel'],
    })
    const curationArea = await findCurationArea()

    // 세로 배치: 배너가 큐레이션 영역보다 문서 앞이다(헤더 아래·큐레이션 위).
    expect(
      banner.compareDocumentPosition(curationArea) &
        Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy()

    // dismiss 컨트롤 없음 — 배너 안의 버튼은 알림 신청 제출 하나가 전부다(인라인 폼 — 시안 정합).
    const bannerButtons = within(banner).getAllByRole('button')
    expect(bannerButtons).toHaveLength(1)
    expect(bannerButtons[0]).toHaveAccessibleName(ko['notify.form.submit'])
  })

  it('배너 본체를 클릭해도 라우팅 이동이 없다', async () => {
    const user = userEvent.setup()
    givenAnonymousSession()
    const { router } = await renderApp({ initialPath: '/' })

    const banner = await screen.findByRole('region', {
      name: ko['cowatch.banner.regionLabel'],
    })
    await user.click(banner)

    expect(router.state.location.pathname).toBe('/')
  })

  it('메인 본문에 같이보기 실기능 표면이 노출되지 않는다', async () => {
    givenAnonymousSession()
    await renderApp({ initialPath: '/' })

    const curationArea = await findCurationArea()

    // 카드별 같이보기 액션 0건 — 큐레이션 영역의 버튼은 '가이드 보기'와 캐러셀을 넘기는 버튼뿐이어야 한다.
    const allowedNames = [
      ko['curation.card.viewGuide'],
      ko['carousel.scrollLeft'],
      ko['carousel.scrollRight'],
    ]
    const allowedButtons = allowedNames.flatMap((name) =>
      within(curationArea).queryAllByRole('button', { name }),
    )
    expect(allowedButtons).toHaveLength(
      within(curationArea).getAllByRole('button').length,
    )
    expect(
      within(curationArea).getAllByRole('button', {
        name: ko['curation.card.viewGuide'],
      }).length,
    ).toBeGreaterThan(0)
  })

  it('영어 표시 언어에서 배너 카피가 영어 번들 값으로 렌더된다', async () => {
    givenAnonymousSession()
    await renderApp({ initialPath: '/', language: 'en' })

    const banner = await screen.findByRole('region', {
      name: en['cowatch.banner.regionLabel'],
    })
    expect(banner).toHaveTextContent(en['cowatch.banner.title'])
    expect(
      within(banner).getByRole('button', { name: en['notify.form.submit'] }),
    ).toBeInTheDocument()
  })
})
