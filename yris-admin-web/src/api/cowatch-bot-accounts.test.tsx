import { afterEach, describe, expect, it } from 'vitest'
import { renderHook, waitFor } from '@testing-library/react'
import {
  QueryClient,
  QueryClientProvider,
  focusManager,
  onlineManager,
  useQuery,
} from '@tanstack/react-query'
import type { ReactNode } from 'react'
import { http } from 'msw'
import { queryClient as appQueryClient } from '@/lib/query-client'
import { server } from '@/mocks/server'
import { resetCowatchBotMocks } from '@/mocks/cowatch-bot-handlers'
import { problem } from '@/routes/-cowatch-bots/test-support'
import { cowatchBotAccountListQueryOptions } from './cowatch-bot-accounts'

/**
 * 계정 목록 조회 옵션 (SPEC-FDH-336-admin-fe §2 계정 목록 받기, 케이스 9·11).
 *
 * 테스트용 QueryClient는 `retry`를 이미 끄고 있어 화면 테스트만으로는 이 옵션을 확인할 수 없다. 앱 전역
 * 기본값(`lib/query-client.ts`, `retry` 1·포커스/재연결 재조회 켬)을 그대로 쓰는 클라이언트로 GET 수를 센다.
 */

let gets = 0
server.events.on('request:start', ({ request }) => {
  if (
    request.method === 'GET' &&
    new URL(request.url).pathname === '/v1/cowatch-bot-accounts'
  ) {
    gets += 1
  }
})

afterEach(() => {
  focusManager.setFocused(undefined)
  onlineManager.setOnline(true)
  resetCowatchBotMocks()
})

function renderList() {
  gets = 0
  const client = new QueryClient({
    defaultOptions: appQueryClient.getDefaultOptions(),
  })
  const wrapper = ({ children }: { children: ReactNode }) => (
    <QueryClientProvider client={client}>{children}</QueryClientProvider>
  )
  return renderHook(() => useQuery(cowatchBotAccountListQueryOptions()), {
    wrapper,
  })
}

describe('계정 목록 조회 옵션', () => {
  it('옵션 값 — staleTime 0 · retry false · 포커스·재연결 재조회 false', () => {
    expect(cowatchBotAccountListQueryOptions()).toMatchObject({
      queryKey: ['cowatch-bot-accounts'],
      staleTime: 0,
      retry: false,
      refetchOnWindowFocus: false,
      refetchOnReconnect: false,
    })
    // 앱 전역 기본값은 retry 1 — 이 옵션이 그것을 덮어야 한다.
    expect(appQueryClient.getDefaultOptions().queries?.retry).toBe(1)
  })

  it('케이스 9 — 전역 기본값(retry 1) 클라이언트에서도 실패 GET은 1회', async () => {
    server.use(
      http.get('*/v1/cowatch-bot-accounts', () =>
        problem(503, 'upstream-unavailable'),
      ),
    )
    const { result } = renderList()
    await waitFor(() => expect(result.current.isError).toBe(true))
    expect(gets).toBe(1)
  })

  it('케이스 11 — 창 포커스·재연결에 다시 받지 않는다', async () => {
    const { result } = renderList()
    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    expect(gets).toBe(1)
    focusManager.setFocused(false)
    focusManager.setFocused(true)
    onlineManager.setOnline(false)
    onlineManager.setOnline(true)
    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(gets).toBe(1)
  })
})
