import { act, render, screen } from '@testing-library/react'
import { RealtimeProvider } from '@/realtime/react'
import { createFakeRealtime } from '@/test/fake-realtime'
import { describe, expect, it } from 'vitest'
import { PanelBody } from '@/components/PanelBody'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import type { Account } from '@/schemas/account'
import type { EntryResult } from '@/stores/open-rooms-store'
import {
  RECONSENT,
  SIGNED_OUT,
  UNREACHABLE,
  guest,
  roomSnapshot,
  signedIn,
  writeAccount,
} from '@/test/render-panel'

/** P01은 채팅 화면이 연결을 읽는다 — 가짜 연결로 감싼다. */
const renderBody = () =>
  render(
    <RealtimeProvider connection={createFakeRealtime().connection}>
      <PanelBody />
    </RealtimeProvider>,
  )

const store = () => useOpenRoomsStore.getState()

/** P29는 ext-room `KickedScreen` — 제목이 영역 이름이다. */
const KICKED = '방장이 이 방에서 내보냈어요'

/** 화면 자리는 화면 코드를 이름으로 단 영역이다. 로딩은 「불러오는 중」이다. */
async function expectScreen(code: string): Promise<void> {
  if (code === 'loading') {
    expect(await screen.findByText('불러오는 중')).toBeInTheDocument()
    return
  }
  expect(await screen.findByRole('region', { name: code })).toBeInTheDocument()
}

interface Row {
  row: string
  account: Account | null
  entryResult?: EntryResult
  room?: 'none' | 'no-snapshot' | 'snapshot' | 'kicked' | 'ended'
  picked?: boolean
  expected: string
}

const SNAPSHOT = roomSnapshot('R', '프리렌 3화 같이 봐요', 4)

function arrange({ entryResult = null, room = 'none', picked = true }: Row) {
  if (picked) store().markPicked()
  store().setEntryResult(entryResult)
  if (room === 'none') return
  store().show('R')
  if (room !== 'no-snapshot') store().setSnapshot('R', SNAPSHOT)
  if (room === 'kicked') store().markClosed('R', 'kicked')
  if (room === 'ended') store().markClosed('R', 'ended')
}

// SPEC §5.2 표의 열한 행 — 위 행부터 처음 맞는 행을 쓴다.
const ROWS: Row[] = [
  { row: '읽기 전', account: null, room: 'snapshot', expected: 'loading' },
  {
    row: '고르기 결과 entry-ended',
    account: signedIn(),
    entryResult: 'entry-ended',
    expected: '방이 끝났어요',
  },
  {
    row: '고르기 결과 entry-error',
    account: SIGNED_OUT,
    entryResult: 'entry-error',
    expected: '다시 시도',
  },
  {
    row: '방 없음·picked false',
    account: signedIn(),
    picked: false,
    expected: 'loading',
  },
  { row: '방 없음·picked true', account: SIGNED_OUT, expected: 'P00' },
  {
    row: '로그아웃·방',
    account: SIGNED_OUT,
    room: 'snapshot',
    expected: 'P24',
  },
  { row: '재동의·방', account: RECONSENT, room: 'snapshot', expected: 'P25' },
  {
    row: '연결 실패·방',
    account: UNREACHABLE,
    room: 'snapshot',
    expected: 'P26',
  },
  {
    row: '로그인·강퇴',
    account: signedIn(),
    room: 'kicked',
    expected: KICKED,
  },
  {
    row: '로그인·스냅샷 없음',
    account: signedIn(),
    room: 'no-snapshot',
    expected: 'loading',
  },
  {
    row: '로그인·스냅샷',
    account: signedIn(),
    room: 'snapshot',
    expected: 'P01',
  },
  // 비회원은 회원과 같은 행을 쓴다 — 방 화면은 P01이다.
  { row: '비회원·방 없음', account: guest(), expected: 'P00' },
  { row: '비회원·강퇴', account: guest(), room: 'kicked', expected: KICKED },
  {
    row: '비회원·스냅샷 없음',
    account: guest(),
    room: 'no-snapshot',
    expected: 'loading',
  },
  { row: '비회원·스냅샷', account: guest(), room: 'snapshot', expected: 'P01' },
]

describe('<PanelBody />', () => {
  it.each(ROWS)(
    '§5.2 $row 조합이면 $expected 자리가 보인다 — #42',
    async (row) => {
      if (row.account) await writeAccount(row.account)
      arrange(row)

      renderBody()

      await expectScreen(row.expected)
    },
  )

  it('account 첫 값을 읽기 전에는 로딩을 보인다 — #40', async () => {
    renderBody()

    expect(screen.getByText('불러오는 중')).toBeInTheDocument()
  })

  it('방 R을 보는 중 account가 재동의 필요로 바뀌면 다시 열지 않고 P25 자리가 된다 — #43', async () => {
    await writeAccount(signedIn())
    arrange({ row: '', account: null, room: 'snapshot', expected: '' })
    renderBody()
    await expectScreen('P01')

    await act(() => writeAccount(RECONSENT))

    await expectScreen('P25')
  })

  it('보던 계정과 다른 계정이 로그인하면 연 방 목록이 비고 P00 자리가 된다 — #69', async () => {
    await writeAccount(signedIn('A'))
    arrange({ row: '', account: null, room: 'snapshot', expected: '' })
    renderBody()
    await expectScreen('P01')

    await act(() => writeAccount(SIGNED_OUT))
    await act(() => writeAccount(signedIn('B')))

    await expectScreen('P00')
    expect(store().rooms).toEqual([])
  })

  it('보이는 방이 강퇴로 닫히면 P29 자리이고 목록 순서는 그대로다 — #75', async () => {
    await writeAccount(signedIn())
    store().markPicked()
    for (const id of ['B', 'R']) {
      store().show(id)
      store().setSnapshot(id, roomSnapshot(id, id, 2))
    }
    renderBody()
    await expectScreen('P01')

    act(() => store().markClosed('R', 'kicked'))

    await expectScreen(KICKED)
    expect(store().rooms.map((room) => room.roomId)).toEqual(['R', 'B'])
  })

  it('보이는 방이 종료로 닫히면 P01 방 화면 틀 그대로다 — #76', async () => {
    await writeAccount(signedIn())
    arrange({ row: '', account: null, room: 'snapshot', expected: '' })
    renderBody()
    await expectScreen('P01')

    act(() => store().markClosed('R', 'ended'))

    await expectScreen('P01')
    expect(screen.getByText('프리렌 3화 같이 봐요')).toBeInTheDocument()
  })

  it('고르기 전이면 로딩이고 markPicked() 뒤 P00 자리다 — #77', async () => {
    await writeAccount(signedIn())
    renderBody()
    await expectScreen('loading')

    act(() => store().markPicked())

    await expectScreen('P00')
  })

  it('로그아웃에서 돌아갈 방 R을 넣으면(스냅샷 없음) P24 자리다 — #78', async () => {
    await writeAccount(SIGNED_OUT)
    store().markPicked()

    act(() => store().show('R'))
    renderBody()

    await expectScreen('P24')
  })

  it('스냅샷 없이 강퇴로 닫힌 방은 로딩이 아니라 P29 자리다 — #81', async () => {
    await writeAccount(signedIn())
    store().markPicked()
    store().show('R')
    store().markClosed('R', 'kicked')

    renderBody()

    await expectScreen(KICKED)
  })

  it('고르기 결과가 entry-ended → entry-error → null로 바뀌면 자리가 따라 바뀐다 — #82', async () => {
    await writeAccount(signedIn())
    store().markPicked()
    renderBody()

    act(() => store().setEntryResult('entry-ended'))
    await expectScreen('방이 끝났어요')
    act(() => store().setEntryResult('entry-error'))
    await expectScreen('다시 시도')
    act(() => store().setEntryResult(null))
    await expectScreen('P00')
  })
})
