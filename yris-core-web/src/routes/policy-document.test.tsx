import { afterEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { renderApp } from '@/test/test-utils'
import ko from '@/locales/ko.json'
import en from '@/locales/en.json'

/**
 * 정책 문서 페이지 — SPEC-FDH-28-auth-fe §4 케이스 26~30.
 *
 * **본문은 서버 저작 텍스트**라 번들에 없다(D-43) — 조회 키에 표시 언어를 실어 받는다.
 * 그래서 이 파일의 단언은 문구 상수가 아니라 목이 심은 본문을 참조한다.
 */

const policyRequests: string[] = []

server.events.on('request:start', ({ request }) => {
  if (request.url.includes('/v1/policies/')) policyRequests.push(request.url)
})

afterEach(() => {
  policyRequests.length = 0
})

describe('정책 문서 열람', () => {
  it('비로그인으로 푸터 링크를 눌러 개인정보처리방침을 연다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/' })

    const footer = screen.getByRole('contentinfo')
    await user.click(
      within(footer).getByRole('link', { name: ko['footer.privacyPolicy'] }),
    )

    await waitFor(() => {
      expect(router.state.location.pathname).toBe('/policies/privacy-policy')
    })
    expect(
      await screen.findByRole('heading', { name: ko['policy.privacy.name'] }),
    ).toBeVisible()
    // 본문·버전·발행일이 함께 렌더된다.
    expect(await screen.findByText(/개인정보처리방침 본문/)).toBeVisible()
    expect(screen.getByText(/^v3 ·/)).toBeVisible()
  })

  it('푸터의 이용약관 링크로 이용약관 페이지를 연다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/' })

    const footer = screen.getByRole('contentinfo')
    await user.click(
      within(footer).getByRole('link', { name: ko['policy.terms.name'] }),
    )

    await waitFor(() => {
      expect(router.state.location.pathname).toBe('/policies/terms')
    })
    expect(await screen.findByText(/이용약관 본문/)).toBeVisible()
  })

  it('표시 언어가 영어면 영어 본문을 조회한다', async () => {
    await renderApp({
      initialPath: '/policies/privacy-policy',
      language: 'en',
    })

    expect(await screen.findByText(/Privacy Policy body/)).toBeVisible()
    // 조회 키가 갈리는 근거가 `?lang=`이다 — 요청에 실제로 실렸는지 본다(D-53).
    await waitFor(() => {
      expect(policyRequests.some((url) => url.includes('lang=en'))).toBe(true)
    })
    expect(policyRequests.some((url) => url.includes('lang=ko'))).toBe(false)
  })

  it('표시 언어를 바꾸면 본문을 다시 받아 오고 그동안 이전 언어 본문이 남지 않는다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/policies/privacy-policy', language: 'ko' })
    expect(await screen.findByText(/개인정보처리방침 본문/)).toBeVisible()

    // 두 번째 조회를 붙잡아 "전환 즉시 로딩" 구간을 실재하게 만든다.
    let releaseSecond!: () => void
    const gate = new Promise<void>((resolve) => {
      releaseSecond = resolve
    })
    server.use(
      http.get('*/v1/policies/:slug', async () => {
        await gate
        return HttpResponse.json({
          slug: 'privacy-policy',
          version: 3,
          publishedAt: '2026-07-01T00:00:00Z',
          lang: 'en',
          body: 'Privacy Policy body (initial stub).',
        })
      }),
    )

    await user.selectOptions(screen.getByLabelText(ko['nav.language']), 'en')

    // 전환 즉시 로딩으로 떨어지고 이전 언어 본문은 화면에 없다(SC-7).
    expect(await screen.findByText(en['common.loading'])).toBeVisible()
    expect(screen.queryByText(/개인정보처리방침 본문/)).not.toBeInTheDocument()

    releaseSecond()

    expect(await screen.findByText(/Privacy Policy body/)).toBeVisible()
  })

  it('없는 문서를 열면 문서 없음 화면을 보여 준다', async () => {
    server.use(
      http.get('*/v1/policies/:slug', () =>
        HttpResponse.json(
          {
            type: 'policy-not-found',
            title: 'policy-not-found',
            status: 404,
            instance: '/mock',
          },
          { status: 404 },
        ),
      ),
    )

    await renderApp({ initialPath: '/policies/terms' })

    expect(await screen.findByText(ko['policy.notFound'])).toBeVisible()
  })
})

describe('동의 모달의 문서 링크', () => {
  it('보기 링크는 새 탭으로 열려 모달과 체크 상태를 유지한다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/?auth=consent_required' })
    await screen.findByRole('dialog')

    const privacyCheckbox = screen.getByRole('checkbox', {
      name: (name) => name.startsWith(ko['auth.consent.item.privacy']),
    })
    await user.click(privacyCheckbox)

    // 모달 안으로 범위를 좁힌다 — 화면에는 푸터·큐레이션의 링크도 함께 떠 있다.
    const viewLink = within(screen.getByRole('dialog')).getByRole('link', {
      name: `${ko['policy.privacy.name']} ${ko['common.view']}`,
    })
    // 새 탭이라 현재 문서가 이동하지 않는다 — 그래서 티켓 상태와 체크가 살아남는다(케이스 27).
    expect(viewLink).toHaveAttribute('target', '_blank')
    expect(viewLink).toHaveAttribute('rel', 'noopener')
    expect(viewLink).toHaveAttribute('href', '/policies/privacy-policy')

    expect(screen.getByRole('dialog')).toBeVisible()
    expect(privacyCheckbox).toBeChecked()
  })
})
