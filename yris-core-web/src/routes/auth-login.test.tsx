import { afterEach, describe, expect, it, vi } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { renderApp } from '@/test/test-utils'
import { browserNavigation } from '@/lib/navigation'
import { STORAGE_KEYS } from '@/lib/storage'
import { useAuthStore } from '@/stores/auth-store'
import ko from '@/locales/ko.json'

/**
 * 로그인 진입·콜백 착지 — SPEC-FDH-28-auth-fe §4 케이스 1·2·3·4·20·37·38·39.
 *
 * **문구 자체는 검증하지 않는다**(셸 슬라이스가 세운 관행) — 접근 가능 이름은 번들 값을 참조한다.
 * OAuth 왕복은 목으로 모사하지 않으므로(§3.8) 착지 상태에서 시작한다.
 */

function problem(status: number, type: string, extra: object = {}) {
  return HttpResponse.json(
    { type, title: type, status, detail: 'mock', instance: '/mock', ...extra },
    { status },
  )
}

/** 요청 URL 수집 — "요청이 나가지 않았다"는 화면만 봐서는 확인되지 않는다. */
const requestedUrls: string[] = []
server.events.on('request:start', ({ request }) => {
  requestedUrls.push(request.url)
})

afterEach(() => {
  requestedUrls.length = 0
  vi.restoreAllMocks()
})

describe('로그인 진입', () => {
  it('비로그인 메인에서 로그인 진입점을 누르면 로그인 모달이 열린다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/' })

    await user.click(
      await screen.findByRole('button', { name: ko['auth.login.open'] }),
    )

    const dialog = await screen.findByRole('dialog')
    expect(dialog).toHaveTextContent(ko['auth.login.title'].replace('\n', ' '))
    // 가운뎃점 앞뒤의 단어 결합 문자(U+2060)는 줄바꿈만 막고 보이지 않는다 — 보이는 글자로 견준다.
    expect(dialog.textContent.replaceAll('\u2060', '')).toContain(
      ko['auth.login.notice'].split('\n')[0],
    )
    expect(
      screen.getByRole('button', { name: ko['auth.login.google'] }),
    ).toBeVisible()
  })

  it('Google 버튼을 누르면 브라우저 전체 이동이 1회 일어나고 대기 상태가 된다', async () => {
    const user = userEvent.setup()
    // 302 리다이렉트 체인이라 fetch로 부를 수 없다 — 이 어댑터가 그 경계다(§2).
    const assign = vi
      .spyOn(browserNavigation, 'assign')
      .mockImplementation(() => {})
    await renderApp({ initialPath: '/' })

    await user.click(
      await screen.findByRole('button', { name: ko['auth.login.open'] }),
    )
    await user.click(
      await screen.findByRole('button', { name: ko['auth.login.google'] }),
    )

    expect(assign).toHaveBeenCalledTimes(1)
    expect(assign.mock.calls[0]?.[0]).toContain('/auth/oauth/google')
    // fetch로 새어 나가지 않았는지 함께 본다 — 이동만 보면 둘 다 한 구현도 통과한다.
    expect(
      requestedUrls.filter((url) => url.includes('/auth/oauth/google')),
    ).toHaveLength(0)
    expect(
      await screen.findByRole('button', {
        name: ko['auth.login.googlePending'],
      }),
    ).toBeVisible()
  })

  it('Google 버튼을 누르면 이동하기 전에 로그인 흔적을 남긴다', async () => {
    const user = userEvent.setup()
    // 이동 호출 순간의 저장소를 본다 — 이동 뒤에 쓰면 페이지가 떠나 흔적이 남지 않는다(FDH-234 SD-33).
    let hintAtNavigation: string | null = null
    vi.spyOn(browserNavigation, 'assign').mockImplementation(() => {
      hintAtNavigation = window.localStorage.getItem(STORAGE_KEYS.sessionHint)
    })
    await renderApp({ initialPath: '/' })
    expect(window.localStorage.getItem(STORAGE_KEYS.sessionHint)).toBeNull()

    const before = Date.now()
    await user.click(
      await screen.findByRole('button', { name: ko['auth.login.open'] }),
    )
    await user.click(
      await screen.findByRole('button', { name: ko['auth.login.google'] }),
    )

    expect(hintAtNavigation).not.toBeNull()
    expect(Number(hintAtNavigation)).toBeGreaterThanOrEqual(before)
  })
})

describe('콜백 착지', () => {
  it('param 없이 착지하면 부팅 refresh로 로그인 상태가 되고 표시용 프로필을 조회한다', async () => {
    setMockSignedIn(true)
    await renderApp({ initialPath: '/' })

    await waitFor(() => {
      expect(useAuthStore.getState().accessToken).toBe('mock-access-token')
    })
    await waitFor(() => {
      expect(
        requestedUrls.filter((url) => url.includes('/v1/users/me')),
      ).not.toHaveLength(0)
    })
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it('부팅 refresh가 거절되면 비로그인으로 착지하고 모달도 오류도 띄우지 않는다', async () => {
    // 목 기본값이 이미 401 `refresh-rejected`다 — 최초 방문·만료 세션의 정상 경로.
    await renderApp({ initialPath: '/' })

    await waitFor(() => {
      expect(useAuthStore.getState().isSessionResolved).toBe(true)
    })
    expect(useAuthStore.getState().accessToken).toBeNull()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('로그인 실패로 착지하면 실패 밴드와 재시도 버튼이 있는 모달이 열린다', async () => {
    await renderApp({ initialPath: '/?auth=error' })

    const dialog = await screen.findByRole('dialog')
    expect(dialog).toHaveTextContent(ko['auth.login.error'])
    expect(
      screen.getByRole('button', { name: ko['auth.login.google'] }),
    ).toBeVisible()
  })
})

describe('세션 유지', () => {
  it('인증 요청이 401이면 refresh 1회 뒤 원 요청을 재시도해 성공한다', async () => {
    setMockSignedIn(true)
    let profileCalls = 0
    let refreshCalls = 0
    server.use(
      http.get('*/v1/users/me', () => {
        profileCalls += 1
        return profileCalls === 1
          ? problem(401, 'unauthenticated')
          : HttpResponse.json({
              nickname: 'meowing',
              nicknameCode: '184233',
              email: 'member01@example.com',
            })
      }),
      http.post('*/auth/refresh', () => {
        refreshCalls += 1
        return HttpResponse.json({ accessToken: 'renewed-token' })
      }),
    )

    await renderApp({ initialPath: '/' })

    expect(await screen.findByRole('button', { name: 'meowing' })).toBeVisible()
    expect(profileCalls).toBe(2)
    // 부팅 1회 + 401 복구 1회 — 401마다 새 refresh가 나가면 이 값이 커진다.
    expect(refreshCalls).toBe(2)
  })

  it('refresh가 다시 실패하면 스토어를 비우고 비로그인으로 전환한다', async () => {
    setMockSignedIn(true)
    let refreshCalls = 0
    server.use(
      http.get('*/v1/users/me', () => problem(401, 'unauthenticated')),
      http.post('*/auth/refresh', () => {
        refreshCalls += 1
        // 부팅은 통과시키고 복구 시도만 거절한다 — 그래야 '재실패' 경로가 실재한다.
        return refreshCalls === 1
          ? HttpResponse.json({ accessToken: 'boot-token' })
          : problem(401, 'refresh-rejected')
      }),
    )

    await renderApp({ initialPath: '/' })

    await waitFor(() => {
      expect(useAuthStore.getState().accessToken).toBeNull()
    })
    expect(
      await screen.findByRole('button', { name: ko['auth.login.open'] }),
    ).toBeVisible()
    // 부팅 1건 + 복구 2건(거절 뒤 1회 재시도, SPEC-FDH-234-web-refresh §2) — 세 번째 재시도는 없다.
    expect(refreshCalls).toBe(3)
  })

  it('새로고침 직후에는 프로필 캐시를 먼저 그리고 응답이 오면 갱신한다', async () => {
    setMockSignedIn(true)
    // 부팅 왕복을 붙잡아 캐시 선렌더 구간을 실재하게 만든다 — 붙잡지 않으면 목이 즉답이라
    // 캐시가 그려지기 전에 서버 값으로 끝나고, "캐시가 아무 일도 안 해도" 통과한다.
    let releaseRefresh!: () => void
    const refreshGate = new Promise<void>((resolve) => {
      releaseRefresh = resolve
    })
    server.use(
      http.post('*/auth/refresh', async () => {
        await refreshGate
        return HttpResponse.json({ accessToken: 'mock-access-token' })
      }),
    )
    window.localStorage.setItem(
      STORAGE_KEYS.profile,
      // 캐시 값 형태는 표시용 3종이다(SPEC-FDH-128-fe §3.8).
      JSON.stringify({
        nickname: '캐시된 이름',
        nicknameCode: '000001',
        email: 'cached@example.com',
      }),
    )

    await renderApp({ initialPath: '/' })

    // 세션이 확정되기 전에 캐시 값이 먼저 그려지고,
    expect(
      await screen.findByRole('button', { name: '캐시된 이름' }),
    ).toBeVisible()

    releaseRefresh()

    // 응답이 도착하면 서버 값으로 갈린다(빈 자리를 거치지 않으므로 트리거가 깜빡이지 않는다).
    expect(await screen.findByRole('button', { name: 'meowing' })).toBeVisible()
  })

  // SPEC-FDH-128-fe 케이스 44 — 위 테스트의 쌍이다. 배포 ① 시점의 브라우저에는 옛 형태 캐시가
  // 그대로 남아 있고, 그것을 새 화면이 읽어 버리면 표시 축이 뒤섞인다(§3.8).
  it('옛 형태 프로필 캐시가 남아 있으면 없는 것으로 치고 응답 뒤에 그린다', async () => {
    setMockSignedIn(true)
    let releaseRefresh!: () => void
    const refreshGate = new Promise<void>((resolve) => {
      releaseRefresh = resolve
    })
    server.use(
      http.post('*/auth/refresh', async () => {
        await refreshGate
        return HttpResponse.json({ accessToken: 'mock-access-token' })
      }),
    )
    window.localStorage.setItem(
      STORAGE_KEYS.profile,
      JSON.stringify({
        name: '캐시된 이름',
        email: 'cached@example.com',
        profileImageUrl: 'https://cdn.yris.test/avatars/cached.png',
      }),
    )

    await renderApp({ initialPath: '/' })

    // 선렌더가 없다 — `safeParse` 실패라 캐시가 없는 것과 같다.
    expect(screen.queryByRole('button', { name: '캐시된 이름' })).toBeNull()

    releaseRefresh()

    expect(await screen.findByRole('button', { name: 'meowing' })).toBeVisible()
  })
})

/**
 * 재발급 경합 — SPEC-FDH-234-web-refresh §4 케이스 16·17.
 *
 * 확장이 같은 쿠키로 몇 ms 먼저 재발급하면 웹 부팅이 401 `refresh-rejected`를 받는다. 대기는
 * `setup.ts`가 0으로 둔다 — 화면이 보는 것은 대기 길이가 아니라 그사이 상태다.
 */
describe('재발급 경합', () => {
  it('#16 로그인 콜백 경합 — 착지 뒤 refresh가 401 → 200이면 로그인 상태가 되고 헤더에 「로그인」 버튼이 한 번도 보이지 않는다', async () => {
    setMockSignedIn(true)
    // 다시 보낸 요청을 붙잡아 그사이를 실재하게 만든다 — 즉답이면 중간 상태가 그려질 틈이 없다.
    let releaseRetry!: () => void
    const retryGate = new Promise<void>((resolve) => {
      releaseRetry = resolve
    })
    let refreshCalls = 0
    server.use(
      http.post('*/auth/refresh', async () => {
        refreshCalls += 1
        if (refreshCalls === 1) return problem(401, 'refresh-rejected')
        await retryGate
        return HttpResponse.json({ accessToken: 'mock-access-token' })
      }),
    )
    // 「한 번도」는 끝 화면만 봐서는 모른다 — DOM이 바뀔 때마다 버튼이 있는지 본다.
    let loginButtonSeen = false
    const observer = new MutationObserver(() => {
      if (screen.queryByRole('button', { name: ko['auth.login.open'] })) {
        loginButtonSeen = true
      }
    })
    observer.observe(document.body, { childList: true, subtree: true })

    await renderApp({ initialPath: '/' })
    await waitFor(() => expect(refreshCalls).toBe(2))
    expect(useAuthStore.getState().isSessionResolved).toBe(false)
    expect(
      screen.queryByRole('button', { name: ko['auth.login.open'] }),
    ).toBeNull()

    releaseRetry()

    expect(await screen.findByRole('button', { name: 'meowing' })).toBeVisible()
    observer.disconnect()
    expect(useAuthStore.getState().accessToken).toBe('mock-access-token')
    expect(loginButtonSeen).toBe(false)
  })

  it('#17 비로그인 첫 방문 — 로그인 흔적이 없으면 재발급 없이 비로그인으로 착지하고 모달·오류가 없다', async () => {
    let refreshCalls = 0
    server.use(
      http.post('*/auth/refresh', () => {
        refreshCalls += 1
        return problem(401, 'refresh-rejected')
      }),
    )

    await renderApp({ initialPath: '/' })

    expect(
      await screen.findByRole('button', { name: ko['auth.login.open'] }),
    ).toBeVisible()
    expect(useAuthStore.getState().accessToken).toBeNull()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    // RT 쿠키는 JS가 볼 수 없어 흔적으로 가른다 — 흔적이 없으면 401만 남길 요청을 보내지 않는다(FDH-234 SD-33).
    expect(refreshCalls).toBe(0)
  })

  it('로그인이 풀린 재방문 — 흔적이 있고 refresh가 401 → 401이면 비로그인으로 착지하고 재발급은 2건이며 흔적과 프로필 캐시를 지운다', async () => {
    window.localStorage.setItem(
      STORAGE_KEYS.sessionHint,
      String(Date.now() - 60_000),
    )
    window.localStorage.setItem(
      STORAGE_KEYS.profile,
      JSON.stringify({
        nickname: 'meowing',
        nicknameCode: '184233',
        email: 'member01@example.com',
      }),
    )
    let refreshCalls = 0
    server.use(
      http.post('*/auth/refresh', () => {
        refreshCalls += 1
        return problem(401, 'refresh-rejected')
      }),
    )

    await renderApp({ initialPath: '/' })

    expect(
      await screen.findByRole('button', { name: ko['auth.login.open'] }),
    ).toBeVisible()
    expect(useAuthStore.getState().accessToken).toBeNull()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(refreshCalls).toBe(2)
    // 다음 방문은 첫 방문처럼 재발급을 보내지 않는다(FDH-234 SD-33).
    expect(window.localStorage.getItem(STORAGE_KEYS.sessionHint)).toBeNull()
    expect(window.localStorage.getItem(STORAGE_KEYS.profile)).toBeNull()
  })
})
