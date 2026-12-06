import { describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { renderApp } from '@/test/test-utils'
import { useAuthStore } from '@/stores/auth-store'
import ko from '@/locales/ko.json'

/**
 * 고객센터 진입점 다섯과 로그인 복귀.
 *
 * 창구가 아무리 잘 되어 있어도 **닿는 길**이 없으면 쓰이지 않는다. 다섯 자리는 저마다 다른
 * 상황에서 문의가 떠오르는 지점이라 어느 하나도 다른 것으로 대신되지 않는다: 푸터(아무 화면),
 * 계정 메뉴(로그인 사용자), 작품 목록 제목 줄(둘러보는 중), 검색 결과 없음(찾다 못 찾음),
 * 가이드(읽다가 오류 발견 — 신고 모달 테스트가 따로 본다).
 */

function givenSignedIn() {
  setMockSignedIn(true)
  useAuthStore.getState().setAccessToken('test-access-token')
}

/** 빈 목록 응답 — 검색 결과 없음 자리를 세우는 유일한 조건이다. */
function givenNoSearchResults() {
  server.use(http.get('*/v1/anime', () => HttpResponse.json({ items: [] })))
}

describe('진입점', () => {
  it('푸터의 문의하기로 고객센터에 닿는다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/' })

    await user.click(
      within(screen.getByRole('contentinfo')).getByRole('link', {
        name: ko['footer.contact'],
      }),
    )

    await waitFor(() => expect(router.state.location.pathname).toBe('/support'))
  })

  // 로그아웃은 메뉴를 끝내는 동작이라 늘 끝이다 — 고객센터는 그 앞에 들어간다.
  it('계정 메뉴는 프로필·고객센터·로그아웃 순이고 고객센터가 창구로 간다', async () => {
    givenSignedIn()
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/' })

    // 계정 트리거의 접근 가능 이름은 OAuth 이름이 아니라 닉네임이다(FDH-248 · SPEC-FDH-128-fe §3.7).
    await user.click(await screen.findByRole('button', { name: 'meowing' }))

    const items = screen.getAllByRole('menuitem')
    expect(items.map((item) => item.textContent)).toEqual([
      ko['profile.title'],
      ko['account.support'],
      ko['account.logout'],
    ])

    await user.click(
      screen.getByRole('menuitem', { name: ko['account.support'] }),
    )
    await waitFor(() => expect(router.state.location.pathname).toBe('/support'))
  })

  it('작품 목록 제목 줄의 요청 버튼이 작품 추가 요청 폼을 연다', async () => {
    givenSignedIn()
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/anime' })

    await user.click(
      await screen.findByRole('button', { name: ko['anime.request.cta'] }),
    )

    await waitFor(() => expect(router.state.location.pathname).toBe('/support'))
    expect(router.state.location.search).toEqual({ category: 'anime-request' })
    expect(
      await screen.findByRole('textbox', {
        name: new RegExp(`^${ko['support.field.requestedAnimeTitle']}`),
      }),
    ).toBeInTheDocument()
  })

  it('검색 결과가 없으면 검색어와 함께 요청을 권하고, 그 검색어가 폼에 실린다', async () => {
    givenSignedIn()
    givenNoSearchResults()
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/anime?q=원피스' })

    expect(
      await screen.findByText(
        ko['anime.search.emptyWithQuery'].replace('{{q}}', '원피스'),
      ),
    ).toBeInTheDocument()
    expect(screen.getByText(ko['anime.search.requestHint'])).toBeInTheDocument()

    await user.click(
      screen.getByRole('button', { name: ko['anime.search.requestCta'] }),
    )

    await waitFor(() => expect(router.state.location.pathname).toBe('/support'))
    expect(
      await screen.findByRole('textbox', {
        name: new RegExp(`^${ko['support.field.requestedAnimeTitle']}`),
      }),
    ).toHaveValue('원피스')
    // 검색어는 폼을 여는 데 한 번 쓰이고 주소에서 걷힌다 — 남겨 두면 다른 창구에 들렀다 돌아올
    // 때마다 사용자가 고쳐 쓴 작품명이 검색어로 되돌아간다.
    await waitFor(() => {
      expect(router.state.location.search).toEqual({
        category: 'anime-request',
      })
    })
  })

  // 창구가 전부 열려 있다 — 찾았는데 없다는 순간에 로그인을 요구하면 요청을 잃는다.
  it('비로그인도 작품 추가 요청을 누르면 요청 폼으로 바로 간다', async () => {
    useAuthStore.getState().clear()
    givenNoSearchResults()
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/anime?q=원피스' })

    await user.click(
      await screen.findByRole('button', { name: ko['anime.request.cta'] }),
    )

    await waitFor(() => expect(router.state.location.pathname).toBe('/support'))
    expect(router.state.location.search).toEqual({ category: 'anime-request' })
  })

  // 지우기를 결과 없음 상자에 두면 그 상자가 사라진 뒤에는 지울 방법이 화면에서 없어진다.
  it('검색어 지우기는 입력칸 안에 있고 결과 없음 상자에는 없다', async () => {
    givenNoSearchResults()
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/anime?q=원피스' })

    await screen.findByText(
      ko['anime.search.emptyWithQuery'].replace('{{q}}', '원피스'),
    )
    const input = screen.getByRole('searchbox', {
      name: ko['anime.search.label'],
    })
    // 지우기는 하나뿐이고, 그 하나가 입력칸 안에 있다.
    const clears = screen.getAllByRole('button', {
      name: ko['anime.search.clear'],
    })
    expect(clears).toHaveLength(1)
    expect(input.parentElement?.contains(clears[0])).toBe(true)

    await user.click(clears[0])

    await waitFor(() => expect(router.state.location.search).toEqual({}))
    expect(input).toHaveValue('')
  })
})
