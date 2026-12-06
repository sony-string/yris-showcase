import { describe, expect, it, vi } from 'vitest'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import { onAccountChange, subscribeAccount } from '@/lib/account'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import type { Account } from '@/schemas/account'

async function writeAccount(account: Account): Promise<void> {
  await fakeBrowser.storage.session.set({ account })
}

const signedIn = (uid: string): Account => ({ state: 'signed-in', uid })
const SIGNED_OUT: Account = { state: 'signed-out', uid: null }

describe('onAccountChange', () => {
  it('A로 로그인 → 로그아웃 → B로 로그인이면 1회(A→B) 부른다 — #44', async () => {
    const listener = vi.fn()
    onAccountChange(listener)

    await writeAccount(signedIn('A'))
    await writeAccount(SIGNED_OUT)
    await writeAccount(signedIn('B'))

    expect(listener).toHaveBeenCalledTimes(1)
    expect(listener).toHaveBeenCalledWith(
      { uid: 'B' },
      { uid: 'A' },
      { keepsPair: false },
    )
  })

  it('같은 계정으로 돌아오면 부르지 않고 연 방 목록도 둔다 — #45', async () => {
    const listener = vi.fn()
    onAccountChange(listener)
    await writeAccount(signedIn('A'))
    useOpenRoomsStore.getState().show('R')

    await writeAccount(SIGNED_OUT)
    await writeAccount(signedIn('A'))

    expect(listener).not.toHaveBeenCalled()
    expect(useOpenRoomsStore.getState().rooms.map((r) => r.roomId)).toEqual([
      'R',
    ])
  })

  it('다른 계정으로 바뀌면 구독자를 부른 뒤 연 방 목록을 비운다 — #69', async () => {
    const seenRooms: string[][] = []
    onAccountChange(() =>
      seenRooms.push(
        useOpenRoomsStore.getState().rooms.map((room) => room.roomId),
      ),
    )
    await writeAccount(signedIn('A'))
    useOpenRoomsStore.getState().show('R')

    await writeAccount(SIGNED_OUT)
    await writeAccount(signedIn('B'))

    expect(seenRooms).toEqual([['R']])
    expect(useOpenRoomsStore.getState().rooms).toEqual([])
  })
})

describe('onAccountChange — 비회원', () => {
  const guest = (uid: string): Account => ({ state: 'guest', uid })

  it('비회원 → 회원(웹 로그인)은 다른 계정이라 1회 부르고 연 방 목록을 비운다', async () => {
    const listener = vi.fn()
    onAccountChange(listener)
    await writeAccount(guest('G'))
    useOpenRoomsStore.getState().show('R')

    await writeAccount(signedIn('A'))

    expect(listener).toHaveBeenCalledExactlyOnceWith(
      { uid: 'A' },
      { uid: 'G' },
      { keepsPair: true },
    )
    expect(useOpenRoomsStore.getState().rooms).toEqual([])
  })

  it('회원 → 비회원(웹 로그아웃)도 1회 부른다', async () => {
    const listener = vi.fn()
    onAccountChange(listener)
    await writeAccount(signedIn('A'))

    await writeAccount(guest('G'))

    expect(listener).toHaveBeenCalledExactlyOnceWith(
      { uid: 'G' },
      { uid: 'A' },
      { keepsPair: true },
    )
  })

  it('같은 비회원이 로그아웃을 거쳐 돌아오면 부르지 않고 연 방 목록도 둔다', async () => {
    const listener = vi.fn()
    onAccountChange(listener)
    await writeAccount(guest('G'))
    useOpenRoomsStore.getState().show('R')

    await writeAccount(SIGNED_OUT)
    await writeAccount(guest('G'))

    expect(listener).not.toHaveBeenCalled()
    expect(useOpenRoomsStore.getState().rooms.map((r) => r.roomId)).toEqual([
      'R',
    ])
  })
})

describe('onAccountChange — 짝을 둘지(같은 사람의 회원 ↔ 비회원)', () => {
  const guest = (uid: string): Account => ({ state: 'guest', uid })

  it.each([
    {
      name: '비회원 → 회원(처음 보는 회원)',
      steps: [guest('G'), signedIn('A')],
      expected: [true],
    },
    {
      name: '회원 → 비회원 → 같은 회원',
      steps: [signedIn('A'), guest('G'), signedIn('A')],
      expected: [true, true],
    },
    {
      name: '회원 A → 비회원 → 회원 B(회원 번호가 바뀜)',
      steps: [signedIn('A'), guest('G'), signedIn('B')],
      expected: [true, false],
    },
    {
      name: '회원 A → 로그아웃 → 회원 B',
      steps: [signedIn('A'), SIGNED_OUT, signedIn('B')],
      expected: [false],
    },
    {
      name: '비회원 G1 → 비회원 G2',
      steps: [guest('G1'), guest('G2')],
      expected: [false],
    },
  ])('$name이면 keepsPair가 $expected다', async ({ steps, expected }) => {
    const seen: boolean[] = []
    onAccountChange((_next, _prev, change) => seen.push(change.keepsPair))

    for (const step of steps) await writeAccount(step)

    expect(seen).toEqual(expected)
  })
})

describe('subscribeAccount', () => {
  it('이미 아는 값이 있으면 곧바로 한 번 부르고 바뀔 때마다 부른다', async () => {
    await writeAccount(signedIn('A'))
    const first = vi.fn()
    subscribeAccount(first)
    await vi.waitFor(() => expect(first).toHaveBeenCalledWith(signedIn('A')))

    const listener = vi.fn()
    subscribeAccount(listener)
    await writeAccount(SIGNED_OUT)

    expect(listener.mock.calls).toEqual([[signedIn('A')], [SIGNED_OUT]])
  })
})
