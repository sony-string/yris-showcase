import { http, HttpResponse } from 'msw'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import { server } from '@/mocks/server'
import type { Account } from '@/schemas/account'
import type { StoredAuth } from '@/schemas/auth'

type Responder = (request: Request) => Response | Promise<Response>

/**
 * 재발급(`POST /auth/refresh`)을 차례대로 답하게 덮고 받은 요청 수를 센다. 응답이 모자라면 마지막
 * 응답을 되풀이한다.
 */
export function mockRefresh(...responders: Responder[]): { count: number } {
  const calls = { count: 0 }
  server.use(
    http.post('*/auth/refresh', ({ request }) => {
      const responder =
        responders[Math.min(calls.count, responders.length - 1)] ??
        (() => HttpResponse.json({}, { status: 500 }))
      calls.count++
      return responder(request)
    }),
  )
  return calls
}

/** 비회원 토큰 받기(`POST /auth/guest`)를 `mockRefresh`처럼 덮고, 받은 요청을 모은다. */
export function mockGuest(...responders: Responder[]): {
  count: number
  requests: Request[]
} {
  const calls = { count: 0, requests: [] as Request[] }
  server.use(
    http.post('*/auth/guest', ({ request }) => {
      const responder =
        responders[Math.min(calls.count, responders.length - 1)] ??
        (() => HttpResponse.json({}, { status: 500 }))
      calls.count++
      calls.requests.push(request.clone())
      return responder(request)
    }),
  )
  return calls
}

export const refreshOk =
  (accessToken: string): Responder =>
  () =>
    HttpResponse.json({ accessToken })

export const problem =
  (status: number, type: string): Responder =>
  () =>
    HttpResponse.json({ type, title: 'Error', status }, { status })

export async function seedAuth(auth: StoredAuth): Promise<void> {
  await fakeBrowser.storage.session.set({ auth })
}

export async function seedAccount(account: Account): Promise<void> {
  await fakeBrowser.storage.session.set({ account })
}

export async function storedSession(): Promise<{
  auth: unknown
  account: unknown
}> {
  const { auth, account } = await fakeBrowser.storage.session.get([
    'auth',
    'account',
  ])
  return { auth, account }
}
