import { afterEach, describe, expect, it, vi } from 'vitest'
import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createRootRoute, createRoute } from '@tanstack/react-router'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import {
  REFRESH_RETRY_DELAY_MS,
  refreshSession,
  setRefreshRetryDelayForTest,
  type RefreshOutcome,
} from '@/lib/api-client'
import { useAccountActions } from '@/hooks/use-account-actions'
import { renderRouteTree } from '@/test/test-utils'
import { useAuthStore } from '@/stores/auth-store'

/**
 * 로그아웃·탈퇴가 기다리는 재발급 재시도를 끊는다 — SPEC-FDH-234-web-refresh §4 케이스 12~14.
 *
 * 「기다리는 동안」을 만들려면 재시도 타이머가 걸린 순간을 잡아야 한다. 앱 셸을 띄우면 헤더·쿼리가
 * 제 타이머를 걸어 그 순간을 가릴 수 없어서, 두 동작만 부르는 시험용 라우트에 훅을 얹는다.
 */

function AccountActionsProbe() {
  const { logout, withdraw } = useAccountActions()
  return (
    <>
      <button type="button" onClick={() => void logout()}>
        로그아웃
      </button>
      <button type="button" onClick={() => void withdraw()}>
        탈퇴
      </button>
    </>
  )
}

const probeRoot = createRootRoute({ component: AccountActionsProbe })
const probeTree = probeRoot.addChildren([
  createRoute({ getParentRoute: () => probeRoot, path: '/' }),
])

function problem(status: number, type: string) {
  return HttpResponse.json(
    { type, title: type, status, detail: 'mock', instance: '/mock' },
    { status },
  )
}

/** 재발급은 첫 요청만 거절하고 그다음은 통과시킨다 — 경합 한 번의 모양이다. 요청 수를 센다. */
function givenServer() {
  const counts = { refresh: 0, logout: 0, withdraw: 0 }
  server.use(
    http.post('*/auth/refresh', () => {
      counts.refresh += 1
      return counts.refresh === 1
        ? problem(401, 'refresh-rejected')
        : HttpResponse.json({ accessToken: 'fresh-token' })
    }),
    http.post('*/auth/logout', () => {
      counts.logout += 1
      return new HttpResponse(null, { status: 204 })
    }),
    http.delete('*/auth/me', () => {
      counts.withdraw += 1
      return new HttpResponse(null, { status: 204 })
    }),
  )
  return counts
}

/** 결과가 나왔는지 시계와 무관하게 본다. */
function track(promise: Promise<RefreshOutcome>) {
  const tracked: { outcome?: RefreshOutcome } = {}
  void promise.then((outcome) => {
    tracked.outcome = outcome
  })
  return tracked
}

/** 시계는 그대로 두고 비동기 일만 흘린다 — `done()`이 참이면 멈춘다. */
async function flushUntil(done: () => boolean) {
  for (let turn = 0; turn < 50 && !done(); turn += 1) {
    await vi.advanceTimersByTimeAsync(0)
  }
}

/**
 * 로그인 상태로 띄운 뒤 대기를 0.3초로 되돌리고 `setTimeout`만 가짜로 돌린다. 0.3초 재시도
 * 타이머는 시험이 직접 민다. Testing Library의 비동기 래퍼는 클릭 뒤 setTimeout(0)을 기다리며
 * jest의 시계만 당기므로, vitest 시계를 같은 이름으로 이어 줘야 클릭이 멈추지 않는다.
 */
async function renderSignedIn() {
  await renderRouteTree(probeTree)
  useAuthStore.getState().setAccessToken('stale-token')
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
  vi.stubGlobal('jest', {
    advanceTimersByTime: (ms: number) => vi.advanceTimersByTime(ms),
  })
  setRefreshRetryDelayForTest(REFRESH_RETRY_DELAY_MS)
  return userEvent.setup({
    advanceTimers: (ms) => vi.advanceTimersByTime(ms),
  })
}

/** 재발급을 시작해 첫 거절을 받고 재시도 타이머가 걸린 순간까지 간다. */
async function startRefreshUntilWaiting() {
  const tracked = track(refreshSession())
  await flushUntil(() => vi.getTimerCount() > 0)
  expect(vi.getTimerCount()).toBe(1)
  return tracked
}

afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
})

describe('로그아웃·탈퇴와 재발급 재시도', () => {
  it('#12 로그아웃이 대기를 끊음 — 재시도를 기다리는 동안 logout()하면 재발급 1건으로 끝나 rejected이고 /auth/logout은 1건이다', async () => {
    const counts = givenServer()
    const user = await renderSignedIn()
    const refresh = await startRefreshUntilWaiting()

    await user.click(screen.getByRole('button', { name: '로그아웃' }))
    // 시계를 움직이지 않는다 — 끊기지 않았다면 0.3초 대기에 걸려 결과가 나오지 않는다.
    await flushUntil(() => refresh.outcome !== undefined && counts.logout === 1)

    expect(refresh.outcome).toStrictEqual({ status: 'rejected' })
    expect(useAuthStore.getState().accessToken).toBeNull()
    expect(counts.logout).toBe(1)

    await vi.advanceTimersByTimeAsync(1000)
    expect(counts.refresh).toBe(1)
  })

  it('#13 탈퇴가 대기를 끊음 — 재시도를 기다리는 동안 withdraw()하면 재발급 1건으로 끝나고 DELETE /auth/me는 1건이다', async () => {
    const counts = givenServer()
    const user = await renderSignedIn()
    const refresh = await startRefreshUntilWaiting()

    await user.click(screen.getByRole('button', { name: '탈퇴' }))
    await flushUntil(
      () => refresh.outcome !== undefined && counts.withdraw === 1,
    )

    expect(refresh.outcome).toStrictEqual({ status: 'rejected' })
    expect(counts.withdraw).toBe(1)

    await vi.advanceTimersByTimeAsync(1000)
    expect(counts.refresh).toBe(1)
  })

  it('#14 취소 표시가 남지 않음 — 기다리는 재시도가 없을 때 logout()한 뒤의 다음 재발급은 401 → 200에서 2건으로 renewed다', async () => {
    const counts = givenServer()
    const user = await renderSignedIn()

    await user.click(screen.getByRole('button', { name: '로그아웃' }))
    await flushUntil(() => counts.logout === 1)
    expect(counts.logout).toBe(1)

    const refresh = await startRefreshUntilWaiting()
    await vi.advanceTimersByTimeAsync(REFRESH_RETRY_DELAY_MS)
    await flushUntil(() => refresh.outcome !== undefined)

    expect(refresh.outcome).toStrictEqual({ status: 'renewed' })
    expect(counts.refresh).toBe(2)
  })
})
