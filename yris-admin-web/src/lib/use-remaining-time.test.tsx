import type { ReactNode } from 'react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, renderHook } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import { useRemainingTime } from './use-remaining-time'

/**
 * 남은 시간 훅 (SPEC-FDH-133-auth-fe §4 케이스 25~29·31~33).
 *
 * 시각이 걸린 케이스라 타이머를 제어한다(`testing.md` §4).
 */

const ACCOUNT_ID = 'admin-example'
const HOUR_MS = 3_600_000
const MINUTE_MS = 60_000

function createQueryClient(staleTime = 0) {
  return new QueryClient({
    defaultOptions: { queries: { staleTime, retry: false } },
  })
}

function createWrapper(queryClient: QueryClient) {
  return function Wrapper({ children }: { children: ReactNode }) {
    return (
      <QueryClientProvider client={queryClient}>{children}</QueryClientProvider>
    )
  }
}

/** 지금으로부터 `offsetMs` 뒤의 만료 시각. 음수면 이미 지난 시각이다. */
function expiryAfter(offsetMs: number): string {
  return new Date(Date.now() + offsetMs).toISOString()
}

function renderRemainingTime(expiresAt: string, staleTime?: number) {
  const queryClient = createQueryClient(staleTime)
  return {
    queryClient,
    ...renderHook(() => useRemainingTime(expiresAt), {
      wrapper: createWrapper(queryClient),
    }),
  }
}

/** 조회 횟수를 세면서 항상 유효한 세션을 내려 준다 — 클라이언트 시계가 앞선 상황이다. */
function countValidLookups(expiresAt: string) {
  const counter = { value: 0 }
  server.use(
    http.get('*/auth/session', () => {
      counter.value += 1
      return HttpResponse.json({ accountId: ACCOUNT_ID, expiresAt })
    }),
  )
  return counter
}

afterEach(() => {
  vi.useRealTimers()
})

describe('useRemainingTime', () => {
  it('잔여가 23시간 45분 12초면 세션 23시간 45분 남음 으로 표시한다', () => {
    vi.useFakeTimers()

    const { result } = renderRemainingTime(
      expiryAfter(23 * HOUR_MS + 45 * MINUTE_MS + 12_000),
    )

    expect(result.current).toBe('세션 23시간 45분 남음')
  })

  it('잔여가 7분 3초면 시 자리를 생략하고 세션 7분 남음 으로 표시한다', () => {
    vi.useFakeTimers()

    const { result } = renderRemainingTime(expiryAfter(7 * MINUTE_MS + 3_000))

    expect(result.current).toBe('세션 7분 남음')
  })

  it('잔여가 24시간이면 일 단위로 접지 않고 세션 24시간 0분 남음 으로 표시한다', () => {
    vi.useFakeTimers()

    const { result } = renderRemainingTime(expiryAfter(24 * HOUR_MS))

    expect(result.current).toBe('세션 24시간 0분 남음')
  })

  it('화면을 둔 채 1분이 지나면 새로고침 없이 1분 줄어든다', async () => {
    vi.useFakeTimers()
    const { result } = renderRemainingTime(expiryAfter(2 * HOUR_MS))
    expect(result.current).toBe('세션 2시간 0분 남음')

    await act(async () => {
      await vi.advanceTimersByTimeAsync(MINUTE_MS)
    })

    expect(result.current).toBe('세션 1시간 59분 남음')
  })

  it('타이머가 굶었다 재개해도 절대 시각 기준이라 다음 틱에 즉시 교정된다', async () => {
    vi.useFakeTimers()
    const startedAt = Date.now()
    const { result } = renderRemainingTime(
      new Date(startedAt + 2 * HOUR_MS).toISOString(),
    )

    // 탭이 백그라운드로 밀려 틱이 한 번도 못 돈 채 10분이 흘렀다.
    vi.setSystemTime(startedAt + 10 * MINUTE_MS)
    await act(async () => {
      await vi.advanceTimersByTimeAsync(1_000)
    })

    // 경과분을 누적했다면 1초만 줄었을 자리다.
    expect(result.current).toBe('세션 1시간 49분 남음')
  })

  it('만료 시각을 지나도 음수를 그리지 않고 세션 0분 남음 에 고정한다', async () => {
    vi.useFakeTimers()
    countValidLookups(expiryAfter(-5 * MINUTE_MS))

    const { result } = renderRemainingTime(expiryAfter(-5 * MINUTE_MS))
    await act(async () => {
      await vi.advanceTimersByTimeAsync(2_000)
    })

    expect(result.current).toBe('세션 0분 남음')
  })

  it('만료 뒤 서버가 아직 유효하다고 답하면 확인을 5초 간격으로 잇고 초당 폴링하지 않는다', async () => {
    vi.useFakeTimers()
    const expiresAt = expiryAfter(-1_000)
    const lookups = countValidLookups(expiresAt)

    const { result } = renderRemainingTime(expiresAt)
    await act(async () => {
      await vi.advanceTimersByTimeAsync(0)
    })
    expect(lookups.value).toBe(1)

    // 12초 동안 5초 간격이면 2회가 더 붙는다. 초당 폴링이면 열 번을 넘는다.
    await act(async () => {
      await vi.advanceTimersByTimeAsync(12_000)
    })

    expect(lookups.value).toBe(3)
    expect(result.current).toBe('세션 0분 남음')
  })

  it('만료 확인은 staleTime 안이어도 캐시를 읽지 않고 실제 요청을 보낸다', async () => {
    vi.useFakeTimers()
    const expiresAt = expiryAfter(-1_000)
    const lookups = countValidLookups(expiresAt)

    // 방금 채운 캐시는 `staleTime` 60초 안이라 보통은 재조회가 일어나지 않는다.
    const queryClient = createQueryClient(60_000)
    queryClient.setQueryData(['admin-session'], {
      accountId: ACCOUNT_ID,
      expiresAt,
    })

    renderHook(() => useRemainingTime(expiresAt), {
      wrapper: createWrapper(queryClient),
    })
    await act(async () => {
      await vi.advanceTimersByTimeAsync(0)
    })

    expect(lookups.value).toBe(1)
  })
})
