import { onTestFinished, vi, type MockInstance } from 'vitest'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import { playerChannel, type PlayerChannel } from '@/lib/player-channel'
import { FakeRealtime } from '@/lib/room/fake-realtime'
import { startRoomModule } from '@/lib/room/room-state'
import type { Account } from '@/schemas/account'
import type { RoomSnapshot } from '@/schemas/room-snapshot'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import { flushMicrotasks } from '@/test/fake-chrome'
import { signedIn, writeAccount } from '@/test/render-panel'

/**
 * ext-room 시험대(SPEC-FDH-234-ext-room §4 고정값).
 *
 * 방 R(`r_R`, 시작 회차 4127). 민우 U1(방장, `001233`) · 영표 U3(나, `000412`) · 준호 U2(`000077`) ·
 * 의현 U4(`007781`). 스냅샷 `hostVersion` 3, `memberVersion` 52, 넷 다 목록에 있음. 방 S는 두 번째 연 방.
 */

export const R = 'r_R'
export const S = 'r_S'

export const MINWOO = {
  userId: 'U1',
  nickname: '민우',
  nicknameCode: '001233',
  isHost: true,
}
export const YEONGPYO = {
  userId: 'U3',
  nickname: '영표',
  nicknameCode: '000412',
  isHost: false,
}
export const JUNHO = {
  userId: 'U2',
  nickname: '준호',
  nicknameCode: '000077',
  isHost: false,
}
export const UIHYEON = {
  userId: 'U4',
  nickname: '의현',
  nicknameCode: '007781',
  isHost: false,
}
export const NEWCOMER = {
  userId: 'U5',
  nickname: '하늘',
  nicknameCode: '005555',
  isHost: false,
}

type Person = {
  userId: string
  nickname: string | null
  nicknameCode: string | null
}

const hostOf = (person: Person) => ({
  userId: person.userId,
  nickname: person.nickname,
  nicknameCode: person.nicknameCode,
})

/** 계약 4-1 스냅샷 한 벌. */
export function snapshotOf(
  roomId: string,
  overrides: Record<string, unknown> = {},
): RoomSnapshot {
  return {
    roomId,
    title: roomId === R ? '진격거 2기 정주행' : '프리렌 같이 봐요',
    status: 'LIVE',
    visibility: 'PUBLIC',
    anime: {
      cowatchTitleId: 17,
      animeId: 9,
      title: { ko: '진격의 거인', en: 'Attack on Titan' },
      coverAssetUrl: null,
    },
    episodeRange: {
      start: { cowatchEpisodeId: 4127, season: 2, episode: 1 },
      end: { cowatchEpisodeId: 4138, season: 2, episode: 12 },
    },
    host: hostOf(MINWOO),
    hostVersion: 3,
    viewerCount: 4,
    me: { userId: 'U3', isHost: false },
    members: [MINWOO, YEONGPYO, JUNHO, UIHYEON],
    memberVersion: 52,
    createdAt: '2026-09-19T11:58:02Z',
    endedAt: null,
    scheduledStartsAt: null,
    sync: null,
    subscribe: [`/topic/rooms/${roomId}/room`],
    ...overrides,
  }
}

let eventSeq = 0
const envelope = (type: string, roomId: string, payload: object) => ({
  eventId: `e_${++eventSeq}`,
  type,
  roomId,
  at: '2026-10-01T12:00:00Z',
  payload,
})

/** `room.viewer-count` 변화분(계약 4-4). */
export function viewerCount(
  memberVersion: number,
  options: {
    joined?: Person[]
    left?: string[]
    hostUserId?: string
    hostVersion?: number
    roomId?: string
    /** 곧 끝남 마감 시각 — 주면(null 포함) 그 칸을 싣고, 안 주면 칸이 없다. */
    closingAt?: unknown
  } = {},
) {
  return envelope('room.viewer-count', options.roomId ?? R, {
    viewerCount: 4,
    memberVersion,
    hostUserId: options.hostUserId ?? 'U1',
    hostVersion: options.hostVersion ?? 3,
    joined: (options.joined ?? []).map((person) => ({
      ...person,
      isHost: false,
    })),
    left: options.left ?? [],
    ...('closingAt' in options ? { closingAt: options.closingAt } : {}),
  })
}

export function hostChanged(person: Person, hostVersion: number, roomId = R) {
  return envelope('room.host-changed', roomId, {
    host: hostOf(person),
    reason: 'GRACE_EXPIRED',
    hostVersion,
  })
}

export const memberKicked = (userId: string, roomId = R) =>
  envelope('room.member-kicked', roomId, { userId })

export const roomEnded = (
  reason: string | null = 'EPISODE_COMPLETED',
  roomId = R,
) => envelope('room.ended', roomId, { reason })

export const youWereKicked = (roomId = R) =>
  envelope('you-were-kicked', roomId, {})

export const openRooms = () => useOpenRoomsStore.getState()

/** ext-handoff처럼 방을 연 방 목록 맨 앞에 넣고 입장 스냅샷을 준다. */
export function enter(
  roomId: string,
  snapshot: RoomSnapshot = snapshotOf(roomId),
) {
  openRooms().show(roomId)
  openRooms().setSnapshot(roomId, snapshot)
}

export interface RoomTestbed {
  realtime: FakeRealtime
  /** 백그라운드가 받은 `room/forget`의 방 ID. */
  forgets: ReturnType<typeof vi.fn<(roomId: string) => void>>
  /** `playerChannel.send` 대역. */
  playerSend: MockInstance<PlayerChannel['send']>
  /** 연 방 목록에서 `markClosed`·`remove`가 일어난 순간. */
  marks: ReturnType<typeof vi.fn<(roomId: string, reason: string) => void>>
  removes: ReturnType<typeof vi.fn<(roomId: string) => void>>
  /** `auth/get-token` 답을 바꾼다(기본은 AT). */
  setTokenResponse(response: unknown): void
}

/**
 * 계정(기본 나 = U3)을 두고 `FakeRealtime`으로 모듈을 띄운다. 백그라운드 처리기는 `auth/get-token`과
 * `room/forget`(ext-handoff 몫)만 흉내 낸다. 테스트가 끝나면 `setup.ts`가 모듈을 걷는다.
 */
export async function startTestbed(
  account: Account | string = 'U3',
): Promise<RoomTestbed> {
  await writeAccount(typeof account === 'string' ? signedIn(account) : account)
  const forgets = vi.fn<(roomId: string) => void>()
  let tokenResponse: unknown = { accessToken: 'AT' }
  fakeBrowser.runtime.onMessage.addListener(
    (message: { type?: string; roomId?: string }, _sender, sendResponse) => {
      if (message.type === 'room/forget') {
        forgets(message.roomId ?? '')
        return undefined
      }
      if (message.type === 'auth/get-token') {
        sendResponse(tokenResponse)
        return true
      }
      return undefined
    },
  )
  const playerSend = vi.spyOn(playerChannel, 'send')
  const marks = vi.fn<(roomId: string, reason: string) => void>()
  const removes = vi.fn<(roomId: string) => void>()
  const offWatch = useOpenRoomsStore.subscribe((state, previous) => {
    for (const before of previous.rooms) {
      const after = state.rooms.find((room) => room.roomId === before.roomId)
      if (!after) removes(before.roomId)
      else if (after.closed !== before.closed && after.closed) {
        marks(after.roomId, after.closed)
      }
    }
  })
  onTestFinished(() => {
    offWatch()
    playerSend.mockRestore()
  })
  const realtime = new FakeRealtime()
  startRoomModule(realtime)
  await flushMicrotasks()
  return {
    realtime,
    forgets,
    playerSend,
    marks,
    removes,
    setTokenResponse: (response) => {
      tokenResponse = response
    },
  }
}
