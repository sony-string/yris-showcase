import { afterEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { renderApp } from '@/test/test-utils'
import { STORAGE_KEYS } from '@/lib/storage'
import { useAuthStore } from '@/stores/auth-store'
import ko from '@/locales/ko.json'

/**
 * 프로필 계정 관리 구역 — SPEC-FDH-209-web §4 케이스 27~30 (→FR-9 · US-5.2).
 *
 * 이 구역은 **진입점만** 더한다 — 로그아웃·탈퇴의 동작은 FDH-28 소유이고 헤더 계정 메뉴와 같은
 * 훅을 쓴다(§3.4). 로그아웃의 세부(요청 실패에도 로컬 정리 등)는 `account.test.tsx`가 지키고,
 * 여기서는 `/profile`에서 눌러도 같은 결과에 닿는지를 본다.
 *
 * 회원 탈퇴는 이 구역이 유일한 진입점이다 — 확인 → 삭제 요청 → 로컬 정리 → 메인 이동
 * (SPEC-FDH-28-auth-fe 케이스 24·25)을 여기서 끝까지 본다.
 */

const requests: { method: string; path: string }[] = []

server.events.on('request:start', ({ request }) => {
  requests.push({
    method: request.method,
    path: new URL(request.url).pathname,
  })
})

afterEach(() => {
  requests.length = 0
})

async function renderLoadedProfilePage() {
  setMockSignedIn(true)
  const rendered = await renderApp({ initialPath: '/profile' })
  const manage = await screen.findByRole('region', {
    name: ko['profile.section.manage'],
  })
  return { ...rendered, manage: within(manage), user: userEvent.setup() }
}

describe('계정 관리', () => {
  it('계정 관리 구역에 로그아웃과 회원 탈퇴 진입점이 보인다', async () => {
    const { manage } = await renderLoadedProfilePage()

    expect(
      manage.getByRole('button', { name: ko['account.logout'] }),
    ).toBeVisible()
    expect(
      manage.getByRole('button', { name: ko['account.withdraw'] }),
    ).toBeVisible()
  })

  it('회원 탈퇴를 누르면 되돌릴 수 없음을 알리는 탈퇴 확인 모달이 뜬다', async () => {
    const { manage, user } = await renderLoadedProfilePage()

    await user.click(
      manage.getByRole('button', { name: ko['account.withdraw'] }),
    )

    // 되돌릴 수 없는 확인이라 `purpose="required"`이고 Astryx는 그때 `alertdialog` 역할을 준다.
    const dialog = await screen.findByRole('alertdialog')
    expect(dialog).toHaveTextContent(ko['account.withdraw.title'])
    expect(dialog).toHaveTextContent(/복구할 수 없습니다/)
    // 확인 전에는 어떤 삭제 요청도 나가지 않는다(PRD-FDH-28 US-6.1).
    expect(requests.filter((r) => r.method === 'DELETE')).toStrictEqual([])
  })

  it('탈퇴를 확정하면 DELETE /auth/me를 한 번 보내고 로컬 세션을 비운 뒤 메인으로 간다', async () => {
    const { manage, router, user } = await renderLoadedProfilePage()
    window.localStorage.setItem(STORAGE_KEYS.language, 'ko')

    await user.click(
      manage.getByRole('button', { name: ko['account.withdraw'] }),
    )
    await screen.findByRole('alertdialog')
    await user.click(
      screen.getByRole('button', { name: ko['account.withdraw.confirm'] }),
    )

    // 로그아웃과 동일한 로컬 정리 + 메인 이동(FR-13).
    await waitFor(() => {
      expect(useAuthStore.getState().accessToken).toBeNull()
    })
    expect(
      requests.filter((r) => r.method === 'DELETE' && r.path === '/auth/me'),
    ).toHaveLength(1)
    expect(window.localStorage.getItem(STORAGE_KEYS.profile)).toBeNull()
    expect(window.localStorage.getItem(STORAGE_KEYS.language)).toBeNull()
    await waitFor(() => expect(router.state.location.pathname).toBe('/'))
  })

  it('탈퇴 확인 모달에서 취소하면 모달이 닫히고 계정이 그대로다', async () => {
    const { manage, router, user } = await renderLoadedProfilePage()

    await user.click(
      manage.getByRole('button', { name: ko['account.withdraw'] }),
    )
    await screen.findByRole('alertdialog')
    await user.click(screen.getByRole('button', { name: ko['common.cancel'] }))

    await waitFor(() => {
      expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument()
    })
    expect(requests.filter((r) => r.method === 'DELETE')).toStrictEqual([])
    expect(useAuthStore.getState().accessToken).toBe('mock-access-token')
    expect(router.state.location.pathname).toBe('/profile')
  })

  it('로그아웃을 누르면 POST /auth/logout을 한 번 보내고 로컬 세션을 비운다', async () => {
    const { manage, user } = await renderLoadedProfilePage()
    window.localStorage.setItem(STORAGE_KEYS.language, 'ko')

    await user.click(manage.getByRole('button', { name: ko['account.logout'] }))

    await waitFor(() => {
      expect(useAuthStore.getState().accessToken).toBeNull()
    })
    expect(
      requests.filter((r) => r.method === 'POST' && r.path === '/auth/logout'),
    ).toHaveLength(1)
    expect(window.localStorage.getItem(STORAGE_KEYS.profile)).toBeNull()
    expect(window.localStorage.getItem(STORAGE_KEYS.language)).toBeNull()
  })
})
