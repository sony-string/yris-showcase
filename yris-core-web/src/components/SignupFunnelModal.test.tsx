import { afterEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, delay, http } from 'msw'
import { SignupFunnelGate } from '@/components/SignupFunnelGate'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { i18n } from '@/lib/i18n'
import { renderWithProviders } from '@/test/test-utils'
import { useAuthStore } from '@/stores/auth-store'
import {
  useSignupFunnelStore,
  type SignupFunnelStage,
} from '@/stores/signup-funnel-store'
import ko from '@/locales/ko.json'

/**
 * 가입 퍼널 화면 — SPEC-FDH-128-fe §4 케이스 11·13·14·15·16·18·20·22·23·24·31.
 *
 * 마운트 지점(`SignupFunnelGate`)째로 렌더한다 — 단계는 스토어의 파생값이라(§3.1) 모달만 떼어
 * 그리면 "고르면 다음이 열린다"를 화면으로 확인할 수 없고, 스토어 값을 직접 단언하게 된다
 * (`testing.md` §3 — 내부 구현 assert 금지).
 */

const DEFAULT_LOCALE = 'en-US'

afterEach(() => {
  givenBrowserLocale(DEFAULT_LOCALE)
})

/** 국가 기본값이 브라우저 로캘에서 온다(§3.6) — 기본값을 보는 케이스는 로캘부터 세운다. */
function givenBrowserLocale(value: string) {
  Object.defineProperty(window.navigator, 'language', {
    value,
    configurable: true,
  })
}

/** 단계는 액션으로만 옮긴다 — 스토어에 임의 상태를 꽂으면 전이 규칙을 건너뛴 화면을 보게 된다. */
function givenStage(stage: SignupFunnelStage) {
  const store = useSignupFunnelStore.getState()
  store.openIntro()
  if (stage === 'intro') return
  store.start()
  if (stage === 'gender') return
  store.selectGender('FEMALE')
  store.next()
}

async function renderFunnel(stage: SignupFunnelStage = 'intro') {
  // `renderWithProviders`는 라우터를 태우지 않아 표시 언어를 세우지 않는다 — 문구 정본이 한국어라
  // 여기서 못박지 않으면 번들 폴백(en)으로 그려진다.
  await i18n.changeLanguage('ko')
  setMockSignedIn(true)
  useAuthStore.getState().setAccessToken('test-access-token')
  givenStage(stage)
  const rendered = renderWithProviders(<SignupFunnelGate />)
  const user = userEvent.setup()
  const dialog = await screen.findByRole('dialog')
  return { ...rendered, user, dialog }
}

function submitButton(name: string) {
  return screen.getByRole('button', { name })
}

describe('<SignupFunnelModal />', () => {
  it('인트로에서 시작하기를 누르면 미선택 상태의 1/2가 열리고 뒤로 가기가 없다', async () => {
    const { user, dialog } = await renderFunnel('intro')

    expect(dialog).toHaveTextContent(ko['funnel.intro.title'])
    await user.click(submitButton(ko['funnel.intro.start']))

    expect(
      await screen.findByRole('heading', { name: ko['funnel.gender.title'] }),
    ).toBeVisible()
    expect(within(dialog).getByText('1 / 2')).toBeVisible()
    expect(
      within(dialog).queryByRole('button', { name: ko['funnel.back'] }),
    ).toBeNull()
    // 미선택으로 시작하므로 다음은 아직 눌리지 않는다.
    expect(submitButton(ko['funnel.gender.next'])).toBeDisabled()
  })

  it('성별을 고르면 다음이 활성화되고 2/2로 넘어간다', async () => {
    const { user, dialog } = await renderFunnel('gender')

    await user.click(within(dialog).getByRole('radio', { name: '여성' }))
    await waitFor(() =>
      expect(submitButton(ko['funnel.gender.next'])).toBeEnabled(),
    )
    await user.click(submitButton(ko['funnel.gender.next']))

    expect(
      await screen.findByRole('heading', { name: ko['funnel.nickname.title'] }),
    ).toBeVisible()
  })

  it('성별을 고르지 않으면 다음이 비활성이다', async () => {
    const { dialog } = await renderFunnel('gender')

    expect(
      within(dialog).getByRole('radio', { name: '남성' }),
    ).not.toBeChecked()
    expect(submitButton(ko['funnel.gender.next'])).toBeDisabled()
  })

  it('1/2에서 건너뛰기를 누르면 그대로 2/2로 넘어간다', async () => {
    const { user } = await renderFunnel('gender')

    await user.click(submitButton(ko['funnel.skip']))

    expect(
      await screen.findByRole('heading', { name: ko['funnel.nickname.title'] }),
    ).toBeVisible()
  })

  it('2/2에서 뒤로 가면 1/2가 미선택 상태로 다시 열린다', async () => {
    const { user, dialog } = await renderFunnel('nickname')

    await user.click(
      within(dialog).getByRole('button', { name: ko['funnel.back'] }),
    )

    expect(
      await screen.findByRole('heading', { name: ko['funnel.gender.title'] }),
    ).toBeVisible()
    // 되돌아가면 고른 값을 지운다(SD-9) — 남아 있으면 "고르지 않음"이 성립하지 않는다.
    expect(
      within(dialog).getByRole('radio', { name: '여성' }),
    ).not.toBeChecked()
    expect(submitButton(ko['funnel.gender.next'])).toBeDisabled()
  })

  it('2/2는 닉네임·국가·코드 안내를 보이고 국가 기본값이 브라우저 로캘 지역이다', async () => {
    givenBrowserLocale('ko-KR')
    const { dialog } = await renderFunnel('nickname')

    expect(within(dialog).getByLabelText(/^닉네임/)).toBeVisible()
    expect(dialog).toHaveTextContent(ko['funnel.nickname.codeHint'])
    expect(within(dialog).getByText('2 / 2')).toBeVisible()
    await waitFor(() => expect(dialog).toHaveTextContent('대한민국'))
  })

  it('현재 이름이 도착하기 전에는 완료와 건너뛰기가 비활성이고 미리보기 칩이 없다', async () => {
    server.use(
      http.get('*/v1/users/me', async () => {
        await delay(200)
        return HttpResponse.json({
          nickname: 'meowing',
          nicknameCode: '184233',
          email: 'member01@example.com',
        })
      }),
    )
    const { user, dialog } = await renderFunnel('nickname')

    await user.type(within(dialog).getByLabelText(/^닉네임/), '아리스')

    expect(submitButton(ko['funnel.nickname.submit'])).toBeDisabled()
    expect(submitButton(ko['funnel.skip'])).toBeDisabled()
    expect(dialog).not.toHaveTextContent('아리스#')
  })

  it('허용 문자 밖이거나 숫자만이거나 20자를 넘는 닉네임은 밴드를 세우고 완료를 막는다', async () => {
    const { user, dialog } = await renderFunnel('nickname')
    const field = within(dialog).getByLabelText(/^닉네임/)
    await waitFor(() =>
      expect(submitButton(ko['funnel.nickname.submit'])).toBeEnabled(),
    )

    for (const invalid of ['아리스 왕자', '아리스☆', 'ㅂㅏ보']) {
      await user.clear(field)
      await user.type(field, invalid)

      expect(
        await within(dialog).findByText(ko['funnel.nickname.invalidChars']),
      ).toBeVisible()
      expect(submitButton(ko['funnel.nickname.submit'])).toBeDisabled()
    }

    await user.clear(field)
    await user.type(field, '1108')

    expect(
      await within(dialog).findByText(ko['funnel.nickname.digitsOnly']),
    ).toBeVisible()
    expect(submitButton(ko['funnel.nickname.submit'])).toBeDisabled()

    await user.clear(field)
    await user.type(field, '가'.repeat(21))

    expect(
      await within(dialog).findByText(ko['funnel.nickname.tooLong']),
    ).toBeVisible()
    expect(submitButton(ko['funnel.nickname.submit'])).toBeDisabled()
  })

  it('한글과 영문을 섞은 닉네임은 밴드 없이 제출할 수 있다', async () => {
    const { user, dialog } = await renderFunnel('nickname')

    await user.type(within(dialog).getByLabelText(/^닉네임/), '아리스Aris')

    expect(
      within(dialog).queryByText(ko['funnel.nickname.invalidChars']),
    ).toBeNull()
    await waitFor(() =>
      expect(submitButton(ko['funnel.nickname.submit'])).toBeEnabled(),
    )
  })

  it('닉네임을 입력하면 미리보기 칩에 현재 식별 코드가 함께 보인다', async () => {
    const { user, dialog } = await renderFunnel('nickname')

    await user.type(within(dialog).getByLabelText(/^닉네임/), '아리스')

    expect(await within(dialog).findByText('아리스#184233')).toBeVisible()
  })

  it('저장 중에는 버튼이 막혀 재클릭해도 요청이 한 건이다', async () => {
    const calls: number[] = []
    server.use(
      http.put('*/v1/users/me/profile', async () => {
        calls.push(1)
        await delay(50)
        // 저장 성공은 200 + 저장된 프로필 5종이다(ARCH-FDH-209 §6 LD-6).
        return HttpResponse.json({
          birthDate: '2001-04-16',
          nickname: '아리스',
          nicknameCode: '184234',
          gender: 'FEMALE',
          countryCode: 'KR',
        })
      }),
    )
    const { user, dialog } = await renderFunnel('nickname')
    await user.type(within(dialog).getByLabelText(/^닉네임/), '아리스')
    await waitFor(() =>
      expect(submitButton(ko['funnel.nickname.submit'])).toBeEnabled(),
    )

    const done = submitButton(ko['funnel.nickname.submit'])
    await user.click(done)
    await user.click(done)
    await user.click(done)

    expect(done).toBeDisabled()
    await screen.findByRole('heading', { name: ko['funnel.complete.title'] })
    expect(calls).toHaveLength(1)
  })
})
