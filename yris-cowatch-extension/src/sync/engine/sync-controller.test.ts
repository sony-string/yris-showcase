import { HttpResponse } from 'msw'
import { beforeEach, describe, expect, expectTypeOf, it, vi } from 'vitest'
import type { TabToPanelMessage } from '@/schemas/player-messages'
import { flushMicrotasks } from '@/test/fake-chrome'
import type { TabToPanel } from '@/sync/engine/schemas'
import { syncActions } from '@/sync/engine/sync-actions'
import { useSyncViewStore } from '@/sync/engine/sync-view-store'
import {
  AT_12_04,
  AT_14_30,
  TITLE_ID,
  V,
  onEpisode,
  report,
  snapshot,
  state,
  urlOf,
  videoOf,
} from '@/sync/engine/test-fixtures'
import {
  lockValues,
  roomsOf,
  serveAccessToken,
  startWiring,
  type FakeTransport,
  type Wiring,
} from '@/sync/engine/test-ports'

// 층 I(SPEC-FDH-233-sync-engine §4) — 결선(SyncController·PlayerBridge)을 가짜 포트 셋과 MSW로 돌린다.
// 고정값은 §4 그대로(5화 525 "81234567", 6화 526 "81234568", 12:04 = 724,000). 스냅샷 `sync`는 위치 상태
// 여섯 칸이라(SD-17) 입장·재연결·더 큰 버전 스냅샷마다 엔진이 `GET …/sync`를 한 번 부르고, 전체 칸
// (`view.room`)은 그 응답이나 방송으로 채운다. 가짜 포트의 MSW가 방마다 답한다(기본 `state()`).

const view = () => useSyncViewStore.getState().view
const LOST = { type: 'player/lost' }
const READY = { type: 'player/ready' }
const seekTo = (positionMs: number) => ({ type: 'player/seek', positionMs })
const PLAY = { type: 'player/play' }

/** 보낸 방장 보고의 `cause`만 차례로. */
function causesSent(transport: FakeTransport, roomId: string) {
  return transport.sentTo(roomId).map(({ body }) => body.cause)
}

const SERVER_ERROR = () => new HttpResponse(null, { status: 500 })

/**
 * 방장 A가 지금 방이고 t=0에 입장 스냅샷(5화 PLAYING 12:04 여섯 칸)과 기준 위치의 맞는 영상 보고로
 * 첫 보고 맞춤을 마쳐 `newhost`를 보냈고, 입장 조회 응답(같은 상태)으로 전체 칸을 채웠다.
 */
async function hostOnA(): Promise<Wiring> {
  const wiring = startWiring()
  wiring.room.set('A', { amHost: true })
  wiring.transport.setRooms(roomsOf('A'))
  wiring.transport.snapshot('A', snapshot(state()))
  wiring.player.tabSends('A', report(AT_12_04))
  await wiring.settle()
  return wiring
}

beforeEach(async () => {
  await serveAccessToken()
})

describe('startSyncController', () => {
  it('입장 스냅샷 sync가 null이라 부른 조회가 500이면 다시 부르지 않고, 다음 tick 방송 v+1로 채택·전체 맞춤 — #13', async () => {
    const { transport, room, player, advance, serveSync, settle, syncGets } =
      startWiring()
    serveSync('A', SERVER_ERROR)
    room.set('A')
    transport.setRooms(roomsOf('A'))
    player.tabSends('A', report(0, { paused: true }))

    transport.snapshot('A', snapshot(null))
    await settle()
    advance(4_750)
    transport.broadcast('A', state({ syncVersion: V + 1, cause: 'tick' }))
    await settle()

    expect(syncGets).toStrictEqual(['A'])
    expect(view()?.room?.status).toBe('PLAYING')
    expect(player.sentTo('A').slice(-2)).toStrictEqual([seekTo(AT_12_04), PLAY])
  })

  it('입장 스냅샷이 여섯 칸 v면 그 위치로 전체 맞춤하고, 부른 조회가 500이어도 다시 부르지 않으며 room은 null로 두다가 tick v+1(changeVersion v)에 채우고 명령 0 — #13', async () => {
    const { transport, room, player, advance, serveSync, settle, syncGets } =
      startWiring()
    serveSync('A', SERVER_ERROR)
    room.set('A')
    transport.setRooms(roomsOf('A'))
    player.tabSends('A', report(0, { paused: true }))
    const sentBeforeSnapshot = player.sentTo('A').length

    transport.snapshot('A', snapshot(state()))
    const alignedBySnapshot = player.sentTo('A').slice(sentBeforeSnapshot)
    await settle()
    const roomAfterFailure = view()?.room
    advance(4_750)
    const sentBeforeTick = player.sentTo('A').length
    transport.broadcast(
      'A',
      state({ syncVersion: V + 1, positionMs: 728_750, cause: 'tick' }),
    )
    await settle()

    expect(alignedBySnapshot).toStrictEqual([seekTo(AT_12_04), PLAY])
    expect(syncGets).toStrictEqual(['A'])
    expect(roomAfterFailure).toBeNull()
    expect(view()?.room?.status).toBe('PLAYING')
    expect(view()?.room?.episode.cowatchEpisodeId).toBe(525)
    expect(player.sentTo('A').slice(sentBeforeTick)).toStrictEqual([])
  })

  it('방장 방의 기준 ±1,000 안 탭 보고는 그 방 엔진으로 가 send(roomId, sync, report newhost, 요청 ID) 1회, 잠금 끔은 그 방 통로로 1회 — #112', async () => {
    const { transport, room, player, settle } = startWiring()
    room.set('A', { amHost: true })
    room.set('B')
    transport.setRooms(roomsOf('A', 'B'))
    transport.snapshot('A', snapshot(state()))

    player.tabSends('A', report(AT_12_04))
    player.tabSends('B', report(AT_14_30, { videoId: '81234566' }))
    await settle()

    expect(view()?.me.video).toBe('match')
    expect(view()?.me.positionMs).toBe(AT_12_04)
    expect(lockValues(player.sentTo('A'))).toStrictEqual([false])
    expect(transport.sentTo('A')).toMatchObject([
      {
        roomId: 'A',
        body: { type: 'report', cause: 'newhost', seq: 1 },
        requestId: 'Rq000001',
      },
    ])
    expect(transport.sentTo('B')).toStrictEqual([])
  })

  it('탭이 다시 떠 onReady가 오면 잠금 끔을 그 방 통로로 1회, 그 뒤 탭 보고에 맞춤 뒤 newhost 1회 — #113', async () => {
    const { transport, player } = await hostOnA()

    player.tabSends('A', READY)
    player.tabSends('A', report(AT_12_04))

    expect(lockValues(player.sentTo('A'))).toStrictEqual([false, false])
    expect(causesSent(transport, 'A')).toStrictEqual(['newhost', 'newhost'])
    expect(transport.sentTo('A').map(({ body }) => body.seq)).toStrictEqual([
      1, 1,
    ])
  })

  it('「다시 찾기」는 가짜 PlayerChannel.openTab을 그 방과 5화 주소로 1회 부른다 — #114', async () => {
    const { transport, room, player, settle } = startWiring()
    room.set('A')
    transport.setRooms(roomsOf('A'))
    transport.snapshot('A', snapshot(state()))
    player.tabSends('A', LOST)
    await settle()

    syncActions('A').openRoomEpisode()

    expect(view()?.me.video).toBe('none')
    expect(player.opened).toStrictEqual([{ roomId: 'A', url: urlOf(5) }])
  })

  it('positionMs 문자열·durationMs 0과 null·adPlaying "yes"·input mouse인 탭 메시지는 버린다 — #115', async () => {
    const { transport, room, player, settle } = startWiring()
    room.set('A', { amHost: true })
    transport.setRooms(roomsOf('A'))
    transport.snapshot('A', snapshot(state()))
    await settle()
    const sentBefore = player.sentTo('A')

    player.tabSends('A', { ...report(AT_12_04), positionMs: 'abc' })
    player.tabSends('A', { ...report(AT_12_04), durationMs: 0 })
    player.tabSends('A', { ...report(AT_12_04), durationMs: null })
    player.tabSends('A', { ...report(AT_12_04), adPlaying: 'yes' })
    player.tabSends('A', { type: 'player/blocked', input: 'mouse' })

    expect(view()?.me.video).toBe('finding')
    expect(view()?.me.positionMs).toBeNull()
    expect(player.sentTo('A')).toStrictEqual(sentBefore)
    expect(transport.sentTo('A')).toStrictEqual([])
  })

  it('재연결 스냅샷 resubscribed가 여섯 칸 PLAYING 12:04면 그 상태로 전체 맞춤하고 MSW 조회 1회, 같은 버전 응답에는 명령 0·room을 채운다 — #116', async () => {
    const { transport, room, player, serveSync, settle, syncGets } =
      startWiring()
    // 입장 조회는 실패해 전체 칸이 빈 채로 재연결에 들어간다 — 재연결 조회 응답이 room을 채운다.
    serveSync('A', SERVER_ERROR)
    room.set('A')
    transport.setRooms(roomsOf('A'))
    transport.snapshot('A', snapshot(state()))
    player.tabSends('A', report(AT_12_04))
    // 1분 뒤로 되감은 참가자 — 뒤에 있는 것은 되돌리지 않는다.
    player.tabSends('A', report(664_000))
    await settle()
    serveSync('A', state())
    room.set('A', { connection: 'reconnecting' })
    room.set('A', { connection: 'ready' })
    const sentBefore = player.sentTo('A').length
    const roomBefore = view()?.room

    transport.snapshot('A', snapshot(state(), 'resubscribed'))
    const alignedBySnapshot = player.sentTo('A').slice(sentBefore)
    await settle()

    expect(roomBefore).toBeNull()
    expect(alignedBySnapshot).toStrictEqual([seekTo(AT_12_04)])
    expect(syncGets).toStrictEqual(['A', 'A'])
    expect(player.sentTo('A').slice(sentBefore)).toStrictEqual([
      seekTo(AT_12_04),
    ])
    expect(view()?.room?.status).toBe('PLAYING')
    expect(view()?.room?.referenceMs).toBe(AT_12_04)
  })

  it('요청 스냅샷 requested가 더 큰 버전이면 기준만 고치고 room을 비운 뒤 MSW 조회 1회, 그 버전 응답 changeVersion v+1에 전체 맞춤 — #119', async () => {
    const { transport, room, player, serveSync, settle, syncGets } =
      startWiring()
    room.set('A')
    transport.setRooms(roomsOf('A'))
    transport.snapshot('A', snapshot(state()))
    player.tabSends('A', report(AT_12_04))
    await settle()
    serveSync(
      'A',
      state({ syncVersion: V + 1, positionMs: 875_000, cause: 'seek' }),
    )
    const sentBefore = player.sentTo('A').length
    const getsBefore = syncGets.length

    transport.snapshot(
      'A',
      snapshot(state({ syncVersion: V + 1, positionMs: 875_000 }), 'requested'),
    )
    const roomBeforeAnswer = view()?.room
    const bySnapshot = player.sentTo('A').slice(sentBefore)
    await settle()

    expect(roomBeforeAnswer).toBeNull()
    expect(bySnapshot).toStrictEqual([])
    expect(syncGets.slice(getsBefore)).toStrictEqual(['A'])
    expect(player.sentTo('A').slice(sentBefore)).toStrictEqual([
      seekTo(875_000),
    ])
    expect(view()?.room?.referenceMs).toBe(875_000)
  })

  it('방송·보고·250ms 틱·포트 값이 바뀔 때마다 useSyncViewStore를 고친다 — #117', async () => {
    const { transport, room, player, advance, settle } = startWiring()
    room.set('A')
    transport.setRooms(roomsOf('A'))
    const beforeState = view()?.room

    transport.snapshot('A', snapshot(state()))
    const beforeAnswer = view()?.room
    await settle()
    const atEntry = view()?.room?.referenceMs
    advance(250)
    const afterTick = view()?.room?.referenceMs
    advance(250)
    const afterTwoTicks = view()?.room?.referenceMs
    player.tabSends('A', report(724_400))
    const reported = view()?.me.positionMs
    transport.broadcast(
      'A',
      state({
        syncVersion: V + 1,
        status: 'PAUSED',
        playing: false,
        positionMs: AT_14_30,
        cause: 'seek',
      }),
    )
    const broadcastState = view()?.room
    room.set('A', {
      connection: 'reconnecting',
      hostDisplay: { nickname: '민우', nicknameCode: '001233' },
    })

    expect(beforeState).toBeNull()
    expect(beforeAnswer).toBeNull()
    expect([atEntry, afterTick, afterTwoTicks]).toStrictEqual([
      724_000, 724_250, 724_500,
    ])
    expect(view()?.nowMs).toBe(500)
    expect(reported).toBe(724_400)
    expect(broadcastState?.status).toBe('PAUSED')
    expect(broadcastState?.referenceMs).toBe(AT_14_30)
    expect(view()?.connection).toBe('reconnecting')
    expect(view()?.hostDisplay).toStrictEqual({
      nickname: '민우',
      nicknameCode: '001233',
    })
  })

  it('보고 중 방장 — 싱크 오류 목적지는 구독하지 않고 화면 변화 0, 다음 tick은 예정대로 — #118', async () => {
    const { transport, advance } = await hostOnA()
    const before = view()

    advance(5_000)

    expect('onError' in transport).toBe(false)
    expect(view()?.host).toStrictEqual(before?.host)
    expect(view()?.notice).toBeNull()
    expect(causesSent(transport, 'A')).toStrictEqual(['newhost', 'tick'])
  })

  it('방 만든 방장의 넷플릭스 탭이 프리롤 광고 뒤 본편을 저절로 재생해도 seek를 되풀이하지 않고 멈춤 한 번에 newhost PAUSED 1회 — #186 결선', async () => {
    const { transport, room, player, serveSync, settle, advance, time } =
      startWiring()
    const preparing = state({ status: 'PREPARING', positionMs: 0 })
    serveSync('A', preparing)
    room.set('A', { amHost: true })
    transport.setRooms(roomsOf('A'))
    transport.snapshot('A', snapshot(preparing))
    await settle()

    // 넷플릭스 흉내 — 20,000ms 프리롤 광고(위치 0, 재생 중) 뒤 본편을 500부터 저절로 재생한다. 받은
    // 명령은 다음 틱에 적용하고, 이동한 뒤에는 다시 재생한다(광고 끝 뒤 0:00~0:02 되풀이를 낸 동작).
    const AD_END_MS = 20_000
    let mainMs = 500
    let paused = false
    let seekMs: number | null = null
    let read = 0
    while (time.now <= 40_000) {
      const ad = time.now < AD_END_MS
      for (const msg of player.sentTo('A').slice(read)) {
        if (msg.type === 'player/pause') paused = true
        if (msg.type === 'player/play') paused = false
        if (msg.type === 'player/seek' && 'positionMs' in msg) {
          seekMs = Number(msg.positionMs)
        }
      }
      read = player.sentTo('A').length
      if (time.now === AD_END_MS) paused = false
      if (!ad && seekMs !== null) {
        mainMs = seekMs
        seekMs = null
        paused = false
      } else if (!ad && !paused && time.now > AD_END_MS) {
        mainMs += 250
      }
      player.tabSends(
        'A',
        ad ? report(0, { adPlaying: true }) : report(mainMs, { paused }),
      )
      advance(250)
    }

    const tab = player.sentTo('A').filter((msg) => msg.type !== 'player/lock')
    const newhosts = transport
      .sentTo('A')
      .filter(({ body }) => body.cause === 'newhost')
    expect(tab).toStrictEqual([
      { type: 'player/pause' },
      { type: 'player/pause' },
    ])
    expect(newhosts).toMatchObject([
      { body: { seq: 1, status: 'PAUSED', positionMs: 500 } },
    ])
    expect(view()?.host?.phase).toBe('reporting')
    expect(view()?.me.positionMs).toBe(500)
  })

  it('A 보임 → B 보임·A → A 보임·B에서 B 엔진이 생겨 watch를 받고, 지금 방이 아니게 된 방장 방은 보고를 멈춘다 — #123', async () => {
    const { transport, room, player, serveSync, settle, syncGets, advance } =
      startWiring()
    serveSync('B', state(onEpisode(6)))
    room.set('A', { amHost: true })
    room.set('B', { amHost: true })
    transport.setRooms(roomsOf('A'))
    transport.snapshot('A', snapshot(state()))
    player.tabSends('A', report(AT_12_04))
    await settle()
    const subscriptionsBeforeB = transport.subscriptionCount('B')

    transport.setRooms(roomsOf('B', 'A'))
    transport.snapshot('B', snapshot(state(onEpisode(6))))
    await settle()
    const secondView = view()?.room?.episode.cowatchEpisodeId
    player.tabSends('B', report(AT_12_04, { videoId: '81234568' }))
    advance(10_000)
    const aWhileHidden = causesSent(transport, 'A')

    transport.setRooms(roomsOf('A', 'B'))
    advance(10_000)

    expect(subscriptionsBeforeB).toBe(0)
    expect(syncGets).toStrictEqual(['A', 'B'])
    expect(transport.subscriptionCount('B')).toBe(2)
    expect(secondView).toBe(526)
    expect(aWhileHidden).toStrictEqual(['newhost'])
    expect(causesSent(transport, 'B')).toStrictEqual([
      'newhost',
      'tick',
      'tick',
    ])
    expect(lockValues(player.sentTo('A'))).toStrictEqual([false])
    expect(lockValues(player.sentTo('B'))).toStrictEqual([false])
    expect(view()?.room?.episode.cowatchEpisodeId).toBe(525)
    expect(view()?.host?.phase).toBe('aligning')
  })

  it('B가 여섯째 방에 밀려 연 방 목록에서 빠지면 B 엔진을 버리고 B PlayerChannel 구독을 풀며 이후 명령 0 — #120', async () => {
    const { transport, room, player, advance, settle } = startWiring()
    room.set('A')
    room.set('B', { amHost: true })
    transport.setRooms(roomsOf('A', 'B'))
    transport.snapshot('B', snapshot(state()))
    await settle()
    const tabBefore = player.sentTo('B')
    const serverBefore = transport.sentTo('B')

    transport.setRooms(roomsOf('A'))
    player.tabSends('B', report(900_000))
    transport.broadcast('B', state({ syncVersion: V + 1, cause: 'seek' }))
    syncActions('B').resync()
    advance(12_000)

    expect(player.subscriberCount('B')).toBe(0)
    expect(transport.subscriptionCount('B')).toBe(0)
    expect(room.subscriptionCount('B')).toBe(0)
    expect(player.sentTo('B')).toStrictEqual(tabBefore)
    expect(transport.sentTo('B')).toStrictEqual(serverBefore)
  })

  it('보고 중 방장 방에 종료가 오면 탭 명령 0, SEND 0, closed ended, PlayerChannel 구독 풂, 이후 명령·보고 0 — #110', async () => {
    const wiring = await hostOnA()
    const { transport, room, player, advance } = wiring
    const tabBefore = player.sentTo('A')
    const serverBefore = transport.sentTo('A')

    room.close('A', 'ended')
    const closed = view()
    transport.broadcast('A', state({ syncVersion: V + 1, cause: 'seek' }))
    syncActions('A').nextEpisode()
    advance(6_000)

    expect(closed?.closed).toBe('ended')
    expect(player.subscriberCount('A')).toBe(0)
    expect(player.sentTo('A')).toStrictEqual(tabBefore)
    expect(transport.sentTo('A')).toStrictEqual(serverBefore)
  })

  it('보이는 방이 강퇴되면 110과 같고 closed kicked — #111', async () => {
    const wiring = await hostOnA()
    const { transport, room, player, advance } = wiring
    const tabBefore = player.sentTo('A')
    const serverBefore = transport.sentTo('A')

    room.close('A', 'kicked')
    player.tabSends('A', report(900_000))
    advance(6_000)

    expect(view()?.closed).toBe('kicked')
    expect(player.subscriberCount('A')).toBe(0)
    expect(player.sentTo('A')).toStrictEqual(tabBefore)
    expect(transport.sentTo('A')).toStrictEqual(serverBefore)
  })

  it('보이지 않는 방이 강퇴돼도 그 방 PlayerChannel 구독을 풀고 이후 명령 0, 지금 방은 그대로 — #111', async () => {
    const { transport, room, player, advance, settle } = startWiring()
    room.set('A')
    room.set('B', { amHost: true })
    transport.setRooms(roomsOf('A', 'B'))
    transport.snapshot('A', snapshot(state()))
    transport.snapshot('B', snapshot(state()))
    await settle()
    const tabBefore = player.sentTo('B')
    const serverBefore = transport.sentTo('B')

    room.close('B', 'kicked')
    transport.broadcast('B', state({ syncVersion: V + 1, cause: 'seek' }))
    syncActions('B').nextEpisode()
    advance(6_000)

    expect(player.subscriberCount('B')).toBe(0)
    expect(player.subscriberCount('A')).toBe(2)
    expect(player.sentTo('B')).toStrictEqual(tabBefore)
    expect(transport.sentTo('B')).toStrictEqual(serverBefore)
    expect(view()?.closed).toBeNull()
  })

  it('못 찾음인 방의 엔진을 만들면 같은 흐름에서 구독해 늦은 lost 1회로 곧바로 none, 방장이어도 보고 0 — 늦은 구독', async () => {
    const { transport, room, player, settle } = startWiring()
    room.set('A', { amHost: true })
    player.tabSends('A', LOST)
    transport.setRooms(roomsOf('A'))
    transport.snapshot('A', snapshot(state()))
    const beforeMicrotask = view()?.me.video

    await flushMicrotasks()
    await settle()

    expect(beforeMicrotask).toBe('finding')
    expect(view()?.me.video).toBe('none')
    expect(transport.sentTo('A')).toStrictEqual([])
  })

  it('닫힌 채 보이는 방은 연결 목록에서 빠져도 다른 방이 보일 때까지 방 종료 화면 모델을 두고, 그 뒤 버린다 — #132', async () => {
    const wiring = await hostOnA()
    const { transport, room } = wiring
    room.set('B')

    room.close('A', 'ended')
    transport.setRooms([])
    const keptView = view()
    transport.setRooms(roomsOf('B'))

    expect(keptView?.closed).toBe('ended')
    expect(keptView?.room?.episode.cowatchEpisodeId).toBe(525)
    expect(transport.subscriptionCount('A')).toBe(0)
    expect(view()?.closed).toBeNull()
    expect(view()?.room).toBeNull()
  })

  it('목록 알림이 닫힘보다 먼저 와도 닫힌 보이는 방 화면을 두고 탭 통로 구독을 푼다 — #132', async () => {
    const { transport, room, player } = await hostOnA()

    transport.setRooms([])
    room.close('A', 'kicked')
    await flushMicrotasks()

    expect(view()?.closed).toBe('kicked')
    expect(player.subscriberCount('A')).toBe(0)
    expect(transport.subscriptionCount('A')).toBe(2)
  })

  it('보이는 방이 목록에서 빠지고 닫힘이 오지 않으면 그 흐름이 끝난 뒤 버리고 화면 모델을 비운다 — #132', async () => {
    const { transport, room, player } = await hostOnA()

    transport.setRooms([])
    const sameFlow = view()?.room?.episode.cowatchEpisodeId
    await flushMicrotasks()

    expect(sameFlow).toBe(525)
    expect(view()).toBeNull()
    expect(player.subscriberCount('A')).toBe(0)
    expect(transport.subscriptionCount('A')).toBe(0)
    expect(room.subscriptionCount('A')).toBe(0)
  })

  it('보이는 방이 빠졌다가 같은 흐름에서 다시 들어오면 엔진을 새로 만들어 골격이 잊은 탭 통로를 다시 구독한다 — #132', async () => {
    const { transport, player, settle } = await hostOnA()

    transport.setRooms([])
    player.forget('A')
    transport.setRooms(roomsOf('A'))
    transport.snapshot('A', snapshot(state()))
    player.tabSends('A', report(AT_12_04))
    await flushMicrotasks()
    await settle()

    expect(player.subscriberCount('A')).toBe(2)
    expect(view()?.me.video).toBe('match')
  })

  it('보고 중 방장 탭이 멈추면 가짜 send(roomId, sync, 본문, newRequestId()) 1회, PlayerChannel.send로 나간 보고 0 — #172', async () => {
    const { transport, player, advance } = await hostOnA()
    const tabBefore = player.sentTo('A').length

    player.tabSends('A', report(AT_12_04, { paused: true }))
    // newhost와 같은 순간이라 최소 간격 250ms가 찬 틱에 나간다.
    advance(250)

    expect(transport.sentTo('A').slice(1)).toStrictEqual([
      {
        roomId: 'A',
        requestId: 'Rq000002',
        body: {
          type: 'report',
          seq: 2,
          hostVersion: 3,
          cowatchEpisodeId: 525,
          provider: 'NETFLIX',
          videoId: '81234567',
          netflixVideoId: '81234567',
          positionMs: AT_12_04,
          status: 'PAUSED',
          cause: 'pause',
        },
      },
    ])
    expect(player.sentTo('A').slice(tabBefore)).toStrictEqual([])
  })

  it('send 결과가 not-connected여도 엔진에 넘기지 않아 화면 변화 0, 다시 보내지 않고 다음 tick은 예정대로 — #72', async () => {
    const { transport, advance } = await hostOnA()
    transport.sendResult = 'not-connected'
    const before = view()?.host

    advance(5_000)

    expect(view()?.host).toStrictEqual(before)
    expect(causesSent(transport, 'A')).toStrictEqual(['newhost', 'tick'])
  })

  it('보내기가 형식 위반으로 던지면 경고만 남기고 다음 보고는 예정대로 — 보내기 결과', async () => {
    const wiring = await hostOnA()
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
    vi.spyOn(wiring.transport, 'send').mockImplementation(() => {
      throw new Error('requestId 형식이 아닙니다')
    })

    wiring.advance(5_000)

    expect(warn).toHaveBeenCalledOnce()
    expect(view()?.host?.phase).toBe('reporting')
  })

  it('「다음 화」는 작품 조회 GET 1회 뒤 그 응답의 다음 회차 주소로 PlayerChannel.openTab — 작품 조회 결선', async () => {
    const { player, settle, titleGets } = await hostOnA()
    player.tabSends('A', report(1_400_000))

    syncActions('A').nextEpisode()
    await settle()

    expect(titleGets).toStrictEqual([TITLE_ID])
    expect(player.opened).toStrictEqual([{ roomId: 'A', url: urlOf(6) }])
  })

  it('방장 탭이 보낸 player/next-pressed는 「다음 화」처럼 작품 조회 GET 1회 뒤 6화 주소로 PlayerChannel.openTab — #191', async () => {
    const { player, settle, titleGets } = await hostOnA()
    player.tabSends('A', report(1_400_000))

    player.tabSends('A', { type: 'player/next-pressed' })
    await settle()

    expect(titleGets).toStrictEqual([TITLE_ID])
    expect(player.opened).toStrictEqual([{ roomId: 'A', url: urlOf(6) }])
  })

  it('「다음 화」로 연 6화가 이어보기 740,000에서 열리면 그 방 탭에 player/seek 0, 300 보고에 episode(300) 1회 — #197', async () => {
    const { transport, player, settle, advance } = await hostOnA()
    player.tabSends('A', report(1_400_000))
    syncActions('A').nextEpisode()
    await settle()
    const tabBefore = player.sentTo('A').length
    const sentBefore = transport.sentTo('A').length

    player.tabSends('A', report(740_000, { videoId: videoOf(6) }))
    advance(250)
    const moved = player.sentTo('A').slice(tabBefore)
    const beforeLanding = transport.sentTo('A').slice(sentBefore)
    player.tabSends('A', report(300, { videoId: videoOf(6) }))
    advance(250)

    expect(player.opened).toStrictEqual([{ roomId: 'A', url: urlOf(6) }])
    expect(moved).toStrictEqual([seekTo(0)])
    expect(beforeLanding).toStrictEqual([])
    expect(transport.sentTo('A').slice(sentBefore)).toMatchObject([
      {
        roomId: 'A',
        body: {
          cowatchEpisodeId: 525,
          provider: 'NETFLIX',
          videoId: videoOf(6),
          netflixVideoId: videoOf(6),
          positionMs: 300,
          cause: 'episode',
        },
      },
    ])
  })

  it('참가자 탭이 보낸 player/next-pressed는 작품 조회·openTab 0 — #191', async () => {
    const { transport, room, player, settle, titleGets } = startWiring()
    room.set('A')
    transport.setRooms(roomsOf('A'))
    transport.snapshot('A', snapshot(state()))
    player.tabSends('A', report(AT_12_04))
    await settle()

    player.tabSends('A', { type: 'player/next-pressed' })
    await settle()

    expect(titleGets).toStrictEqual([])
    expect(player.opened).toStrictEqual([])
  })

  it('작품 조회가 500이면 onTitle(null)로 열지 않고 canNext 그대로 — 작품 조회 결선', async () => {
    const { player, settle, titleGets, serveTitle } = await hostOnA()
    serveTitle(SERVER_ERROR)
    player.tabSends('A', report(1_400_000))

    syncActions('A').nextEpisode()
    await settle()

    expect(titleGets).toStrictEqual([TITLE_ID])
    expect(player.opened).toStrictEqual([])
    expect(view()?.host?.canNext).toBe(true)
  })

  it('패널 보임 포트가 숨음을 알린 동안 6화 episode 방송은 그 방 탭을 열지 않고(10,000ms 넘게), 다시 보이면 6화를 1회 연다 — #183 결선', async () => {
    const { transport, room, player, visibility, settle, advance } =
      startWiring()
    room.set('A')
    transport.setRooms(roomsOf('A'))
    transport.snapshot('A', snapshot(state()))
    player.tabSends('A', report(AT_12_04))
    await settle()
    const sentBefore = player.sentTo('A').length

    visibility.set(false)
    transport.broadcast(
      'A',
      state({
        ...onEpisode(6),
        syncVersion: V + 1,
        status: 'PAUSED',
        positionMs: 0,
        cause: 'episode',
      }),
    )
    advance(12_000)
    const openedWhileHidden = [...player.opened]
    visibility.set(true)
    advance(1_000)

    expect(openedWhileHidden).toStrictEqual([])
    expect(player.opened).toStrictEqual([{ roomId: 'A', url: urlOf(6) }])
    expect(player.sentTo('A').slice(sentBefore)).toStrictEqual([])
  })

  it('패널이 숨은 채 만든 엔진은 그 값으로 시작해 입장 맞춤의 다른 회차 열기를 미루고, 보이면 5화를 1회 연다 — #183 결선', async () => {
    const { transport, room, player, visibility, settle, advance } =
      startWiring()
    visibility.set(false)
    room.set('A')
    transport.setRooms(roomsOf('A'))
    transport.snapshot('A', snapshot(state()))
    player.tabSends('A', report(30_000, { videoId: '81234566' }))
    await settle()
    advance(1_000)
    const openedWhileHidden = [...player.opened]

    visibility.set(true)

    expect(openedWhileHidden).toStrictEqual([])
    expect(player.opened).toStrictEqual([{ roomId: 'A', url: urlOf(5) }])
  })

  it('「다시 연결」은 연결 모듈 reconnect를 1회 부른다 — 다시 연결', async () => {
    const { transport } = await hostOnA()

    syncActions('A').reconnect()

    expect(transport.reconnects).toBe(1)
  })

  it('걷으면 엔진·구독·타이머를 모두 풀고 화면 모델을 비운다 — 결선 걷기', async () => {
    const wiring = await hostOnA()
    const { transport, room, player, visibility, stop } = wiring

    stop()

    expect(visibility.subscriberCount()).toBe(0)
    expect(view()).toBeNull()
    expect(player.subscriberCount('A')).toBe(0)
    expect(transport.subscriptionCount('A')).toBe(0)
    expect(room.subscriptionCount('A')).toBe(0)
    expect(vi.getTimerCount()).toBe(0)
  })

  it('엔진이 받는 탭 메시지 타입은 ext-player 메시지 스키마에서 player/ready를 뺀 것과 같다 — 포트 타입', () => {
    expectTypeOf<TabToPanel>().toEqualTypeOf<
      Exclude<TabToPanelMessage, { type: 'player/ready' }>
    >()
  })
})
