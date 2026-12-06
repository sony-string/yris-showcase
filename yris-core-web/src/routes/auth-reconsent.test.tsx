import { afterEach, describe, expect, it } from 'vitest'
import { act, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { markSessionHint } from '@/lib/session-hint'
import { renderApp } from '@/test/test-utils'
import { useAuthStore } from '@/stores/auth-store'
import ko from '@/locales/ko.json'

/**
 * 재동의 게이트 — SPEC-FDH-28-auth-fe §4 케이스 13~16·18·19.
 *
 * 진입로가 둘이다: 콜백 302(`?auth=reconsent_required`)와 세션 갱신 403. **같은 param으로
 * 수렴**하므로 모달을 여는 조건이 한 군데에만 산다(§3.1) — 두 경로를 다 덮는 이유가 그것이다.
 */

function problem(status: number, type: string, extra: object = {}) {
  return HttpResponse.json(
    { type, title: type, status, detail: 'mock', instance: '/mock', ...extra },
    { status },
  )
}

const requestedPaths: string[] = []

server.events.on('request:start', ({ request }) => {
  requestedPaths.push(new URL(request.url).pathname)
})

afterEach(() => {
  requestedPaths.length = 0
})

function reconsentCheckbox(labelPrefix: string) {
  return screen.getByRole('checkbox', {
    name: (accessibleName) => accessibleName.startsWith(labelPrefix),
  })
}

function submitButton() {
  return screen.getByRole('button', { name: ko['auth.reconsent.submit'] })
}

describe('콜백으로 착지한 재동의', () => {
  it('개정분만 재동의 항목으로 렌더한다', async () => {
    await renderApp({
      initialPath: '/?auth=reconsent_required&policies=privacy-policy',
    })

    await screen.findByRole('dialog')
    expect(reconsentCheckbox(ko['auth.reconsent.item.privacy'])).toBeVisible()
    // `policies`에 없는 약관은 항목으로 나오지 않는다(US-8.5).
    expect(
      screen.queryByRole('checkbox', {
        name: (name) => name.startsWith(ko['auth.reconsent.item.terms']),
      }),
    ).not.toBeInTheDocument()
  })

  it('재동의를 확정하면 세션이 이어져 로그인 상태가 된다', async () => {
    const user = userEvent.setup()
    await renderApp({
      initialPath: '/?auth=reconsent_required&policies=privacy-policy',
    })
    await screen.findByRole('dialog')

    await user.click(reconsentCheckbox(ko['auth.reconsent.item.privacy']))
    await waitFor(() => expect(submitButton()).toBeEnabled())
    await user.click(submitButton())

    await waitFor(() => {
      expect(useAuthStore.getState().accessToken).toBe('mock-access-token')
    })
    // 제출 → 부팅 refresh 순서가 지켜졌는지 본다(§5).
    expect(requestedPaths).toContain('/auth/reconsent')
    expect(requestedPaths.indexOf('/auth/reconsent')).toBeLessThan(
      requestedPaths.lastIndexOf('/auth/refresh'),
    )
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it('재동의를 거부하고 닫으면 비로그인으로 남는다', async () => {
    const user = userEvent.setup()
    await renderApp({
      initialPath: '/?auth=reconsent_required&policies=privacy-policy',
    })
    await screen.findByRole('dialog')

    await user.click(screen.getByRole('button', { name: ko['common.close'] }))

    await waitFor(() => {
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    })
    expect(useAuthStore.getState().accessToken).toBeNull()
    expect(requestedPaths).not.toContain('/auth/reconsent')
  })

  it('제출 시점에 정책이 또 개정됐으면 모달을 유지하고 항목을 갱신한다', async () => {
    const user = userEvent.setup()
    server.use(
      http.post('*/auth/reconsent', () =>
        problem(403, 'reconsent-required', {
          pendingPolicies: [{ slug: 'terms', latestVersion: 5 }],
        }),
      ),
    )
    await renderApp({
      initialPath: '/?auth=reconsent_required&policies=privacy-policy',
    })
    await screen.findByRole('dialog')

    await user.click(reconsentCheckbox(ko['auth.reconsent.item.privacy']))
    await user.click(submitButton())

    expect(
      await screen.findByText(ko['auth.error.reconsentAgain']),
    ).toBeVisible()
    // 서버가 새로 알려 준 항목으로 갈리고 체크는 초기화된다.
    expect(
      await screen.findByRole('checkbox', {
        name: (name) => name.startsWith(ko['auth.reconsent.item.terms']),
      }),
    ).not.toBeChecked()
    expect(useAuthStore.getState().accessToken).toBeNull()
  })
})

describe('세션 갱신 중 정책 개정', () => {
  it('부팅 refresh가 재동의를 요구하면 OAuth 재시작 없이 모달을 띄우고 URL을 맞춘다', async () => {
    // 지난 로그인이 남긴 흔적 — 흔적이 없으면 부팅이 refresh를 보내지 않는다(FDH-234 SD-33).
    markSessionHint()
    server.use(
      http.post('*/auth/refresh', () =>
        problem(403, 'reconsent-required', {
          pendingPolicies: [{ slug: 'terms', latestVersion: 2 }],
        }),
      ),
    )

    const { router } = await renderApp({ initialPath: '/' })

    expect(
      await screen.findByRole('checkbox', {
        name: (name) => name.startsWith(ko['auth.reconsent.item.terms']),
      }),
    ).toBeVisible()
    // OAuth로 튕기지 않는다 — 사용자는 재로그인하지 않는다(US-8.6).
    expect(requestedPaths).not.toContain('/auth/oauth/google')
    await waitFor(() => {
      expect(router.state.location.searchStr).toContain('reconsent_required')
    })
  })

  it('403으로 막혔던 원 요청은 재동의가 성립한 뒤 1회 재시도되어 성공한다', async () => {
    const user = userEvent.setup()
    setMockSignedIn(true)
    let profileCalls = 0
    server.use(
      http.get('*/v1/users/me', () => {
        profileCalls += 1
        return profileCalls === 1
          ? problem(403, 'reconsent-required', {
              pendingPolicies: [{ slug: 'terms', latestVersion: 2 }],
            })
          : HttpResponse.json({
              nickname: 'meowing',
              nicknameCode: '184233',
              email: 'member01@example.com',
            })
      }),
    )

    await renderApp({ initialPath: '/' })

    await user.click(
      await screen.findByRole('checkbox', {
        name: (name) => name.startsWith(ko['auth.reconsent.item.terms']),
      }),
    )
    await user.click(submitButton())

    // 막혔던 프로필 조회가 다시 나가 성공한다 — 화면에 계정 메뉴가 선다.
    expect(await screen.findByRole('button', { name: 'meowing' })).toBeVisible()
    // 정확히 2회(원 요청 + 재시도 1회).
    expect(profileCalls).toBe(2)
  })
})

/**
 * 재동의 창을 끝낸 뒤 창이 되살아나지 않는다 (FDH-293).
 *
 * 부팅 refresh는 앱 수명당 한 번 돌고 결과를 메모한다. 창을 끝내며 param을 지우면 루트가 부팅
 * 결과를 다시 읽는데, 그 결과가 403이었다고 게이트를 또 열면 창이 빈 체크로 되살아나고 param도
 * 다시 붙는다. 위 테스트들은 쿼리 달린 주소로 시작하거나 제출하지 않아 이 경로를 밟지 않는다 —
 * 진입로 두 갈래를 모두 같은 단언으로 본다.
 */
describe('재동의 창을 끝낸 뒤', () => {
  const entries: [entry: string, initialPath: string][] = [
    ['쿼리 없이 들어와 부팅 refresh가 403', '/'],
    ['콜백 쿼리로 착지', '/?auth=reconsent_required&policies=privacy-policy'],
  ]

  /**
   * 동의 전에는 refresh가 403, 동의가 기록된 뒤에는 AT를 준다 — 실서버 순서 그대로다.
   *
   * 로그인 흔적도 함께 남긴다(FDH-234 SD-33) — 두 진입로 모두 실제로는 OAuth 시작이나 지난 재발급이
   * 흔적을 남긴 브라우저다. 흔적이 없으면 쿼리 없이 들어온 부팅이 refresh를 보내지 않는다.
   */
  function serveReconsentUntilAgreed() {
    markSessionHint()
    let agreed = false
    server.use(
      http.post('*/auth/refresh', () =>
        agreed
          ? HttpResponse.json({ accessToken: 'mock-access-token' })
          : problem(403, 'reconsent-required', {
              pendingPolicies: [{ slug: 'privacy-policy', latestVersion: 2 }],
            }),
      ),
      http.post('*/auth/reconsent', () => {
        agreed = true
        return new HttpResponse(null, { status: 204 })
      }),
    )
  }

  /** 창이 되살아난다면 이 사이에 되살아난다 — 게이트는 네트워크를 거치지 않고 다시 열린다. */
  async function letReopenHappen() {
    await act(() => new Promise((resolve) => setTimeout(resolve, 50)))
  }

  it.each(entries)(
    '%s — 동의하면 창이 다시 열리지 않고 param이 지워진 채 로그인 상태가 이어진다',
    async (_entry, initialPath) => {
      const user = userEvent.setup()
      serveReconsentUntilAgreed()
      const { router } = await renderApp({ initialPath })

      await user.click(
        await screen.findByRole('checkbox', {
          name: (name) => name.startsWith(ko['auth.reconsent.item.privacy']),
        }),
      )
      await waitFor(() => expect(submitButton()).toBeEnabled())
      await user.click(submitButton())
      await waitFor(() => {
        expect(useAuthStore.getState().accessToken).toBe('mock-access-token')
      })
      await letReopenHappen()

      expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
      expect(router.state.location.searchStr).toBe('')
      expect(
        await screen.findByRole('button', { name: 'meowing' }),
      ).toBeVisible()
      expect(useAuthStore.getState().accessToken).toBe('mock-access-token')
    },
  )

  it.each(entries)(
    '%s — 닫으면 창이 다시 열리지 않고 param이 지워진 채 비로그인으로 남는다',
    async (_entry, initialPath) => {
      const user = userEvent.setup()
      serveReconsentUntilAgreed()
      const { router } = await renderApp({ initialPath })

      await screen.findByRole('dialog')
      await user.click(screen.getByRole('button', { name: ko['common.close'] }))
      await waitFor(() => {
        expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
      })
      await letReopenHappen()

      expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
      expect(router.state.location.searchStr).toBe('')
      expect(useAuthStore.getState().accessToken).toBeNull()
      expect(requestedPaths).not.toContain('/auth/reconsent')
    },
  )
})
