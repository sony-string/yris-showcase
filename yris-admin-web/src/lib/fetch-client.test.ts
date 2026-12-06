import { afterEach, describe, expect, it, vi } from 'vitest'
import { QueryClient } from '@tanstack/react-query'
import type { AnyRouter } from '@tanstack/react-router'
import { HttpResponse, http } from 'msw'
import { z } from 'zod'
import { server } from '@/mocks/server'
import { setSessionEndTarget } from './session-end'
import { apiRequest, apiSend } from './fetch-client'

/**
 * 공용 fetch 래퍼의 401 처리 (SPEC-FDH-133-auth-fe §4 케이스 38~40).
 *
 * 제외 두 요청은 화면에서 구분이 안 된다 — 로그인 실패도 세션 조회 실패도 결국 `/login`에
 * 서기 때문이다. 그래서 여기서 래퍼를 직접 세워 이동이 일어났는지를 본다.
 */

function unauthenticated() {
  return HttpResponse.json(
    { type: 'unauthenticated', status: 401, detail: 'no valid session' },
    { status: 401 },
  )
}

/** 세션 종료가 손댈 자리를 가짜로 세운다 — 이동 여부와 캐시 상태만 관측한다. */
function stubSessionEndTarget() {
  const navigationList: unknown[] = []
  const queryClient = new QueryClient()
  queryClient.setQueryData(['admin-session'], { accountId: 'admin-example' })

  setSessionEndTarget({
    queryClient,
    router: {
      navigate: (options: unknown) => {
        navigationList.push(options)
        return Promise.resolve()
      },
    } as unknown as AnyRouter,
  })

  return { navigationList, queryClient }
}

afterEach(() => {
  setSessionEndTarget(null)
})

describe('apiRequest', () => {
  it('보호 요청이 401 을 받으면 쿼리 캐시를 비우고 로그인 화면으로 보낸다', async () => {
    server.use(http.get('*/v1/anime', () => unauthenticated()))
    const { navigationList, queryClient } = stubSessionEndTarget()

    await expect(
      apiRequest('/v1/anime', { schema: z.unknown() }),
    ).rejects.toThrow()

    await vi.waitFor(() => {
      expect(navigationList).toStrictEqual([{ to: '/login' }])
    })
    expect(queryClient.getQueryData(['admin-session'])).toBeUndefined()
  })

  it('로그인 요청의 401 은 세션 종료를 부르지 않는다', async () => {
    server.use(
      http.post('*/auth/login', () =>
        HttpResponse.json(
          { type: 'invalid-credentials', status: 401, detail: 'nope' },
          { status: 401 },
        ),
      ),
    )
    const { navigationList, queryClient } = stubSessionEndTarget()

    await expect(
      apiRequest('/auth/login', {
        method: 'POST',
        body: { id: 'admin-example', password: 'wrong' },
        schema: z.unknown(),
      }),
    ).rejects.toThrow()

    expect(navigationList).toStrictEqual([])
    expect(queryClient.getQueryData(['admin-session'])).toStrictEqual({
      accountId: 'admin-example',
    })
  })

  it('세션 조회의 401 은 세션 종료를 부르지 않는다 — 이동은 가드 몫이다', async () => {
    server.use(http.get('*/auth/session', () => unauthenticated()))
    const { navigationList, queryClient } = stubSessionEndTarget()

    await expect(
      apiRequest('/auth/session', { schema: z.unknown() }),
    ).rejects.toThrow()

    expect(navigationList).toStrictEqual([])
    expect(queryClient.getQueryData(['admin-session'])).toStrictEqual({
      accountId: 'admin-example',
    })
  })
})

/**
 * 본문 형식 처리 (SPEC-FDH-135-form §6·§7 작업 0).
 *
 * 커버 업로드가 이 래퍼를 타면서 «JSON만 보낸다»는 전제가 깨졌다. 두 실수 모두 서버에서는
 * «`file` 파트를 못 찾음»으로만 보여 원인이 이 파일에 있다는 것이 드러나지 않는다.
 */
describe('본문 직렬화', () => {
  function captureRequest(path: string) {
    const captured: { contentType: string | null; body: string }[] = []
    server.use(
      http.all(`*${path}`, async ({ request }) => {
        captured.push({
          contentType: request.headers.get('Content-Type'),
          body: await request.text(),
        })
        return HttpResponse.json({})
      }),
    )
    return captured
  }

  it('JSON 본문에는 형식 헤더가 붙고 문자열로 직렬화된다', async () => {
    const captured = captureRequest('/v1/anime/7/registration')

    await apiSend('/v1/anime/7/registration', {
      method: 'PUT',
      body: { wikiEntrypoint: 'onepiece.fandom.com' },
    })

    expect(captured[0].contentType).toBe('application/json')
    expect(captured[0].body).toBe('{"wikiEntrypoint":"onepiece.fandom.com"}')
  })

  it('FormData 본문에는 형식 헤더를 붙이지 않는다 — boundary는 브라우저가 채운다', async () => {
    const captured = captureRequest('/v1/anime/7/cover')
    const form = new FormData()
    form.append(
      'file',
      new File([new Uint8Array([1, 2, 3])], 'cover.png', { type: 'image/png' }),
    )

    await apiSend('/v1/anime/7/cover', { method: 'POST', body: form })

    // 우리가 붙이지 않았다는 확인이다 — 브라우저가 채운 boundary가 여기 실려 있다.
    expect(captured[0].contentType).toMatch(/^multipart\/form-data; boundary=/)
    expect(captured[0].body).not.toBe('[object FormData]')
    // 파트 이름이 서버가 찾는 `file` 그대로여야 한다 — 뭉개지면 여기서 사라진다.
    expect(captured[0].body).toContain('name="file"')
  })

  it('DELETE는 본문도 형식 헤더도 없이 나간다', async () => {
    const captured = captureRequest('/v1/anime/7')

    await apiSend('/v1/anime/7', { method: 'DELETE' })

    expect(captured[0].contentType).toBeNull()
    expect(captured[0].body).toBe('')
  })
})
