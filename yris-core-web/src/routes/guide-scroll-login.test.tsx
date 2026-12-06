import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { act, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { guideAnime, setMockSignedIn } from '@/mocks/handlers'
import { renderApp } from '@/test/test-utils'
import { LOGIN_RETURN_STORAGE_KEY, saveLoginReturn } from '@/lib/login-return'
import { useAuthStore } from '@/stores/auth-store'
import ko from '@/locales/ko.json'

/**
 * 가이드 스크롤 로그인 창 — 비회원이 페이지의 35%까지 내려 읽으면 로그인 창을 한 번 띄운다.
 *
 * jsdom은 레이아웃이 없어 페이지 높이와 스크롤 위치를 직접 놓고 스크롤 이벤트를 낸다. 사용자가 굴린
 * 스크롤은 휠 입력을 먼저 낸다. 화면 높이는 jsdom 기본값 768px이고 페이지 높이를 10,768px로 두므로
 * 끝까지 내릴 거리는 10,000px, 35%는 3,500px이다.
 */

const GUIDE = `/anime/${guideAnime.animeId}/guide`
const EPISODE_3 = `${GUIDE}/1/3`
const PAGE_HEIGHT = 10_768
const PROGRESS_35 = 3_500

beforeEach(() => {
  setPageHeight(PAGE_HEIGHT)
})

afterEach(() => {
  setScrollY(0)
  setPageHeight(0)
})

function setPageHeight(height: number) {
  Object.defineProperty(document.documentElement, 'scrollHeight', {
    value: height,
    configurable: true,
  })
}

function setScrollY(y: number) {
  Object.defineProperty(window, 'scrollY', { value: y, configurable: true })
}

/** 사용자가 휠로 굴려 움직인 스크롤. */
function scrollTo(y: number) {
  act(() => {
    window.dispatchEvent(new WheelEvent('wheel'))
    setScrollY(y)
    window.dispatchEvent(new Event('scroll'))
  })
}

/** 사용자 입력 없이 움직인 스크롤 — 뒤로 가기의 스크롤 복원, 모달 잠금이 풀리며 되돌린 자리. */
function restoreScrollTo(y: number) {
  act(() => {
    setScrollY(y)
    window.dispatchEvent(new Event('scroll'))
  })
}

function loginTitle() {
  return screen.queryByText(
    (_, element) =>
      element?.tagName === 'H2' &&
      element.textContent === ko['auth.login.guide.title'],
  )
}

function savedReturn(): string | undefined {
  const raw = window.sessionStorage.getItem(LOGIN_RETURN_STORAGE_KEY)
  return raw === null ? undefined : (JSON.parse(raw) as { to: string }).to
}

async function openGuide(path = EPISODE_3, { signedIn = false } = {}) {
  if (signedIn) {
    setMockSignedIn(true)
    useAuthStore.getState().setAccessToken('test-access-token')
  } else {
    useAuthStore.getState().clear()
  }
  const rendered = await renderApp({ initialPath: path })
  await screen.findByRole('heading', { level: 1, name: '장송의 프리렌' })
  await waitFor(() =>
    expect(useAuthStore.getState().isSessionResolved).toBe(true),
  )
  return { ...rendered, user: userEvent.setup() }
}

describe('가이드 스크롤 로그인 창', () => {
  it('비회원이 페이지의 35%까지 내리면 가이드 문구의 로그인 창이 뜨고 그 회차 주소로 복귀 기록을 남긴다', async () => {
    await openGuide()

    scrollTo(PROGRESS_35)

    expect(await screen.findByRole('dialog')).toBeInTheDocument()
    expect(loginTitle()).toBeInTheDocument()
    expect(
      screen.getByText(ko['auth.login.guide.subtitle']),
    ).toBeInTheDocument()
    expect(savedReturn()).toBe(EPISODE_3)
  })

  it('그 회차 복귀 기록을 남긴 채 처음 가입하면 프로필 안내를 기다리지 않고 그 회차로 돌아가 그 위에 프로필 안내가 뜬다', async () => {
    saveLoginReturn(EPISODE_3)
    const { router } = await renderApp({
      initialPath: '/?auth=consent_required',
    })
    const user = userEvent.setup()
    await screen.findByRole('dialog')
    await user.type(screen.getByLabelText(/^생년월일/), '2001-04-16')
    for (const item of [
      ko['auth.consent.item.privacy'],
      ko['auth.consent.item.terms'],
    ]) {
      await user.click(
        screen.getByRole('checkbox', {
          name: (name) => name.startsWith(item),
        }),
      )
    }

    await user.click(
      screen.getByRole('button', { name: ko['auth.consent.submit'] }),
    )

    await waitFor(() => expect(router.state.location.pathname).toBe(EPISODE_3))
    expect(
      await screen.findByRole('heading', { name: ko['funnel.intro.title'] }),
    ).toBeInTheDocument()
    expect(savedReturn()).toBeUndefined()
  })

  it('35%에 못 미치면 몇 번을 굴려도 뜨지 않는다', async () => {
    await openGuide()

    scrollTo(400)
    scrollTo(2000)
    scrollTo(PROGRESS_35 - 10)

    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(savedReturn()).toBeUndefined()
  })

  it('사용자 입력 없이 35% 너머로 옮겨진 스크롤(뒤로 가기 복원)로는 뜨지 않고, 그 뒤 직접 굴리면 뜬다', async () => {
    await openGuide()

    restoreScrollTo(5000)
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()

    scrollTo(5050)
    expect(await screen.findByRole('dialog')).toBeInTheDocument()
  })

  it('창을 닫으면 복귀 기록이 없고, 그 회차에서 더 내려도 다시 뜨지 않는다', async () => {
    const { user } = await openGuide()
    scrollTo(PROGRESS_35)
    await screen.findByRole('dialog')

    await user.keyboard('{Escape}')

    await waitFor(() =>
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument(),
    )
    expect(savedReturn()).toBeUndefined()
    scrollTo(6000)
    scrollTo(10_000)
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it('다른 회차로 옮기면 그 회차에서 다시 본다', async () => {
    const { user, router } = await openGuide()
    scrollTo(PROGRESS_35)
    await screen.findByRole('dialog')
    await user.keyboard('{Escape}')
    await waitFor(() =>
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument(),
    )

    await act(async () => {
      await router.navigate({ to: `${GUIDE}/1/4` })
    })
    await waitFor(() =>
      expect(router.state.location.pathname).toBe(`${GUIDE}/1/4`),
    )
    restoreScrollTo(0)
    scrollTo(PROGRESS_35)

    expect(await screen.findByRole('dialog')).toBeInTheDocument()
    expect(savedReturn()).toBe(`${GUIDE}/1/4`)
  })

  it('창이 떠 있는 채 가이드를 떠나면 창이 닫히고 복귀 기록이 없다', async () => {
    const { router } = await openGuide()
    scrollTo(PROGRESS_35)
    await screen.findByRole('dialog')

    await act(async () => {
      await router.navigate({ to: '/' })
    })

    await waitFor(() =>
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument(),
    )
    expect(savedReturn()).toBeUndefined()
  })

  it('로그인 사용자는 끝까지 내려도 뜨지 않는다', async () => {
    await openGuide(EPISODE_3, { signedIn: true })

    scrollTo(10_000)

    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it('신고 모달이 떠 있는 동안의 스크롤과 닫히며 되돌린 스크롤로는 뜨지 않고, 그 뒤 직접 굴리면 뜬다', async () => {
    const { user } = await openGuide()
    await user.click(
      screen.getByRole('button', { name: ko['guide.report.open'] }),
    )
    await screen.findByRole('heading', { name: ko['guide.report.title'] })

    scrollTo(5000)
    expect(loginTitle()).not.toBeInTheDocument()

    await user.keyboard('{Escape}')
    await waitFor(() =>
      expect(
        screen.queryByRole('heading', { name: ko['guide.report.title'] }),
      ).not.toBeInTheDocument(),
    )
    // 잠금이 풀리며 열기 전 자리로 되돌린 스크롤이다.
    restoreScrollTo(5000)
    expect(loginTitle()).not.toBeInTheDocument()
    expect(savedReturn()).toBeUndefined()

    scrollTo(5050)
    expect(await screen.findByRole('dialog')).toBeInTheDocument()
    expect(loginTitle()).toBeInTheDocument()
  })
})
