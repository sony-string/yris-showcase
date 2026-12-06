import { beforeAll, describe, expect, it, vi } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import { setMockSignedIn } from '@/mocks/handlers'
import { MOCK_ROOM_R1_ID } from '@/mocks/cowatch-rooms'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import { givenReadyExtension, sentOfType } from '@/test/fake-extension'
import type * as CowatchLaunch from '@/lib/cowatch-launch'
import ko from '@/locales/ko.json'

/**
 * 공개 스위치가 꺼진 배포의 설치 안내 셋(SPEC-FDH-234-web-install §4). 스위치는 이 파일에서만 끈다.
 */

vi.mock('@/lib/cowatch-launch', async (importOriginal) => ({
  ...(await importOriginal<typeof CowatchLaunch>()),
  isCowatchEnabled: () => false,
}))

beforeAll(async () => {
  await preloadCowatchRoutes()
})

describe('공개 스위치 꺼짐', () => {
  // #1
  it.each([
    `/cowatch/install?room=${MOCK_ROOM_R1_ID}&reason=missing`,
    '/cowatch/unsupported?create=1',
    `/cowatch/ended?room=${MOCK_ROOM_R1_ID}`,
  ])('%s를 열면 같이보기로 교체 이동한다', async (path) => {
    givenReadyExtension()
    setMockSignedIn(true)
    const { router } = await renderApp({ initialPath: path })

    await waitFor(() => expect(router.state.location.pathname).toBe('/cowatch'))
    expect(router.history.length).toBe(1)
    expect(
      await screen.findByRole('heading', { name: ko['cowatch.page.title'] }),
    ).toBeVisible()
    expect(sentOfType('ping')).toHaveLength(0)
  })
})
