import { beforeEach, describe, expect, it } from 'vitest'
import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { fetchMainPage, mainPageQueryOptions } from '@/api/main-page'
import {
  curationSectionItemsQueryOptions,
  fetchCurationSectionItems,
} from '@/api/curation-sections'
import { NotifySignupForm } from '@/components/NotifySignupForm'
import { i18n } from '@/lib/i18n'
import { readVisitorId, VISITOR_ID_HEADER } from '@/lib/visitor-id'
import { renderApp, renderWithProviders } from '@/test/test-utils'
import { useAuthStore } from '@/stores/auth-store'
import ko from '@/locales/ko.json'

/**
 * 홈 요청 3개(메인·큐레이션 섹션·알림 신청)가 공용 호출 함수를 거쳐 방문자 번호 쿠키를 싣고 받는다.
 *
 * 쿠키 자체는 jsdom·MSW에서 오가지 않는다 — 요청의 `credentials` 모드가 쿠키를 싣는 조건이라
 * 그것을 본다. 번호 사본은 응답 헤더를 적은 결과(`readVisitorId`)로 본다.
 */

const VISITOR_A = '0f9d5b5e-8a51-4c3b-9b7a-2d4f6a1c3e5b'

const EMPTY_MAIN = { guideSections: [], recentlyViewedGuides: [] }

interface Seen {
  credentials: RequestCredentials | null
  authorization: string | null
  url: string
}

function captureInto(seen: Seen[]) {
  return (request: Request) => {
    seen.push({
      credentials: request.credentials,
      authorization: request.headers.get('Authorization'),
      url: request.url,
    })
  }
}

beforeEach(async () => {
  // 폼만 그리는 케이스는 라우터를 띄우지 않아 표시 언어가 앞 테스트에 따라 달라진다.
  await i18n.changeLanguage('ko')
})

describe('홈 요청이 방문자 번호 쿠키를 주고받는다', () => {
  it('메인 요청이 쿠키 모드로 나간다', async () => {
    useAuthStore.getState().clear()
    const seen: Seen[] = []
    const capture = captureInto(seen)
    server.use(
      http.get('*/v1/main', ({ request }) => {
        capture(request)
        return HttpResponse.json(EMPTY_MAIN)
      }),
    )

    await fetchMainPage('ko')

    expect(seen).toHaveLength(1)
    expect(seen[0]?.credentials).toBe('include')
    expect(new URL(seen[0]?.url ?? '').searchParams.get('lang')).toBe('ko')
    expect(seen[0]?.authorization).toBeNull()
  })

  it('메인 응답의 번호를 사본으로 적는다', async () => {
    useAuthStore.getState().clear()
    expect(readVisitorId()).toBeNull()
    server.use(
      http.get('*/v1/main', () =>
        HttpResponse.json(EMPTY_MAIN, {
          headers: { [VISITOR_ID_HEADER]: VISITOR_A },
        }),
      ),
    )

    await fetchMainPage('ko')

    expect(readVisitorId()).toBe(VISITOR_A)
  })

  it('로그인 메인은 토큰을 싣는다', async () => {
    setMockSignedIn(true)
    useAuthStore.getState().setAccessToken('test-access-token')
    const seen: Seen[] = []
    const capture = captureInto(seen)
    server.use(
      http.get('*/v1/main', ({ request }) => {
        capture(request)
        return HttpResponse.json({
          guideSections: [],
          recentlyViewedGuides: [
            { animeId: 1, title: '이어보기 작품', coverAssetUrl: null },
          ],
        })
      }),
    )

    const parsed = await fetchMainPage('ko')

    expect(seen[0]?.authorization).toBe('Bearer test-access-token')
    expect(seen[0]?.credentials).toBe('include')
    expect(parsed.recentlyViewedGuides).toHaveLength(1)
  })

  it('큐레이션 섹션이 쿠키 모드·무토큰으로 나간다', async () => {
    useAuthStore.getState().setAccessToken('test-access-token')
    const seen: Seen[] = []
    const capture = captureInto(seen)
    server.use(
      http.get('*/v1/curation-sections/:slug/items', ({ request }) => {
        capture(request)
        return HttpResponse.json(
          { items: [] },
          { headers: { [VISITOR_ID_HEADER]: VISITOR_A } },
        )
      }),
    )

    await fetchCurationSectionItems('ko', 'now-trending')

    expect(seen[0]?.credentials).toBe('include')
    expect(seen[0]?.authorization).toBeNull()
    expect(readVisitorId()).toBe(VISITOR_A)
  })

  it('알림 신청이 쿠키 모드로 나가고 202를 성공으로 본다', async () => {
    useAuthStore.getState().setAccessToken('test-access-token')
    const seen: Seen[] = []
    const capture = captureInto(seen)
    server.use(
      http.post('*/v1/notify-signups', ({ request }) => {
        capture(request)
        return new HttpResponse(null, { status: 202 })
      }),
    )
    const user = userEvent.setup()
    renderWithProviders(<NotifySignupForm />)

    await user.type(
      screen.getByRole('textbox', { name: ko['notify.form.emailLabel'] }),
      'fan@example.com',
    )
    await user.click(
      screen.getByRole('button', { name: ko['notify.form.submit'] }),
    )

    expect(await screen.findByText(ko['notify.form.success'])).toBeVisible()
    expect(seen).toHaveLength(1)
    expect(seen[0]?.credentials).toBe('include')
    expect(seen[0]?.authorization).toBeNull()
  })

  describe('홈 오류 화면이 그대로다', () => {
    it('메인 500이면 메인 오류 문구를 그린다', async () => {
      useAuthStore.getState().clear()
      server.use(
        http.get('*/v1/main', () => new HttpResponse(null, { status: 500 })),
      )

      await renderApp({ initialPath: '/' })

      const main = screen.getByRole('main')
      expect(await within(main).findByRole('alert')).toHaveTextContent(
        ko['main.error.message'],
      )
    })

    it('섹션 404면 그 섹션의 오류 문구를 그린다', async () => {
      useAuthStore.getState().clear()
      server.use(
        http.get('*/v1/main', () =>
          HttpResponse.json({
            guideSections: [
              {
                slug: 'gone',
                title: '사라진 섹션',
                sectionSubtitle: null,
                displayOrder: 0,
                itemCount: 1,
              },
            ],
            recentlyViewedGuides: [],
          }),
        ),
        http.get(
          '*/v1/curation-sections/:slug/items',
          () => new HttpResponse(null, { status: 404 }),
        ),
      )

      await renderApp({ initialPath: '/' })

      expect(
        await screen.findByText(ko['curation.section.error.message']),
      ).toBeVisible()
    })

    it('알림 신청 429면 신청 오류 문구를 그린다', async () => {
      server.use(
        http.post(
          '*/v1/notify-signups',
          () => new HttpResponse(null, { status: 429 }),
        ),
      )
      const user = userEvent.setup()
      renderWithProviders(<NotifySignupForm />)

      await user.type(
        screen.getByRole('textbox', { name: ko['notify.form.emailLabel'] }),
        'fan@example.com',
      )
      await user.click(
        screen.getByRole('button', { name: ko['notify.form.submit'] }),
      )

      expect(await screen.findByText(ko['notify.form.error'])).toBeVisible()
    })
  })

  it('메인·섹션 캐시 키가 그대로다', () => {
    expect(mainPageQueryOptions('ko').queryKey).toStrictEqual([
      'main-page',
      'ko',
    ])
    expect(curationSectionItemsQueryOptions('ko', 's').queryKey).toStrictEqual([
      'curation-sections',
      'ko',
      's',
    ])
  })
})
