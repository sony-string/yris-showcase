import { describe, expect, it } from 'vitest'
import type { SyncView } from '@/sync/engine/types'
import { pickBar } from '@/sync/bar/pick-bar'
import {
  EP12,
  JUNHO,
  LOCAL,
  barTexts,
  makeHostView,
  makeView,
  type ViewPatch,
} from '@/sync/bar/test-views'

function texts(view: SyncView, local = LOCAL) {
  const model = pickBar(view, local)
  if (model === null) throw new Error('pickBar가 null을 돌려줬다')
  return barTexts(model)
}

/** 방장 준비중(방 시작 전). */
const HOST_READY: ViewPatch = { room: { status: 'PREPARING', referenceMs: 0 } }

/** 방장 PAUSED 14:52. */
const HOST_PAUSED: ViewPatch = {
  room: { status: 'PAUSED', referenceMs: 892_000 },
}

/** 방장 종료 회차 12화 90% 지남 — 「다음 화로」 없음, 마지막 회차 안내. */
const HOST_FINAL_NEAR_END: ViewPatch = {
  room: { episode: EP12, finalEpisode: true, referenceMs: 1_340_000 },
  host: { canNext: false, nextAtMs: null },
  finalNearEnd: true,
}

/** 방장 90% 지남 — 「다음 화로」를 누를 수 있음. */
const HOST_NEAR_END: ViewPatch = {
  room: { referenceMs: 1_340_000 },
  host: { canNext: true },
}

const NO_VIDEO = { video: 'none', diffMs: null } as const
const OTHER_EPISODE = { video: 'other-episode', diffMs: null } as const

describe('pickBar', () => {
  it('방 시작 전이면 HostReady 「준비중 · 0:00」, 「방을 만들었어요 · 내가 방장」 / 「넷플릭스에서 ▶ 재생 버튼을 누르면 모두 함께 시작해요」, 버튼 없음 — #24', () => {
    expect(texts(makeHostView(HOST_READY))).toMatchObject({
      state: 'HostReady',
      status: '준비중 · 0:00',
      title: '방을 만들었어요 · 내가 방장',
      body: '넷플릭스에서 ▶ 재생 버튼을 누르면 모두 함께 시작해요',
      button: null,
    })
  })

  it('준비중에 내 영상이 없으면 HostNoVideoReady 「준비중 · 0:00」, 「넷플릭스 재생 화면을 열면 시작할 수 있어요」, 버튼 다시 찾기 — #26', () => {
    const view = makeHostView({ ...HOST_READY, me: NO_VIDEO })

    expect(texts(view)).toMatchObject({
      state: 'HostNoVideoReady',
      status: '준비중 · 0:00',
      body: '넷플릭스 재생 화면을 열면 시작할 수 있어요',
      button: '다시 찾기',
    })
    expect(pickBar(view, LOCAL)?.card?.button).toBe('openRoomEpisode')
  })

  it('방장 PLAYING이면 Host 「재생 중」, 「내가 방장이에요」 / 「넷플릭스에서 조작하면 모두에게 적용돼요」, 토글 있음, 버튼 없음 — #27', () => {
    expect(texts(makeHostView())).toMatchObject({
      state: 'Host',
      status: '재생 중',
      host: null,
      title: '내가 방장이에요',
      body: '넷플릭스에서 조작하면 모두에게 적용돼요',
      toggle: 'open',
      button: null,
    })
  })

  it('방장이 된 지 10초 안이면 HostIntro 「넷플릭스에서 조작하면 모두에게 적용돼요」, 지나면 같은 카드의 Host, 준비중이면 HostReady — #28', () => {
    expect(
      texts(makeHostView({ host: { becameHostAtMs: 98_000 } })),
    ).toMatchObject({
      state: 'HostIntro',
      body: '넷플릭스에서 조작하면 모두에게 적용돼요',
    })
    expect(
      texts(makeHostView({ host: { becameHostAtMs: 90_000 } })),
    ).toMatchObject({
      state: 'Host',
      title: '내가 방장이에요',
      body: '넷플릭스에서 조작하면 모두에게 적용돼요',
    })
    const preparing = makeHostView({
      ...HOST_READY,
      host: { becameHostAtMs: 98_000 },
    })
    expect(texts(preparing).state).toBe('HostReady')
  })

  it('방장 PAUSED 14:52면 HostPausedPlay 「중지 · 14:52」, 재생 버튼 안내 카드 — #29', () => {
    expect(texts(makeHostView(HOST_PAUSED))).toMatchObject({
      state: 'HostPausedPlay',
      status: '중지 · 14:52',
      title: '방이 멈춰 있어요',
    })
  })

  it('방장 영상 없음은 PLAYING·PAUSED 둘 다 「내 화면 영상 없음」, 「넷플릭스 재생 화면을 열면 방 위치에 바로 맞춰요」, 버튼 다시 찾기 — #32', () => {
    const playing = makeHostView({ me: NO_VIDEO })
    const paused = makeHostView({ ...HOST_PAUSED, me: NO_VIDEO })

    for (const view of [playing, paused]) {
      expect(texts(view)).toMatchObject({
        state: 'HostNoVideo',
        status: '내 화면 영상 없음',
        body: '넷플릭스 재생 화면을 열면 방 위치에 바로 맞춰요',
        button: '다시 찾기',
      })
    }
  })

  it('방장 다른 회차면 맞추는 중이어도 「내 화면 다른 회차」, 「다른 회차를 보고 있어요」 / 「방은 5화를 보고 있어요. 5화로 가면 방 위치에 맞춰요」, 버튼 「5화로 이동」 — #33', () => {
    const view = makeHostView({
      me: OTHER_EPISODE,
      host: { phase: 'aligning' },
    })

    expect(texts(view)).toMatchObject({
      state: 'HostOtherEpisode',
      status: '내 화면 다른 회차',
      title: '다른 회차를 보고 있어요',
      body: '방은 5화를 보고 있어요. 5화로 가면 방 위치에 맞춰요',
      button: '5화로 이동',
    })
    expect(pickBar(view, LOCAL)?.card?.button).toBe('openRoomEpisode')
  })

  it('「다음 화」를 누를 수 있으면 HostNearEnd 「재생 중」, 「5화가 곧 끝나요」 / 「「다음 화로」를 누르면 모두 다음 화로 넘어가요」, 버튼 다음 화로 — #40', () => {
    const view = makeHostView(HOST_NEAR_END)

    expect(texts(view)).toMatchObject({
      state: 'HostNearEnd',
      status: '재생 중',
      title: '5화가 곧 끝나요',
      body: '「다음 화로」를 누르면 모두 다음 화로 넘어가요',
      button: '다음 화로',
    })
    expect(pickBar(view, LOCAL)?.card?.button).toBe('nextEpisode')
  })

  it('역할이 바뀐 지 10초 안이면 윗줄 「방장 준호」·「참가자로 바뀜」, 「방장이 준호 님으로 바뀌었어요」 / 「이제 준호 님을 따라 봐요」, 버튼 없음 — #50', () => {
    const view = makeView({ hostDisplay: JUNHO })

    expect(texts(view, { ...LOCAL, revokedSinceMs: 99_000 })).toMatchObject({
      state: 'HostRevoked',
      host: '방장 준호',
      status: '참가자로 바뀜',
      title: '방장이 준호 님으로 바뀌었어요',
      body: '이제 준호 님을 따라 봐요',
      button: null,
      alert: false,
    })
  })

  it('종료 회차는 90%를 지나면 HostFinalNearEnd이고 「다음 화로」가 없다 — #105', () => {
    const view = makeHostView(HOST_FINAL_NEAR_END)

    expect(texts(view)).toMatchObject({
      state: 'HostFinalNearEnd',
      status: '재생 중',
      title: '마지막 회차예요',
      button: null,
    })
  })

  it('첫 보고 맞춤 중이면 영상이 맞음·찾는 중 둘 다 HostAligning 「방 위치에 맞추는 중…」, 카드·토글 없음 — #119', () => {
    for (const video of ['match', 'finding'] as const) {
      const view = makeHostView({
        me: { video },
        host: { phase: 'aligning' },
      })

      expect(texts(view)).toMatchObject({
        state: 'HostAligning',
        status: '방 위치에 맞추는 중…',
        title: null,
        toggle: null,
      })
    }
  })

  it('방장 우선: 맞춤 중이어도 영상 없음·다른 회차가 먼저, 맞춤이 HostIntro보다, 「다음 화로」가 HostIntro보다 먼저다 — #120', () => {
    const aligning = { phase: 'aligning' as const }
    const cases: [ViewPatch, string][] = [
      [{ me: NO_VIDEO, host: aligning }, 'HostNoVideo'],
      [{ me: OTHER_EPISODE, host: aligning }, 'HostOtherEpisode'],
      [{ host: { ...aligning, becameHostAtMs: 98_000 } }, 'HostAligning'],
      [
        { ...HOST_NEAR_END, host: { canNext: true, becameHostAtMs: 98_000 } },
        'HostNearEnd',
      ],
    ]

    expect(cases.map(([patch]) => texts(makeHostView(patch)).state)).toEqual(
      cases.map(([, state]) => state),
    )
  })

  it('방장에게 방이 BUFFERING·AD면 둘 다 HostRoomPaused 「중지 · 14:52」, 카드 없음 — #121', () => {
    for (const status of ['BUFFERING', 'AD'] as const) {
      const view = makeHostView({ room: { status, referenceMs: 892_000 } })

      expect(texts(view)).toMatchObject({
        state: 'HostRoomPaused',
        status: '중지 · 14:52',
        title: null,
      })
    }
  })

  it('방장 표의 모든 변형과 ConnectionLost의 버튼은 다시 찾기·5화로 이동·다음 화로·다시 연결뿐이다 — #122', () => {
    const views: [string, SyncView][] = [
      ['HostNoVideoReady', makeHostView({ ...HOST_READY, me: NO_VIDEO })],
      ['HostNoVideo', makeHostView({ me: NO_VIDEO })],
      ['HostOtherEpisode', makeHostView({ me: OTHER_EPISODE })],
      ['HostAligning', makeHostView({ host: { phase: 'aligning' } })],
      ['HostNearEnd', makeHostView(HOST_NEAR_END)],
      ['HostReady', makeHostView(HOST_READY)],
      ['HostIntro', makeHostView({ host: { becameHostAtMs: 98_000 } })],
      ['HostPausedPlay', makeHostView(HOST_PAUSED)],
      ['HostFinalNearEnd', makeHostView(HOST_FINAL_NEAR_END)],
      ['Host', makeHostView()],
      [
        'HostRoomPaused',
        makeHostView({ room: { status: 'BUFFERING', referenceMs: 892_000 } }),
      ],
      ['ConnectionLost', makeHostView({ connection: 'stopped' })],
    ]

    const drawn = views.map(([, view]) => texts(view))

    expect(drawn.map((result) => result.state)).toStrictEqual(
      views.map(([state]) => state),
    )
    const buttons = new Set(drawn.map((result) => result.button))
    expect([...buttons].sort()).toStrictEqual(
      ['5화로 이동', '다시 연결', '다시 찾기', '다음 화로', null].sort(),
    )
  })

  it('종료 회차 90% 이상(finalNearEnd)이면 HostFinalNearEnd 「재생 중」, 「마지막 회차예요」 / 「12화가 끝나면 같이보기가 끝나요」, 버튼 없음·펼침 — #123', () => {
    expect(texts(makeHostView(HOST_FINAL_NEAR_END))).toMatchObject({
      state: 'HostFinalNearEnd',
      status: '재생 중',
      title: '마지막 회차예요',
      body: '12화가 끝나면 같이보기가 끝나요',
      button: null,
      toggle: 'open',
    })
  })

  it('방장이 멈춘 방(PAUSED)만 HostPausedPlay 「방이 멈춰 있어요」 / 「넷플릭스에서 ▶ 재생 버튼을 누르면 모두 함께 이어서 봐요」, BUFFERING·AD는 카드 없는 HostRoomPaused, 회차 끝 대기 멈춤은 HostNearEnd — #125', () => {
    const endHold = makeHostView({
      room: { status: 'PAUSED', referenceMs: 1_484_000 },
      host: { canNext: true },
    })

    expect(texts(makeHostView(HOST_PAUSED))).toMatchObject({
      state: 'HostPausedPlay',
      status: '중지 · 14:52',
      title: '방이 멈춰 있어요',
      body: '넷플릭스에서 ▶ 재생 버튼을 누르면 모두 함께 이어서 봐요',
      button: null,
      toggle: 'open',
    })
    for (const status of ['BUFFERING', 'AD'] as const) {
      expect(
        texts(makeHostView({ room: { status, referenceMs: 892_000 } })),
      ).toMatchObject({ state: 'HostRoomPaused', title: null, toggle: null })
    }
    expect(texts(endHold)).toMatchObject({
      state: 'HostNearEnd',
      button: '다음 화로',
    })
  })

  it('HostReady 본문은 「넷플릭스에서 ▶ 재생 버튼을 누르면 모두 함께 시작해요」이고 참가자 WaitingStart 본문은 그대로다 — #127', () => {
    const waiting = makeView({ room: { status: 'PREPARING', referenceMs: 0 } })

    expect(texts(makeHostView(HOST_READY)).body).toBe(
      '넷플릭스에서 ▶ 재생 버튼을 누르면 모두 함께 시작해요',
    )
    expect(texts(waiting)).toMatchObject({
      state: 'WaitingStart',
      body: '방장이 넷플릭스에서 재생하면 5화 처음부터 함께 시작해요',
    })
  })

  it('방장 우선: HostNearEnd > HostReady > HostIntro > HostPausedPlay > HostFinalNearEnd > Host·HostRoomPaused — #128', () => {
    const final = { finalNearEnd: true }
    const cases: [ViewPatch, string][] = [
      [{ ...HOST_NEAR_END, ...final }, 'HostNearEnd'],
      [{ ...HOST_READY, ...final }, 'HostReady'],
      [{ host: { becameHostAtMs: 98_000 }, ...final }, 'HostIntro'],
      [{ ...HOST_PAUSED, ...final }, 'HostPausedPlay'],
      [HOST_FINAL_NEAR_END, 'HostFinalNearEnd'],
      [
        { room: { status: 'BUFFERING', referenceMs: 892_000 }, ...final },
        'HostFinalNearEnd',
      ],
      [{}, 'Host'],
      [{ room: { status: 'AD', referenceMs: 892_000 } }, 'HostRoomPaused'],
    ]

    expect(cases.map(([patch]) => texts(makeHostView(patch)).state)).toEqual(
      cases.map(([, state]) => state),
    )
  })

  it('재생 중인 방장은 방을 만든 사람·다시 들어온 방장·넘겨받은 지 10초 지난 방장 모두 Host 「내가 방장이에요」이고, 버퍼링·맞춤 중에는 카드가 없다 — #129', () => {
    const hostCard = {
      state: 'Host',
      status: '재생 중',
      title: '내가 방장이에요',
      body: '넷플릭스에서 조작하면 모두에게 적용돼요',
      toggle: 'open',
      button: null,
    }
    const playing: ViewPatch[] = [
      {},
      { host: { becameHostAtMs: 90_000 } },
      { nowMs: 108_000, host: { becameHostAtMs: 98_000 } },
      { nowMs: 200_000, host: { becameHostAtMs: 98_000 } },
    ]
    for (const patch of playing) {
      expect(texts(makeHostView(patch))).toMatchObject(hostCard)
    }

    expect(
      texts(
        makeHostView({ room: { status: 'BUFFERING', referenceMs: 892_000 } }),
      ),
    ).toMatchObject({ state: 'HostRoomPaused', title: null, toggle: null })
    expect(texts(makeHostView({ host: { phase: 'aligning' } }))).toMatchObject({
      state: 'HostAligning',
      title: null,
      toggle: null,
    })
  })
})
