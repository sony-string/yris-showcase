import { act, render, screen, within } from '@testing-library/react'
import {
  afterEach,
  beforeEach,
  describe,
  expect,
  it,
  onTestFinished,
} from 'vitest'
import { RoomScreen } from '@/components/handoff/RoomScreen'
import { roomSnapshot } from '@/test/render-panel'
import {
  useOpenRoomsStore,
  useVisibleRoom,
  type OpenRoom,
} from '@/stores/open-rooms-store'
import { resetSyncActions } from '@/sync/engine/sync-actions'
import {
  resetSyncViewStore,
  useSyncViewStore,
} from '@/sync/engine/sync-view-store'
import {
  AT_12_04,
  onEpisode,
  report,
  snapshot,
  state,
} from '@/sync/engine/test-fixtures'
import {
  serveAccessToken,
  startWiring,
  type Wiring,
} from '@/sync/engine/test-ports'
import { resetSyncBarUiStore } from '@/sync/bar/sync-bar-ui-store'
import { renderSyncBar } from '@/sync/bar/test-render'
import { makeView } from '@/sync/bar/test-views'

// sync-bar 작업 6(SPEC-FDH-233-sync-bar §7) — 골격 P01 `RoomFrame`의 `syncBar` 자리와 sync-engine
// 결선(SyncController·`useSyncViewStore`·`syncActions`)을 잇는다. 포트는 가짜 셋이고(sync-engine §4 층 I)
// 연 방 목록은 골격 저장소 그대로다. 입장 스냅샷 `sync`는 위치 상태라 전체 칸은 엔진이 부른 입장 조회
// (MSW) 응답으로 채운다(SD-17). B 케이스 101·102·109(빌드한 패널 배치)는 e2e `sync-bar.spec.ts`다.

const rooms = () => useOpenRoomsStore.getState()

beforeEach(async () => {
  await serveAccessToken()
})

afterEach(() => {
  resetSyncActions()
  resetSyncBarUiStore()
})

/**
 * 실시간 연결처럼 연 방 목록이 바뀌는 그 흐름에서 구독할 방(스냅샷 있고 닫히지 않은 줄)과 보이는 방을
 * 알린다(ext-connection §2 「보이는 방 신호」).
 */
function followOpenRooms({ transport }: Wiring): void {
  const toEntries = (list: OpenRoom[]) =>
    list
      .filter((row) => row.snapshot !== null && row.closed === null)
      .map((row) => ({
        roomId: row.roomId,
        visible: row.roomId === list[0]?.roomId,
      }))
  transport.setRooms(toEntries(rooms().rooms))
  const off = useOpenRoomsStore.subscribe((next, previous) => {
    if (next.rooms !== previous.rooms) transport.setRooms(toEntries(next.rooms))
  })
  onTestFinished(off)
}

function enter(roomId: string, title: string): void {
  rooms().show(roomId)
  rooms().setSnapshot(roomId, roomSnapshot(roomId, title, 3))
}

/** 방장 A가 보이는 방이고 입장 스냅샷(5화 PLAYING 12:04)·맞는 영상 보고·입장 조회 응답을 받았다. */
async function hostOnA(): Promise<Wiring> {
  const wiring = startWiring()
  wiring.room.set('A', { amHost: true })
  followOpenRooms(wiring)
  enter('A', '프리렌 같이 봐요')
  wiring.transport.snapshot('A', snapshot(state()))
  wiring.player.tabSends('A', report(AT_12_04))
  await wiring.settle()
  return wiring
}

describe('<SyncBar /> 방 스냅샷', () => {
  it('보이는 방의 입장 스냅샷 scheduledStartsAt을 읽어 편성 방 시작 전 카드 「21:00에 자동으로 시작해요」를 그린다 — 편성 방(FDH-337 N9)', () => {
    onTestFinished(resetSyncViewStore)
    rooms().show('R')
    rooms().setSnapshot(
      'R',
      roomSnapshot('R', '편성 방', 3, {
        scheduledStartsAt: '2026-10-28T12:00:00Z',
      }),
    )

    renderSyncBar(makeView({ room: { status: 'PREPARING', referenceMs: 0 } }))

    expect(screen.getByText('21:00에 자동으로 시작해요')).toBeInTheDocument()
    expect(
      screen.queryByText('방장이 시작하기를 기다리는 중이에요'),
    ).not.toBeInTheDocument()
  })
})

describe('<RoomScreen />', () => {
  it('P01 싱크 바 자리에 지금 방 화면 모델로 방장 싱크 바(Host 「재생 중」)를 그린다 — 결선', async () => {
    await hostOnA()

    render(<RoomScreen />)

    const shown = screen.getByRole('region', { name: 'P01' })
    expect(within(shown).getByText('시즌 1 · 5화')).toBeInTheDocument()
    expect(within(shown).getByText('재생 중')).toBeInTheDocument()
  })

  it('방장 보고는 결선을 거쳐 SEND report로 나가고 싱크 바에는 재생·멈춤·다시 시도 버튼이 없다 — 결선 #122', async () => {
    const wiring = await hostOnA()

    render(<RoomScreen />)

    expect(
      wiring.transport.sentTo('A').map(({ body }) => body.type),
    ).toStrictEqual(['report'])
    for (const name of ['재생', '멈춤', '다시 시도', '요청 중']) {
      expect(screen.queryByRole('button', { name })).not.toBeInTheDocument()
    }
    expect(screen.queryByRole('slider')).not.toBeInTheDocument()
  })

  it('지금 방이 바뀌는 그 흐름에서 화면 모델도 바꿔, 새 방 키로 옛 방 화면을 그리는 순간이 없다 — 결선 순서', async () => {
    const wiring = startWiring()
    wiring.serveSync('B', state(onEpisode(6)))
    wiring.room.set('A')
    wiring.room.set('B')
    followOpenRooms(wiring)
    enter('A', '프리렌 같이 봐요')
    wiring.transport.snapshot('A', snapshot(state()))
    enter('B', '진격거 같이 봐요')
    wiring.transport.snapshot('B', snapshot(state(onEpisode(6))))
    await wiring.settle()
    /** 그릴 때마다 보이는 방과 화면 모델의 회차를 짝으로 남긴다(싱크 바가 같은 렌더에서 읽는 두 값). */
    const drawn: [string | null, number | null][] = []
    function DrawnPairs() {
      const roomId = useVisibleRoom()?.roomId ?? null
      const episodeId = useSyncViewStore(
        (store) => store.view?.room?.episode.cowatchEpisodeId ?? null,
      )
      drawn.push([roomId, episodeId])
      return null
    }

    render(
      <>
        <DrawnPairs />
        <RoomScreen />
      </>,
    )
    act(() => rooms().show('A'))
    act(() => rooms().show('B'))
    act(() => rooms().show('A'))

    const mismatched = drawn.filter(
      ([roomId, episodeId]) =>
        (roomId === 'A' && episodeId === 526) ||
        (roomId === 'B' && episodeId === 525),
    )
    expect(mismatched).toStrictEqual([])
    expect(drawn.at(-1)).toStrictEqual(['A', 525])
    expect(screen.getByText('시즌 1 · 5화')).toBeInTheDocument()
  })
})
