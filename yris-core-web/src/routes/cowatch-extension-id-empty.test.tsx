import { beforeAll, describe, expect, it, vi } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { setMockSignedIn } from '@/mocks/handlers'
import { getMockCowatchRooms, MOCK_ROOM_R1_ID } from '@/mocks/cowatch-rooms'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import { givenReadyExtension, sentOfType } from '@/test/fake-extension'
import { i18n } from '@/lib/i18n'
import type * as CowatchLaunch from '@/lib/cowatch-launch'

/**
 * 확장 ID가 비어 있는 빌드 — 확인 메시지를 보내지 않고 확장이 없는 것으로 본다.
 *
 * ID는 빌드 상수라 환경 변수 주입으로는 바꿀 수 없어 이 파일에서만 모듈을 덮는다(나머지 값은 원본).
 */

vi.mock('@/lib/cowatch-launch', async (importOriginal) => ({
  ...(await importOriginal<typeof CowatchLaunch>()),
  COWATCH_EXTENSION_ID: '',
}))

// 테스트 도중 같이보기 라우트로 옮겨 간다 — 그 청크의 첫 로드를 테스트 대기 밖에서 끝낸다.
beforeAll(async () => {
  await preloadCowatchRoutes()
})

describe('확장 ID 비어 있음', () => {
  it('확장 ID가 비어 있으면 확인 없이 확장 없음 사유로 설치 안내에 간다', async () => {
    givenReadyExtension()
    setMockSignedIn(true)
    const { router } = await renderApp({ initialPath: '/cowatch' })
    const user = userEvent.setup()
    await screen.findAllByRole('article')
    const r1 = getMockCowatchRooms().find(
      (room) => room.roomId === MOCK_ROOM_R1_ID,
    )

    await user.click(
      screen.getByRole('button', {
        name: i18n.t('cowatch.room.joinLabel', { title: r1?.title }),
      }),
    )

    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/cowatch/install'),
    )
    expect(router.state.location.searchStr).toBe(
      `?room=${MOCK_ROOM_R1_ID}&reason=missing`,
    )
    expect(sentOfType('ping')).toHaveLength(0)
  })
})
