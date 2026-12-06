import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createRoute, type AnyRoute } from '@tanstack/react-router'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { MOCK_ROOM_R1_ID, MOCK_ROOM_R2_ID } from '@/mocks/cowatch-rooms'
import { routeTree } from '@/routeTree.gen'
import { renderRouteTree } from '@/test/test-utils'
import { givenReadyExtension, sentOfType } from '@/test/fake-extension'
import { useExtensionProbe } from '@/hooks/use-extension-probe'
import { useRoomJoin } from '@/hooks/use-room-join'
import ko from '@/locales/ko.json'

/**
 * 로비 밖 화면(확장 복귀 화면)이 부르는 참여 — 그 화면은 확장 스토리가 만들므로 같은 훅을 부르는
 * 시험용 라우트를 실제 라우트 트리에 붙여 본다.
 */

function ExternalJoinScreen() {
  const probe = useExtensionProbe()
  const { join } = useRoomJoin(probe.awaitResult)
  return (
    <>
      <button
        type="button"
        onClick={() =>
          join({ roomId: MOCK_ROOM_R1_ID, visibility: 'PUBLIC' }, 'external')
        }
      >
        공개방으로 입장
      </button>
      <button
        type="button"
        onClick={() =>
          join({ roomId: MOCK_ROOM_R2_ID, visibility: 'PRIVATE' }, 'external')
        }
      >
        비번방으로 입장
      </button>
    </>
  )
}

const externalRoute = createRoute({
  getParentRoute: () => routeTree,
  path: '/external-join-test',
  component: ExternalJoinScreen,
})
const treeWithExternal = routeTree.addChildren({
  ...(routeTree.children as unknown as Record<string, AnyRoute>),
  externalRoute,
})

const joinRequests: string[] = []

beforeEach(() => {
  joinRequests.length = 0
  server.events.on('request:start', ({ request }) => {
    if (request.method === 'POST' && request.url.endsWith('/join')) {
      joinRequests.push(request.url)
    }
  })
})

afterEach(() => {
  server.events.removeAllListeners('request:start')
})

async function renderExternal() {
  setMockSignedIn(true)
  givenReadyExtension()
  const rendered = await renderRouteTree(treeWithExternal, {
    initialPath: '/external-join-test',
  })
  return { ...rendered, user: userEvent.setup() }
}

describe('로비 밖 화면의 참여', () => {
  it('공개방이면 입장 1회·넘김 1회 뒤 방 주소 모달의 인계 완료다', async () => {
    const { router, user } = await renderExternal()

    await user.click(screen.getByRole('button', { name: '공개방으로 입장' }))

    await waitFor(() =>
      expect(router.state.location.pathname).toBe(
        `/cowatch/rooms/${MOCK_ROOM_R1_ID}`,
      ),
    )
    expect(
      await screen.findByText(ko['cowatch.handoff.done_NETFLIX']),
    ).toBeInTheDocument()
    expect(joinRequests).toHaveLength(1)
    expect(sentOfType('open-room')).toHaveLength(1)
  })

  it('비번방이면 입장하지 않고 방 주소 모달이 비밀번호를 묻는다', async () => {
    const { router, user } = await renderExternal()

    await user.click(screen.getByRole('button', { name: '비번방으로 입장' }))

    await waitFor(() =>
      expect(router.state.location.pathname).toBe(
        `/cowatch/rooms/${MOCK_ROOM_R2_ID}`,
      ),
    )
    expect(
      await screen.findByLabelText(ko['cowatch.join.password']),
    ).toBeInTheDocument()
    expect(joinRequests).toHaveLength(0)
  })
})
