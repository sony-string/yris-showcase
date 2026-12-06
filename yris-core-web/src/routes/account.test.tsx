import { afterEach, describe, expect, it } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { renderApp } from '@/test/test-utils'
import { STORAGE_KEYS, storedNamespaceKeys } from '@/lib/storage'
import { useAuthStore } from '@/stores/auth-store'
import ko from '@/locales/ko.json'

/**
 * 계정 메뉴 — 로그아웃 (SPEC-FDH-28-auth-fe §4 케이스 21~23·56).
 *
 * 이 파일의 주제는 **로컬 잔존 없음**(C-4)이다. 로그아웃은 서버 요청이 실패해도 로컬을
 * 비운다 — 이 브라우저에 남기지 않는 쪽이 우선이고, 남은 서버 세션은 활성 검사가 닫는다.
 *
 * 회원 탈퇴는 계정 메뉴에 없다 — 진입점은 `/profile` 계정 관리 구역 하나이고, 탈퇴 흐름
 * (케이스 24·25)은 `profile-account.test.tsx`가 지킨다.
 */

const requestedPaths: string[] = []

server.events.on('request:start', ({ request }) => {
  requestedPaths.push(new URL(request.url).pathname)
})

afterEach(() => {
  requestedPaths.length = 0
})

/** 계정 메뉴 트리거의 접근 가능 이름은 **닉네임**이다(SPEC-FDH-128-fe §3.7 · 케이스 38). */
async function openAccountMenu(user: ReturnType<typeof userEvent.setup>) {
  await user.click(await screen.findByRole('button', { name: 'meowing' }))
}

/** 로그인 상태로 앱을 띄운다 — 목 서버와 화면 상태를 함께 세워야 결정적이다. */
async function renderSignedInApp() {
  setMockSignedIn(true)
  // 이 슬라이스가 지우기로 한 키들을 미리 심어 둔다 — 삭제 여부가 케이스 22의 주제다.
  window.localStorage.setItem(STORAGE_KEYS.language, 'ko')
  window.localStorage.setItem(STORAGE_KEYS.readingHistory, '{"진행도":1}')
  return renderApp({ initialPath: '/' })
}

describe('로그아웃', () => {
  it('로그아웃하면 서버에 알리고 스토어와 로컬 저장소를 비운다', async () => {
    const user = userEvent.setup()
    await renderSignedInApp()

    await openAccountMenu(user)
    await user.click(
      screen.getByRole('menuitem', { name: ko['account.logout'] }),
    )

    await waitFor(() => {
      expect(useAuthStore.getState().accessToken).toBeNull()
    })
    expect(requestedPaths).toContain('/auth/logout')
    expect(window.localStorage.getItem(STORAGE_KEYS.profile)).toBeNull()
    expect(window.localStorage.getItem(STORAGE_KEYS.language)).toBeNull()
    // 읽음 이력 삭제는 FDH-106 어댑터에 위임한 몫이지만 결과는 여기서 고정한다(§6).
    expect(window.localStorage.getItem(STORAGE_KEYS.readingHistory)).toBeNull()
  })

  it('로그아웃 후 yris 접두 키가 하나도 남지 않는다', async () => {
    const user = userEvent.setup()
    await renderSignedInApp()
    // 이 슬라이스가 모르는 키가 나중에 생겨도 함께 지워져야 한다 — 열거 방식이면 여기서 샌다.
    window.localStorage.setItem('yris.somethingAddedLater', 'x')

    await openAccountMenu(user)
    await user.click(
      screen.getByRole('menuitem', { name: ko['account.logout'] }),
    )

    // 열거는 `Object.keys(localStorage)`가 아니라 표준 `length`/`key()`로 한다 — 전자는 키를
    // 자기 속성으로 노출하지 않는 구현에서 **항상 빈 배열**이라 이 단언이 공허해진다.
    // 방문자 번호(와 넘겨줄 예전 번호)는 계정이 아니라 브라우저의 번호라 삭제 범위의 예외다 — 메인 응답이
    // 번호를 실어 오므로 이 화면에서도 적혀 있다.
    await waitFor(() => {
      expect(
        storedNamespaceKeys().filter(
          (key) =>
            key !== STORAGE_KEYS.visitorId &&
            key !== STORAGE_KEYS.previousVisitorId,
        ),
      ).toStrictEqual([])
    })
    expect(window.localStorage.getItem('yris.somethingAddedLater')).toBeNull()
  })

  it('로그아웃 요청이 실패해도 로컬 정리는 그대로 수행한다', async () => {
    const user = userEvent.setup()
    server.use(
      http.post('*/auth/logout', () => new HttpResponse(null, { status: 500 })),
    )
    await renderSignedInApp()

    await openAccountMenu(user)
    await user.click(
      screen.getByRole('menuitem', { name: ko['account.logout'] }),
    )

    await waitFor(() => {
      expect(useAuthStore.getState().accessToken).toBeNull()
    })
    expect(window.localStorage.getItem(STORAGE_KEYS.language)).toBeNull()
    expect(
      await screen.findByRole('button', { name: ko['auth.login.open'] }),
    ).toBeVisible()
  })
})

describe('회원 탈퇴', () => {
  // 케이스 56 — 탈퇴 진입점은 `/profile` 하나다(SD-4).
  it('계정 메뉴에는 회원 탈퇴 항목이 없다', async () => {
    const user = userEvent.setup()
    await renderSignedInApp()

    await openAccountMenu(user)

    // 메뉴가 열린 것을 먼저 확인한다 — 안 열린 채로 "없다"를 단언하면 공허하게 통과한다.
    expect(
      await screen.findByRole('menuitem', { name: ko['account.logout'] }),
    ).toBeVisible()
    expect(
      screen.queryByRole('menuitem', { name: ko['account.withdraw'] }),
    ).not.toBeInTheDocument()
  })
})
