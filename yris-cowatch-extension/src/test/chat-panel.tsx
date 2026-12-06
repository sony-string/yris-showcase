import { act, render, screen, waitFor } from '@testing-library/react'
import { expect, type Mock } from 'vitest'
import { BlockStoreProvider } from '@/components/chat/BlockStoreProvider'
import { PanelBody } from '@/components/PanelBody'
import type { ApiFetchInit } from '@/lib/api-fetch'
import { startRoomModule } from '@/lib/room/room-state'
import { RealtimeProvider } from '@/realtime/react'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import { createFakeRealtime } from '@/test/fake-realtime'
import type { Account } from '@/schemas/account'
import { roomSnapshot, signedIn, writeAccount } from '@/test/render-panel'

/**
 * 채팅 화면 C 케이스 공용 — 가짜 연결 + 길을 나눈 `apiFetch` 대역으로 P01(PanelBody)을 띄운다.
 * 패널처럼 `BlockStoreProvider`가 본문을 감싼다. `apiFetch` 모의는 각 시험 파일이 `vi.mock`으로 건다.
 */

export const ME = 'user-me'
export const BASE_MS = Date.parse('2026-09-28T12:00:00Z')

/** n번째 메시지 ID — 앞 48비트는 BASE_MS + n초. */
export const mid = (n: number) =>
  `m_${(BASE_MS + n * 1000).toString(16).padStart(12, '0')}${n.toString(16).padStart(20, '0')}`

/** 실시간 원소(계약 1-2) — `c`는 요청 ID, `f`는 처리 상태. */
export const wire = (
  n: number,
  user: string,
  nick: string,
  text: string,
  extra: { c?: string; f?: string } = {},
) => ({ i: mid(n), u: user, n: nick, k: '000173', b: text, ...extra })

type Reply = Response | Promise<Response>

/** 경로별 응답. 빠진 길은 성공 기본값이다. */
export interface ChatRoutes {
  messages?: (roomId: string) => Reply
  /** 방 스냅샷 `GET /v1/rooms/{roomId}` — 시청자 목록이 읽는다. */
  room?: (roomId: string) => Reply
  blocked?: () => Reply
  block?: (userId: string) => Reply
  cleanbot?: () => Reply
  saveCleanbot?: (enabled: boolean) => Reply
  report?: (body: unknown) => Reply
  kick?: (body: unknown) => Reply
  /** 방 설정 `GET /v1/rooms/{roomId}/chat-settings`(SPEC-FDH-237-join-ui). */
  roomSettings?: () => Reply
  saveRoomSettings?: (joinNotice: boolean) => Reply
}

const ok = () => new Response(null, { status: 200 })

export function routeApi(apiFetch: Mock, routes: ChatRoutes = {}) {
  apiFetch.mockImplementation(
    async (_target: string, path: string, init: ApiFetchInit = {}) => {
      const method = init.method ?? 'GET'
      const room = /^\/v1\/rooms\/([^/]+)\/messages$/.exec(path)
      if (room?.[1])
        return routes.messages?.(room[1]) ?? Response.json({ messages: [] })
      if (/^\/v1\/rooms\/[^/]+\/chat-settings$/.test(path)) {
        if (method !== 'PUT')
          return routes.roomSettings?.() ?? Response.json({ joinNotice: true })
        const { joinNotice } = JSON.parse(String(init.body)) as {
          joinNotice: boolean
        }
        return (
          routes.saveRoomSettings?.(joinNotice) ?? Response.json({ joinNotice })
        )
      }
      const snapshot = /^\/v1\/rooms\/([^/]+)$/.exec(path)
      if (snapshot?.[1] && method === 'GET')
        return (
          routes.room?.(snapshot[1]) ??
          Response.json({
            roomId: snapshot[1],
            host: { userId: 'user-host', nickname: '방장', nicknameCode: null },
            members: [],
          })
        )
      if (path === '/v1/blocked-users')
        return routes.blocked?.() ?? Response.json({ userIds: [] })
      if (path.startsWith('/v1/blocked-users/'))
        return routes.block?.(path.split('/').pop() ?? '') ?? ok()
      if (path === '/v1/chat/settings/cleanbot') {
        if (method !== 'PUT')
          return routes.cleanbot?.() ?? Response.json({ enabled: true })
        const { enabled } = JSON.parse(String(init.body)) as {
          enabled: boolean
        }
        return routes.saveCleanbot?.(enabled) ?? Response.json({ enabled })
      }
      if (path.endsWith('/reports'))
        return routes.report?.(JSON.parse(String(init.body))) ?? ok()
      if (/^\/v1\/rooms\/[^/]+\/kick$/.test(path))
        return routes.kick?.(JSON.parse(String(init.body))) ?? ok()
      throw new Error(`길이 없는 요청: ${method} ${path}`)
    },
  )
}

/** 직접 풀어 주는 응답 — 「요청 중」 상태를 붙잡아 볼 때. */
export function deferred() {
  let resolve!: (response: Response) => void
  const promise = new Promise<Response>((done) => {
    resolve = done
  })
  return { promise, resolve }
}

/** 방 하나를 연다. `host`는 입장 스냅샷의 방장 userId(기본은 다른 사람). */
export function arrangeRoom(roomId = 'R', host = 'user-host') {
  const rooms = useOpenRoomsStore.getState()
  rooms.markPicked()
  rooms.show(roomId)
  rooms.setSnapshot(
    roomId,
    roomSnapshot(roomId, '프리렌 3화', 3, {
      status: 'LIVE',
      host: { userId: host, nickname: '방장', nicknameCode: '000001' },
      hostVersion: 1,
      members: [{ userId: ME, nickname: '하늘', nicknameCode: '007781' }],
      memberVersion: 1,
      episodeRange: { start: { cowatchEpisodeId: 4127 } },
    }),
  )
}

/**
 * 패널을 띄운다. `ready: false`면 방 연결을 `ready`로 올리기 전에 돌려준다. `account`의 기본은 회원 나(ME)다
 * — 비회원은 `guest(ME)`.
 */
export async function mountChat(
  apiFetch: Mock,
  routes: ChatRoutes = {},
  {
    ready = true,
    host = 'user-host',
    account = signedIn(ME),
  }: { ready?: boolean; host?: string; account?: Account } = {},
) {
  await writeAccount(account)
  arrangeRoom('R', host)
  routeApi(apiFetch, routes)
  const fake = createFakeRealtime()
  // 패널 시작(usePanelStartup)처럼 ext-room 방 상태를 같은 연결로 띄운다 — 방장 여부(amHost)를 여기서 읽는다.
  startRoomModule(fake.connection)
  render(
    <RealtimeProvider connection={fake.connection}>
      <BlockStoreProvider>
        <PanelBody />
      </BlockStoreProvider>
    </RealtimeProvider>,
  )
  if (!ready) return fake
  await screen.findByRole('log')
  await becomeReady(apiFetch, fake)
  return fake
}

/** 방 연결을 `ready`로 올리고 최근 메시지 조회가 반영될 때까지 기다린다. */
export async function becomeReady(
  apiFetch: Mock,
  fake: ReturnType<typeof createFakeRealtime>,
  roomId = 'R',
) {
  act(() => fake.setRoom(roomId, 'ready'))
  await waitFor(() =>
    expect(apiFetch).toHaveBeenCalledWith(
      'cowatch',
      `/v1/rooms/${roomId}/messages`,
    ),
  )
  // 조회가 반영돼 구독 버퍼가 풀릴 때까지
  await act(async () => {})
}

/** 몇 번 불렸나 — 방법·경로로 센다. */
export const callsTo = (apiFetch: Mock, path: string, method = 'GET') =>
  apiFetch.mock.calls.filter(
    ([, p, init]) =>
      p === path &&
      ((init as ApiFetchInit | undefined)?.method ?? 'GET') === method,
  ).length

/** 그 길로 보낸 JSON 본문 — 보낸 순서대로. */
export const bodiesTo = (apiFetch: Mock, path: string, method: string) =>
  apiFetch.mock.calls
    .filter(
      ([, p, init]) =>
        p === path && (init as ApiFetchInit | undefined)?.method === method,
    )
    .map(([, , init]) => JSON.parse(String((init as ApiFetchInit).body)))

export const input = () =>
  screen.getByRole<HTMLInputElement>('textbox', { name: '메시지 보내기' })
export const log = () => screen.getByRole('log')
