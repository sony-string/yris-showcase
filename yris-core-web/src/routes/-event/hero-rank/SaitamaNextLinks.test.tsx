import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { Outlet, createRootRoute, createRoute } from '@tanstack/react-router'
import { beforeAll, describe, expect, it } from 'vitest'
import ko from '@/locales/ko.json'
import { readCreateDraft } from '@/lib/cowatch-create-draft'
import {
  addMockShowcaseTitles,
  mockCowatchTitles,
} from '@/mocks/cowatch-catalog'
import { renderRouteTree } from '@/test/test-utils'
import { SaitamaCompare } from './SaitamaCompare'
import { SaitamaNextLinks } from './SaitamaNextLinks'

// 원펀맨은 같이보기 목의 둘러보기 작품에 들어 있다 — 이 파일에서만 더한다(모듈 상태는 파일마다 따로다).
beforeAll(() => {
  addMockShowcaseTitles()
})

/** 결과 화면 대신 사이타마 비교 카드만 띄우고, 링크가 가는 두 자리(가이드·같이보기 로비)는 빈 화면으로 둔다. */
function buildTree() {
  const rootRoute = createRootRoute({ component: Outlet })
  const result = createRoute({
    getParentRoute: () => rootRoute,
    path: '/',
    component: () => (
      <SaitamaCompare total={74.3}>
        <SaitamaNextLinks animeId={12} resultType="C" />
      </SaitamaCompare>
    ),
  })
  const lobby = createRoute({
    getParentRoute: () => rootRoute,
    path: '/cowatch',
    component: () => <p>같이보기 로비</p>,
  })
  const guide = createRoute({
    getParentRoute: () => rootRoute,
    path: '/anime/$animeId/guide/$season/$episode',
    component: () => <p>가이드</p>,
  })
  return rootRoute.addChildren([result, lobby, guide])
}

describe('사이타마 비교 카드의 다음 이야기', () => {
  it('『원펀맨』 1화 가이드 버튼이 있고, 같이보기를 누르면 원펀맨을 골라 둔 채 방 만들기 창으로 간다', async () => {
    const user = userEvent.setup()
    const { router, queryClient } = await renderRouteTree(buildTree())

    expect(
      screen.getByRole('link', {
        name: new RegExp(ko['event.heroRank.saitama.toGuide']),
      }),
    ).toHaveAttribute('href', '/anime/12/guide/1/1')

    // 같이보기 작품 목록에서 원펀맨을 찾아 둘 때까지 기다린다.
    await waitFor(() => expect(queryClient.isFetching()).toBe(0))
    await user.click(
      screen.getByRole('link', {
        name: new RegExp(ko['event.heroRank.saitama.toCowatch']),
      }),
    )

    await screen.findByText('같이보기 로비')
    expect(router.state.location.pathname).toBe('/cowatch')
    expect(router.state.location.search).toEqual({ create: 1 })
    const onePunchMan = mockCowatchTitles().find(
      (title) => title.animeId === 12,
    )
    expect(readCreateDraft()?.cowatchTitleId).toBe(onePunchMan?.cowatchTitleId)
  })
})
