import { beforeAll, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { MOCK_ROOM_R1_ID } from '@/mocks/cowatch-rooms'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import { lobbyPage, roomSummary } from '@/test/cowatch-fixtures'
import { setUserAgentData } from '@/test/fake-extension'
import { setMatchingMediaQueries } from '@/test/match-media'
import { BANNER_WIDE_QUERY } from './-MainBanner/MainBannerCarousel'
import ko from '@/locales/ko.json'

/**
 * 메인 공지 배너 방 장(lg 이상 큰 카드) → 방 주소 모달.
 *
 * 로그인 사용자 흐름이라 비회원 흐름이 모인 메인 배너 파일과 나눠 둔다 — 앞 테스트가 남긴 비회원 부팅
 * 재발급의 늦은 응답이 이 테스트의 세션을 비우는 경합을 피한다.
 */

// 테스트 도중 같이보기 라우트로 옮겨 간다 — 그 청크의 첫 로드를 테스트 대기 밖에서 끝낸다.
beforeAll(async () => {
  await preloadCowatchRoutes()
})

describe('메인 배너 방 장 링크', () => {
  it('메인 배너 방 장의 큰 카드를 누르면 방 주소로 이동해 로비 위 방 모달을 연다', async () => {
    const user = userEvent.setup()
    setUserAgentData()
    setMockSignedIn(true)
    server.use(
      http.get('*/v1/visitors/rooms', () =>
        HttpResponse.json(
          lobbyPage([
            roomSummary({ roomId: MOCK_ROOM_R1_ID, title: '공개방 1' }),
          ]),
        ),
      ),
    )
    setMatchingMediaQueries([BANNER_WIDE_QUERY])
    const { router } = await renderApp({ initialPath: '/' })
    const banner = await screen.findByRole('region', {
      name: ko['mainBanner.label'],
    })
    const bigCard = await within(banner).findByRole('link', {
      name: '공개방 1',
    })

    await user.click(bigCard)

    await waitFor(() =>
      expect(router.state.location.pathname).toBe(
        `/cowatch/rooms/${MOCK_ROOM_R1_ID}`,
      ),
    )
    expect(
      await screen.findByRole('button', { name: ko['cowatch.room.join'] }),
    ).toBeInTheDocument()
  })
})
