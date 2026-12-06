import { afterEach, describe, expect, it, vi } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { renderApp } from '@/test/test-utils'
import { useAuthStore } from '@/stores/auth-store'
import ko from '@/locales/ko.json'

/**
 * 가입 동의 모달 — SPEC-FDH-128-fe §4 케이스 1·2·5·6·7·9·10.
 *
 * 가입이 받는 프로필 항목은 **생년월일 하나**로 줄었다(ARCH §6 D-11). 만 14세는 화면이 먼저
 * 막고 서버가 다시 판정한다(§6 D-2) — 두 경로가 같은 밴드로 수렴하는 것이 이 파일의 주제다.
 *
 * OAuth 왕복은 목으로 모사하지 않으므로(§3.8) **콜백 착지 상태**(`?auth=consent_required`)에서
 * 시작한다. 티켓 쿠키는 httpOnly라 FE가 확인할 방법이 없고, 목은 그 존재를 전제한다.
 */

function problem(status: number, type: string, extra: object = {}) {
  return HttpResponse.json(
    { type, title: type, status, detail: 'mock', instance: '/mock', ...extra },
    { status },
  )
}

const signupRequests: { url: string; body: unknown }[] = []

server.events.on('request:start', async ({ request }) => {
  if (!request.url.includes('/auth/signup')) return
  signupRequests.push({
    url: request.url,
    body: await request.clone().json(),
  })
})

afterEach(() => {
  signupRequests.length = 0
  vi.useRealTimers()
})

/**
 * 기준일을 못박는다 — 만 14세 경계는 오늘이 언제냐에 따라 답이 갈린다(§4 계층 표기).
 * `Date`만 가짜로 돌려 `userEvent`의 타이머는 실물로 남긴다.
 */
function givenToday(iso: string) {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(new Date(`${iso}T03:00:00Z`))
}

/** 체크박스의 접근 가능 이름에는 Astryx가 붙이는 필수 표시가 따라붙는다 — 앞부분으로 찾는다. */
function consentCheckbox(labelPrefix: string) {
  return screen.getByRole('checkbox', {
    name: (accessibleName) => accessibleName.startsWith(labelPrefix),
  })
}

function submitButton() {
  return screen.getByRole('button', { name: ko['auth.consent.submit'] })
}

function birthDateInput() {
  return screen.getByLabelText(/^생년월일/)
}

/** 생년월일은 유일한 필수 입력이라 대부분의 케이스가 이 한 줄을 공유한다. */
async function fillBirthDate(
  user: ReturnType<typeof userEvent.setup>,
  value = '2001-04-16',
) {
  await user.type(birthDateInput(), value)
}

async function checkBothConsents(user: ReturnType<typeof userEvent.setup>) {
  await user.click(consentCheckbox(ko['auth.consent.item.privacy']))
  await user.click(consentCheckbox(ko['auth.consent.item.terms']))
}

describe('가입 동의 모달', () => {
  it('동의가 필요한 상태로 착지하면 동의 2건과 생년월일과 안내 2줄만 그린다', async () => {
    await renderApp({ initialPath: '/?auth=consent_required' })

    await screen.findByRole('dialog')
    expect(consentCheckbox(ko['auth.consent.item.privacy'])).toBeVisible()
    expect(consentCheckbox(ko['auth.consent.item.terms'])).toBeVisible()
    expect(birthDateInput()).toBeVisible()
    expect(screen.getByText(ko['auth.consent.birthDateNote'])).toBeVisible()
    expect(screen.getByText(ko['auth.consent.laterNote'])).toBeVisible()

    // 나머지 수집 항목은 퍼널이 받는다(ARCH §6 D-11) — 동의 화면에 입력칸 자체가 없다.
    expect(screen.queryByLabelText(/^닉네임/)).not.toBeInTheDocument()
    expect(screen.queryByLabelText(/^성별/)).not.toBeInTheDocument()
    expect(screen.queryByLabelText(/^국가/)).not.toBeInTheDocument()
    expect(screen.queryByLabelText(/^언어/)).not.toBeInTheDocument()
  })

  it('동의 2건과 생년월일 중 하나라도 비면 제출 버튼이 비활성이고 요청이 나가지 않는다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/?auth=consent_required' })
    await screen.findByRole('dialog')
    await fillBirthDate(user)

    expect(submitButton()).toBeDisabled()

    await user.click(consentCheckbox(ko['auth.consent.item.privacy']))
    expect(submitButton()).toBeDisabled()

    await user.click(consentCheckbox(ko['auth.consent.item.terms']))
    await waitFor(() => expect(submitButton()).toBeEnabled())
    expect(signupRequests).toHaveLength(0)
  })

  it('생년월일을 입력하지 않으면 제출 버튼이 비활성이고 요청이 나가지 않는다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/?auth=consent_required' })
    await screen.findByRole('dialog')

    await checkBothConsents(user)

    expect(submitButton()).toBeDisabled()
    expect(signupRequests).toHaveLength(0)
  })

  it('가입 본문은 동의 2건과 생년월일 하나로만 이루어진다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/?auth=consent_required' })
    await screen.findByRole('dialog')

    await fillBirthDate(user)
    await checkBothConsents(user)
    await waitFor(() => expect(submitButton()).toBeEnabled())
    await user.click(submitButton())

    await waitFor(() => expect(signupRequests).toHaveLength(1))
    expect(signupRequests[0]?.body).toStrictEqual({
      consents: [
        { policySlug: 'privacy-policy', version: 3 },
        { policySlug: 'terms', version: 2 },
      ],
      // 닉네임·성별·국가·표시 언어는 가입 트랜잭션이 채운다(ARCH §6 D-11 · SD-26).
      profile: { birthDate: '2001-04-16' },
    })
    // ① 제출 → ② 부팅 refresh → ③ 상태 전환(§5 제출 시퀀스).
    await waitFor(() => {
      expect(useAuthStore.getState().accessToken).toBe('mock-access-token')
    })
  })

  it('표시 언어가 영어여도 제출 본문에 표시 언어 필드가 실리지 않는다', async () => {
    const user = userEvent.setup()
    await renderApp({
      initialPath: '/?auth=consent_required',
      language: 'en',
    })
    await screen.findByRole('dialog')

    await user.type(screen.getByLabelText(/^Date of birth/), '2001-04-16')
    await user.click(
      screen.getByRole('checkbox', {
        name: (name) => name.startsWith('[Required] Agree to the Privacy'),
      }),
    )
    await user.click(
      screen.getByRole('checkbox', {
        name: (name) => name.startsWith('[Required] Agree to the Terms'),
      }),
    )
    await user.click(
      await screen.findByRole('button', { name: 'Agree and sign up' }),
    )

    await waitFor(() => expect(signupRequests).toHaveLength(1))
    // 동의 이력에 표시 언어를 기록하지 않는다(ARCH §4 ⑦) — 봉투에 `lang`이 없어야 한다.
    expect(signupRequests[0]?.body).not.toHaveProperty('lang')
  })

  it('모달을 닫으면 요청 없이 비로그인으로 남고 URL param만 정리된다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({
      initialPath: '/?auth=consent_required',
    })
    await screen.findByRole('dialog')

    await user.click(screen.getByRole('button', { name: ko['common.close'] }))

    await waitFor(() => {
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    })
    expect(signupRequests).toHaveLength(0)
    expect(useAuthStore.getState().accessToken).toBeNull()
    expect(router.state.location.searchStr).toBe('')
  })

  it('새로고침해도 같은 모달이 복원되고 체크 상태만 초기화된다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/?auth=consent_required' })
    await screen.findByRole('dialog')
    await user.click(consentCheckbox(ko['auth.consent.item.privacy']))
    expect(consentCheckbox(ko['auth.consent.item.privacy'])).toBeChecked()

    // 새로고침 = 같은 URL로 앱을 다시 띄우는 것. param이 남아 있으므로 모달이 되살아난다.
    await renderApp({ initialPath: '/?auth=consent_required' })

    await screen.findAllByRole('dialog')
    expect(
      screen.getAllByRole('checkbox', {
        name: (name) => name.startsWith(ko['auth.consent.item.privacy']),
      }),
    ).not.toHaveLength(0)
  })
})

describe('만 14세 사전 검사', () => {
  it('만 14세 미만으로 제출하면 요청 없이 미달 밴드를 보이고 입력값을 유지한다', async () => {
    givenToday('2026-09-17')
    const user = userEvent.setup()
    await renderApp({ initialPath: '/?auth=consent_required' })
    await screen.findByRole('dialog')

    await fillBirthDate(user, '2015-04-16')
    await checkBothConsents(user)
    await user.click(submitButton())

    expect(await screen.findByText(ko['auth.error.underage'])).toBeVisible()
    // 요청이 한 건도 나가지 않는다(FR-4) — 계정이 만들어질 기회 자체가 없다.
    expect(signupRequests).toHaveLength(0)
    expect(birthDateInput()).not.toHaveValue('')
    expect(consentCheckbox(ko['auth.consent.item.privacy'])).toBeChecked()
  })

  it('미달로 막힌 뒤 생년월일을 고치면 밴드가 사라지고 다시 제출할 수 있다', async () => {
    givenToday('2026-09-17')
    const user = userEvent.setup()
    await renderApp({ initialPath: '/?auth=consent_required' })
    await screen.findByRole('dialog')

    await fillBirthDate(user, '2015-04-16')
    await checkBothConsents(user)
    await user.click(submitButton())
    await screen.findByText(ko['auth.error.underage'])

    // 입력 텍스트를 지우는 것으로는 부족하다 — 컴포넌트가 값 해제를 알리는 경로는 지우기 버튼이다.
    await user.click(
      screen.getByRole('button', {
        name: (accessibleName) => accessibleName.includes('생년월일'),
      }),
    )
    await fillBirthDate(user, '2001-04-16')

    await waitFor(() => {
      expect(
        screen.queryByText(ko['auth.error.underage']),
      ).not.toBeInTheDocument()
    })
    await user.click(submitButton())

    await waitFor(() => expect(signupRequests).toHaveLength(1))
  })

  it('서버가 만 14세 미만으로 거절하면 화면 판정과 같은 밴드를 보인다', async () => {
    // 화면 판정을 통과한 값이라야 서버 경로가 실재한다 — 기준일을 미래로 옮겨 통과시킨다.
    givenToday('2026-09-17')
    const user = userEvent.setup()
    server.use(http.post('*/auth/signup', () => problem(422, 'underage')))
    await renderApp({ initialPath: '/?auth=consent_required' })
    await screen.findByRole('dialog')

    await fillBirthDate(user)
    await checkBothConsents(user)
    await user.click(submitButton())

    expect(await screen.findByText(ko['auth.error.underage'])).toBeVisible()
    expect(signupRequests).toHaveLength(1)
    expect(birthDateInput()).not.toHaveValue('')
    expect(useAuthStore.getState().accessToken).toBeNull()
  })
})

describe('가입 제출 오류', () => {
  it('동의 미충족 응답을 받으면 모달을 유지한 채 체크를 초기화하고 안내를 띄운다', async () => {
    const user = userEvent.setup()
    server.use(
      http.post('*/auth/signup', () =>
        problem(422, 'consent-incomplete', {
          pendingPolicies: [{ slug: 'terms', latestVersion: 2 }],
        }),
      ),
    )
    await renderApp({ initialPath: '/?auth=consent_required' })
    await screen.findByRole('dialog')

    await fillBirthDate(user)
    await checkBothConsents(user)
    await user.click(submitButton())

    expect(
      await screen.findByText(ko['auth.error.consentIncomplete']),
    ).toBeVisible()
    // 서버가 알려 준 미달 항목만 남고 체크는 초기화된다.
    await waitFor(() => {
      expect(consentCheckbox(ko['auth.consent.item.terms'])).not.toBeChecked()
    })
    expect(useAuthStore.getState().accessToken).toBeNull()
  })

  it('이미 가입된 계정이면 로그인 모달로 되돌리고 재로그인을 유도한다', async () => {
    const user = userEvent.setup()
    server.use(
      http.post('*/auth/signup', () => problem(409, 'already-registered')),
    )
    await renderApp({ initialPath: '/?auth=consent_required' })
    await screen.findByRole('dialog')

    await fillBirthDate(user)
    await checkBothConsents(user)
    await user.click(submitButton())

    expect(
      await screen.findByText(ko['auth.error.alreadyRegistered']),
    ).toBeVisible()
    // 티켓이 죽은 상태라 모달 안에서 회복되지 않는다 — OAuth를 다시 태운다.
    expect(
      screen.getByRole('button', { name: ko['auth.login.google'] }),
    ).toBeVisible()
  })

  it('티켓이 무효면 만료 안내와 함께 로그인 모달로 되돌린다', async () => {
    const user = userEvent.setup()
    server.use(
      http.post('*/auth/signup', () =>
        problem(401, 'onboarding-ticket-invalid'),
      ),
    )
    await renderApp({ initialPath: '/?auth=consent_required' })
    await screen.findByRole('dialog')

    await fillBirthDate(user)
    await checkBothConsents(user)
    await user.click(submitButton())

    expect(
      await screen.findByText(ko['auth.error.ticketInvalid']),
    ).toBeVisible()
    expect(
      screen.getByRole('button', { name: ko['auth.login.google'] }),
    ).toBeVisible()
  })

  it('티켓 없이 직접 진입해 제출하면 티켓 무효와 같은 표현으로 끝난다', async () => {
    const user = userEvent.setup()
    // 주소창에 param만 찍어 넣은 경우 — FE는 티켓 존재를 확인할 방법이 없다(httpOnly).
    server.use(
      http.post('*/auth/signup', () =>
        problem(401, 'onboarding-ticket-invalid'),
      ),
    )
    await renderApp({ initialPath: '/?auth=consent_required' })
    await screen.findByRole('dialog')

    await fillBirthDate(user)
    await checkBothConsents(user)
    await user.click(submitButton())

    expect(
      await screen.findByText(ko['auth.error.ticketInvalid']),
    ).toBeVisible()
  })

  it('5xx·네트워크 실패는 일시 오류 문구로 알리고 화면 상태를 바꾸지 않는다', async () => {
    const user = userEvent.setup()
    server.use(
      http.post('*/auth/signup', () => new HttpResponse(null, { status: 500 })),
    )
    await renderApp({ initialPath: '/?auth=consent_required' })
    await screen.findByRole('dialog')

    await fillBirthDate(user)
    await checkBothConsents(user)
    await user.click(submitButton())

    expect(await screen.findByText(ko['common.error.temporary'])).toBeVisible()
    // 동의 상태·로그인 상태 어느 쪽도 바뀌지 않는다.
    expect(consentCheckbox(ko['auth.consent.item.privacy'])).toBeChecked()
    expect(useAuthStore.getState().accessToken).toBeNull()
  })
})

describe('가입 직후 재발급 경합', () => {
  // SPEC-FDH-234-web-refresh §4 케이스 15 — 가입 204 직후의 재발급이 확장과 겹친 경우다.
  it('#15 가입 직후 경합 — 가입 204 뒤 refresh가 401 → 200이면 모달이 닫히고 로그인 상태가 되며 일시 오류 문구가 없다', async () => {
    const user = userEvent.setup()
    let refreshCalls = 0
    server.use(
      http.post('*/auth/refresh', () => {
        refreshCalls += 1
        return refreshCalls === 1
          ? problem(401, 'refresh-rejected')
          : HttpResponse.json({ accessToken: 'mock-access-token' })
      }),
    )
    await renderApp({ initialPath: '/?auth=consent_required' })
    await screen.findByRole('dialog')

    await fillBirthDate(user)
    await checkBothConsents(user)
    await waitFor(() => expect(submitButton()).toBeEnabled())
    await user.click(submitButton())

    // 동의 모달이 내려가고 가입 퍼널 인트로로 이어진다 — `renewed` 경로다.
    expect(
      await screen.findByRole('heading', { name: ko['funnel.intro.title'] }),
    ).toBeVisible()
    expect(
      screen.queryByRole('button', { name: ko['auth.consent.submit'] }),
    ).not.toBeInTheDocument()
    expect(useAuthStore.getState().accessToken).toBe('mock-access-token')
    expect(
      screen.queryByText(ko['common.error.temporary']),
    ).not.toBeInTheDocument()
    // 부팅 refresh는 auth param 착지라 돌지 않는다 — 가입 뒤 재발급 2건뿐이다.
    expect(refreshCalls).toBe(2)
  })
})
