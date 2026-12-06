import { afterEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { readingHistoryAdapter } from '@/lib/reading-history'
import { renderApp } from '@/test/test-utils'
import { useAuthStore } from '@/stores/auth-store'
import {
  resetSignupFunnelStore,
  useSignupFunnelStore,
  type SignupFunnelStage,
} from '@/stores/signup-funnel-store'
import ko from '@/locales/ko.json'

/**
 * 가입 퍼널 여정 — SPEC-FDH-128-fe §4 케이스 8·12·17·21·25~30·32~37.
 *
 * 저장 본문과 모달 순서가 주제다. 퍼널은 전용 라우트가 없어(SD-8) 셸째로 띄우고, 헤더가 같은
 * 쿼리(`['users','me']`)를 공유하므로 저장 뒤 헤더 갱신까지 한 화면에서 관측된다(ARCH §3).
 */

const DEFAULT_LOCALE = 'en-US'

const profileRequests: { method: string; body: unknown }[] = []

server.events.on('request:start', async ({ request }) => {
  if (!request.url.includes('/v1/users/me/profile')) return
  profileRequests.push({
    method: request.method,
    body: request.method === 'PUT' ? await request.clone().json() : undefined,
  })
})

afterEach(() => {
  profileRequests.length = 0
  givenBrowserLocale(DEFAULT_LOCALE)
})

function givenBrowserLocale(value: string) {
  Object.defineProperty(window.navigator, 'language', {
    value,
    configurable: true,
  })
}

/** 단계는 액션으로만 옮긴다 — 임의 상태를 꽂으면 전이 규칙을 건너뛴 화면을 보게 된다. */
function givenStage(stage: SignupFunnelStage) {
  const store = useSignupFunnelStore.getState()
  store.openIntro()
  if (stage === 'intro') return
  store.start()
  if (stage === 'gender') return
  store.selectGender('FEMALE')
  store.next()
}

async function renderFunnelApp(stage: SignupFunnelStage) {
  givenBrowserLocale('ko-KR')
  setMockSignedIn(true)
  useAuthStore.getState().setAccessToken('test-access-token')
  givenStage(stage)
  const rendered = await renderApp({ initialPath: '/' })
  const user = userEvent.setup()
  const dialog = await screen.findByRole('dialog')
  return { ...rendered, user, dialog }
}

function doneButton() {
  return screen.getByRole('button', { name: ko['funnel.nickname.submit'] })
}

function putBodies() {
  return profileRequests
    .filter((request) => request.method === 'PUT')
    .map((request) => request.body)
}

/** 데이터 영역에 들어간 그 이름의 이벤트 인자들 — 순서대로. */
function eventsNamed(name: string): Record<string, unknown>[] {
  return (window.dataLayer ?? []).flatMap((entry) =>
    typeof entry === 'object' &&
    entry !== null &&
    'event' in entry &&
    entry.event === name &&
    'event_params' in entry
      ? [entry.event_params as Record<string, unknown>]
      : [],
  )
}

/** 2/2는 현재 이름이 도착해야 제출할 수 있다(ARCH §6 D-12) — 그전에 누르면 아무 일도 안 난다. */
async function waitForNameReady() {
  await waitFor(() => expect(doneButton()).toBeEnabled())
}

describe('가입 퍼널 진입', () => {
  it('퍼널을 닫으면 body 스크롤 잠금이 남지 않는다 — 동의 모달과 잠금이 겹치지 않는다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/?auth=consent_required' })
    await screen.findByRole('dialog')

    await user.type(screen.getByLabelText(/^생년월일/), '2001-04-16')
    await user.click(
      screen.getByRole('checkbox', {
        name: (name) => name.startsWith(ko['auth.consent.item.privacy']),
      }),
    )
    await user.click(
      screen.getByRole('checkbox', {
        name: (name) => name.startsWith(ko['auth.consent.item.terms']),
      }),
    )
    await user.click(
      screen.getByRole('button', { name: ko['auth.consent.submit'] }),
    )
    await screen.findByRole('heading', { name: ko['funnel.intro.title'] })

    await user.click(
      screen.getByRole('button', { name: ko['funnel.intro.later'] }),
    )

    await waitFor(() => {
      expect(screen.queryByRole('dialog')).toBeNull()
    })
    expect(document.body.style.position).toBe('')
    expect(document.body.style.overflow).toBe('')
  })

  it('가입이 확정되면 모달을 닫지 않고 인트로로 이어지며 auth param만 사라진다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({
      initialPath: '/?auth=consent_required',
    })
    await screen.findByRole('dialog')

    await user.type(screen.getByLabelText(/^생년월일/), '2001-04-16')
    await user.click(
      screen.getByRole('checkbox', {
        name: (name) => name.startsWith(ko['auth.consent.item.privacy']),
      }),
    )
    await user.click(
      screen.getByRole('checkbox', {
        name: (name) => name.startsWith(ko['auth.consent.item.terms']),
      }),
    )
    await user.click(
      screen.getByRole('button', { name: ko['auth.consent.submit'] }),
    )

    expect(
      await screen.findByRole('heading', { name: ko['funnel.intro.title'] }),
    ).toBeVisible()
    // 동의 모달은 닫혔지만 화면에는 여전히 모달이 서 있다 — 이어 붙는 셸이다(SD-8).
    expect(screen.getByRole('dialog')).toBeVisible()
    expect(router.state.location.searchStr).toBe('')
  })

  it('나중에 할게요를 누르면 요청 없이 퍼널이 닫히고 완료 화면도 없다', async () => {
    const { user } = await renderFunnelApp('intro')

    await user.click(
      screen.getByRole('button', { name: ko['funnel.intro.later'] }),
    )

    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(putBodies()).toHaveLength(0)
    expect(
      screen.queryByRole('heading', { name: ko['funnel.complete.title'] }),
    ).toBeNull()
  })

  it('1/2에서 닫으면 요청 없이 퍼널이 닫히고 로그인 상태가 유지된다', async () => {
    const { user } = await renderFunnelApp('gender')

    await user.click(screen.getByRole('button', { name: ko['common.close'] }))

    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(putBodies()).toHaveLength(0)
    expect(useAuthStore.getState().accessToken).not.toBeNull()
  })

  it('2/2에서 닫으면 요청 없이 퍼널이 닫히고 로그인 상태가 유지된다', async () => {
    const { user } = await renderFunnelApp('nickname')

    await user.click(screen.getByRole('button', { name: ko['common.close'] }))

    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(putBodies()).toHaveLength(0)
    expect(useAuthStore.getState().accessToken).not.toBeNull()
  })

  it('퍼널 도중 새로고침하면 퍼널도 인트로도 사라지고 헤더에는 발급 이름이 남는다', async () => {
    await renderFunnelApp('nickname')

    // 단계는 메모리에만 있다(ARCH §6 D-8) — 주소창에도 저장소에도 흔적이 없다.
    expect(window.localStorage.getItem('yris.signupFunnel')).toBeNull()

    // 새로고침 = 새 실행 컨텍스트. 메모리 스토어는 초기 상태로 돌아간다.
    resetSignupFunnelStore()
    await renderApp({ initialPath: '/' })

    await waitFor(() => {
      expect(
        screen.queryByRole('heading', { name: ko['funnel.nickname.title'] }),
      ).toBeNull()
    })
    expect(
      screen.queryByRole('heading', { name: ko['funnel.intro.title'] }),
    ).toBeNull()
    // 앱을 두 번 띄운 자리라 헤더도 둘이다 — 새로 뜬 쪽에 발급 이름이 있으면 된다.
    expect(
      await screen.findAllByRole('button', { name: 'meowing' }),
    ).not.toHaveLength(0)
  })
})

describe('2/2 저장', () => {
  it('완료를 누르면 닉네임과 성별과 국가 세 항목만 저장으로 보낸다', async () => {
    const { user, dialog } = await renderFunnelApp('nickname')
    await waitForNameReady()

    await user.type(within(dialog).getByLabelText(/^닉네임/), '아리스')
    await user.click(doneButton())

    await waitFor(() => expect(putBodies()).toHaveLength(1))
    expect(putBodies()[0]).toStrictEqual({
      nickname: '아리스',
      gender: 'FEMALE',
      countryCode: 'KR',
    })
  })

  it('닉네임을 비우고 완료하면 서버가 발급해 둔 현재 이름이 실린다', async () => {
    const { user } = await renderFunnelApp('nickname')
    await waitForNameReady()

    await user.click(doneButton())

    await waitFor(() => expect(putBodies()).toHaveLength(1))
    expect(putBodies()[0]).toStrictEqual({
      nickname: 'meowing',
      gender: 'FEMALE',
      countryCode: 'KR',
    })
  })

  it('2/2에서 건너뛰면 입력값을 버리고 현재 이름으로 저장한다', async () => {
    const { user, dialog } = await renderFunnelApp('nickname')
    await waitForNameReady()

    await user.type(within(dialog).getByLabelText(/^닉네임/), '아리스')
    await user.click(screen.getByRole('button', { name: ko['funnel.skip'] }))

    await waitFor(() => expect(putBodies()).toHaveLength(1))
    expect(putBodies()[0]).toStrictEqual({
      nickname: 'meowing',
      gender: 'FEMALE',
      countryCode: 'KR',
    })
    // 건너뛴 항목이 있으면 이름을 지어 줬다는 안내가 붙는다(US-4.2).
    expect(
      await within(dialog).findByText(ko['funnel.complete.skippedNote']),
    ).toBeVisible()
  })

  it('두 단계를 모두 건너뛰면 발급 이름과 그 외 성별과 로캘 국가로 저장된다', async () => {
    const { user, dialog } = await renderFunnelApp('gender')

    await user.click(screen.getByRole('button', { name: ko['funnel.skip'] }))
    await screen.findByRole('heading', { name: ko['funnel.nickname.title'] })
    await waitForNameReady()
    await user.click(screen.getByRole('button', { name: ko['funnel.skip'] }))

    await waitFor(() => expect(putBodies()).toHaveLength(1))
    expect(putBodies()[0]).toStrictEqual({
      nickname: 'meowing',
      gender: 'OTHER',
      countryCode: 'KR',
    })
    expect(
      await within(dialog).findByText(ko['funnel.complete.skippedNote']),
    ).toBeVisible()
  })

  it('뒤로 갔다가 건너뛰면 그 외 성별로 저장된다', async () => {
    const { user } = await renderFunnelApp('nickname')

    await user.click(screen.getByRole('button', { name: ko['funnel.back'] }))
    await screen.findByRole('heading', { name: ko['funnel.gender.title'] })
    await user.click(screen.getByRole('button', { name: ko['funnel.skip'] }))
    await screen.findByRole('heading', { name: ko['funnel.nickname.title'] })
    await waitForNameReady()
    await user.click(doneButton())

    await waitFor(() => expect(putBodies()).toHaveLength(1))
    expect(putBodies()[0]).toMatchObject({ gender: 'OTHER' })
  })
})

describe('2/2 오류', () => {
  it('현재 이름 조회가 실패하면 재시도 밴드를 보이고 재시도가 성공하면 버튼이 살아난다', async () => {
    let calls = 0
    server.use(
      http.get('*/v1/users/me', () => {
        calls += 1
        return calls === 1
          ? HttpResponse.json(
              { type: 'about:blank', status: 500, instance: '/mock' },
              { status: 500 },
            )
          : HttpResponse.json({
              nickname: 'meowing',
              nicknameCode: '184233',
              email: 'member01@example.com',
            })
      }),
    )
    const { user, dialog } = await renderFunnelApp('nickname')

    expect(
      await within(dialog).findByText(ko['funnel.nickname.nameUnavailable']),
    ).toBeVisible()
    expect(doneButton()).toBeDisabled()

    await user.click(
      within(dialog).getByRole('button', { name: ko['common.retry'] }),
    )

    await waitFor(() => expect(doneButton()).toBeEnabled())
  })

  it('금칙어로 거절되면 차단 밴드를 세우고 입력값을 유지한 채 다시 제출할 수 있다', async () => {
    const { user, dialog } = await renderFunnelApp('nickname')
    await waitForNameReady()

    await user.type(within(dialog).getByLabelText(/^닉네임/), '바보온달')
    await user.click(doneButton())

    expect(
      await within(dialog).findByText(ko['funnel.nickname.blocked']),
    ).toBeVisible()
    expect(within(dialog).getByLabelText(/^닉네임/)).toHaveValue('바보온달')
    expect(doneButton()).toBeEnabled()
  })

  it('닉네임 검사를 하지 못해 503으로 막히면 닉네임 칸에 밴드를 세우고 입력값을 유지한 채 다시 제출할 수 있다', async () => {
    const { user, dialog } = await renderFunnelApp('nickname')
    await waitForNameReady()

    // 목이 `검사불가`를 503 `nickname-check-unavailable`로 돌려준다.
    await user.type(within(dialog).getByLabelText(/^닉네임/), '검사불가')
    await user.click(doneButton())

    expect(
      await within(dialog).findByText(ko['funnel.nickname.checkUnavailable']),
    ).toBeVisible()
    // 503이어도 모달 머리의 일시 오류가 아니다 — 막힌 것은 닉네임 검사다.
    expect(
      within(dialog).queryByText(ko['common.error.temporary']),
    ).not.toBeInTheDocument()
    expect(within(dialog).getByLabelText(/^닉네임/)).toHaveValue('검사불가')
    expect(doneButton()).toBeEnabled()
  })

  it('변경 쿨다운 429에 시각이 없으면 닉네임 칸에 시각 없는 쿨다운 밴드를 세운다', async () => {
    // 퍼널에선 사실상 나지 않는다(발급 이름에서 처음 바꾸는 것은 제한이 없다) — 같은 분기를 쓰므로
    // 와도 같은 자리에 뜨는지만 본다.
    server.use(
      http.put('*/v1/users/me/profile', () =>
        HttpResponse.json(
          {
            type: 'nickname-change-cooldown',
            status: 429,
            instance: '/v1/users/me/profile',
          },
          { status: 429 },
        ),
      ),
    )
    const { user, dialog } = await renderFunnelApp('nickname')
    await waitForNameReady()

    await user.type(within(dialog).getByLabelText(/^닉네임/), '아리스')
    await user.click(doneButton())

    expect(
      await within(dialog).findByText(ko['funnel.nickname.cooldown']),
    ).toBeVisible()
    expect(
      within(dialog).queryByText(ko['common.error.temporary']),
    ).not.toBeInTheDocument()
    expect(within(dialog).getByLabelText(/^닉네임/)).toHaveValue('아리스')
  })

  it('시도 한도 429에 시각이 없으면 닉네임 칸에 잠시 후 다시 시도하라는 밴드를 세우고 입력값을 유지한 채 완료가 켜져 있다', async () => {
    server.use(
      http.put('*/v1/users/me/profile', () =>
        HttpResponse.json(
          {
            type: 'nickname-attempts-exceeded',
            status: 429,
            instance: '/v1/users/me/profile',
          },
          { status: 429 },
        ),
      ),
    )
    const { user, dialog } = await renderFunnelApp('nickname')
    await waitForNameReady()

    await user.type(within(dialog).getByLabelText(/^닉네임/), '아리스')
    await user.click(doneButton())

    expect(
      await within(dialog).findByText(
        '닉네임 저장이 여러 번 거절됐어요. 잠시 후 다시 시도해 주세요.',
      ),
    ).toBeVisible()
    expect(
      within(dialog).queryByText(ko['common.error.temporary']),
    ).not.toBeInTheDocument()
    expect(within(dialog).getByLabelText(/^닉네임/)).toHaveValue('아리스')
    expect(doneButton()).toBeEnabled()
  })

  it('시도 한도 안내 뒤 건너뛰면 발급 이름으로 저장을 보내고 완료 화면으로 간다', async () => {
    const { user, dialog } = await renderFunnelApp('nickname')
    await waitForNameReady()

    // 목이 `시도초과`를 429 `nickname-attempts-exceeded`로 돌려준다.
    await user.type(within(dialog).getByLabelText(/^닉네임/), '시도초과')
    await user.click(doneButton())
    await within(dialog).findByText(/^닉네임 저장이 여러 번 거절됐어요\./)

    // 발급 이름 저장은 한도를 보지 않는다(ARCH-FDH-327 §5 판정 순서 2).
    await user.click(screen.getByRole('button', { name: ko['funnel.skip'] }))

    expect(
      await within(dialog).findByRole('heading', {
        name: ko['funnel.complete.title'],
      }),
    ).toBeVisible()
    expect(putBodies()).toStrictEqual([
      { nickname: '시도초과', gender: 'FEMALE', countryCode: 'KR' },
      { nickname: 'meowing', gender: 'FEMALE', countryCode: 'KR' },
    ])
  })

  it('2/2에서 시도 한도 429와 검사 불가 503으로 실패하면 signup_profile_fail의 fail_reason을 attempts_exceeded·check_unavailable로 센다', async () => {
    const { user, dialog } = await renderFunnelApp('nickname')
    await waitForNameReady()
    const nickname = within(dialog).getByLabelText(/^닉네임/)

    await user.type(nickname, '시도초과')
    await user.click(doneButton())
    await within(dialog).findByText(/^닉네임 저장이 여러 번 거절됐어요\./)
    await user.clear(nickname)
    await user.type(nickname, '검사불가')
    await user.click(doneButton())
    await within(dialog).findByText(ko['funnel.nickname.checkUnavailable'])

    expect(eventsNamed('signup_profile_fail')).toStrictEqual([
      { fail_reason: 'attempts_exceeded' },
      { fail_reason: 'check_unavailable' },
    ])
  })

  it('저장이 일시 오류로 실패하면 안내와 함께 입력값을 유지하고 재시도를 준다', async () => {
    server.use(
      http.put('*/v1/users/me/profile', () =>
        HttpResponse.json(
          { type: 'about:blank', status: 500, instance: '/mock' },
          { status: 500 },
        ),
      ),
    )
    const { user, dialog } = await renderFunnelApp('nickname')
    await waitForNameReady()

    await user.type(within(dialog).getByLabelText(/^닉네임/), '아리스')
    await user.click(doneButton())

    expect(
      await within(dialog).findByText(ko['common.error.temporary']),
    ).toBeVisible()
    expect(within(dialog).getByLabelText(/^닉네임/)).toHaveValue('아리스')
    expect(doneButton()).toBeEnabled()
  })
})

describe('완료와 모달 순서', () => {
  it('저장이 끝나면 새 닉네임과 코드를 보이고 성별도 되돌아가기도 없다', async () => {
    const { user, dialog } = await renderFunnelApp('nickname')
    await waitForNameReady()

    await user.type(within(dialog).getByLabelText(/^닉네임/), '아리스')
    await user.click(doneButton())

    expect(
      await within(dialog).findByRole('heading', {
        name: ko['funnel.complete.title'],
      }),
    ).toBeVisible()
    expect(within(dialog).getByText(/^아리스#\d{6}$/)).toBeVisible()
    // 성별은 퍼널 스토어와 프로필 폼 밖 어디에도 두지 않는다(NFR-3).
    expect(dialog).not.toHaveTextContent('여성')
    expect(
      within(dialog).queryByRole('button', { name: ko['funnel.back'] }),
    ).toBeNull()
  })

  it('가이드 보러 가요를 누르면 퍼널이 닫히고 로그인 상태가 유지된다', async () => {
    const { user, dialog } = await renderFunnelApp('nickname')
    await waitForNameReady()

    await user.click(doneButton())
    await within(dialog).findByRole('heading', {
      name: ko['funnel.complete.title'],
    })
    await user.click(
      screen.getByRole('button', { name: ko['funnel.complete.submit'] }),
    )

    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(useAuthStore.getState().accessToken).not.toBeNull()
  })

  it('저장이 끝나면 헤더 계정 트리거가 새 닉네임으로 갱신된다', async () => {
    const { user, dialog } = await renderFunnelApp('nickname')
    await waitForNameReady()

    await user.type(within(dialog).getByLabelText(/^닉네임/), '아리스')
    await user.click(doneButton())

    await within(dialog).findByRole('heading', {
      name: ko['funnel.complete.title'],
    })
    expect(
      await within(screen.getByRole('banner')).findByRole('button', {
        name: '아리스',
      }),
    ).toBeVisible()
  })

  it('퍼널이 열려 있는 동안에는 동기화 모달이 뜨지 않고 닫힌 뒤에 뜬다', async () => {
    readingHistoryAdapter.declareProgress(42, { season: 2, episode: 5 })
    const { user, dialog } = await renderFunnelApp('nickname')

    // 트리거(로그인 + 로컬 존재)는 이미 성립했지만 퍼널이 우선이다(ARCH §6 D-8 · §9 ②).
    expect(dialog).not.toHaveTextContent(ko['sync.prompt.title'])
    await waitForNameReady()

    await user.click(doneButton())
    await within(dialog).findByRole('heading', {
      name: ko['funnel.complete.title'],
    })
    await user.click(
      screen.getByRole('button', { name: ko['funnel.complete.submit'] }),
    )

    expect(
      await screen.findByRole('heading', { name: ko['sync.prompt.title'] }),
    ).toBeVisible()
  })
})
