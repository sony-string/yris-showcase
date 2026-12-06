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
} from '@/sync/bar/test-views'
import type { BarModel } from '@/sync/bar/bar-model'

/** 고른 변형을 ko 문자열로 펼친다. 그리지 않으면 시험을 실패시킨다. */
function texts(view: SyncView | null, local = LOCAL) {
  const model = pickBar(view, local)
  if (model === null) throw new Error('pickBar가 null을 돌려줬다')
  return barTexts(model)
}

function picked(view: SyncView | null, local = LOCAL): BarModel | null {
  return pickBar(view, local)
}

describe('pickBar', () => {
  it('방 시작 전 준비중이면 WaitingStart, 윗줄 「준비중」, 본문 「방장이 넷플릭스에서 재생하면 5화 처음부터…」, 버튼 없음 — #1', () => {
    const view = makeView({ room: { status: 'PREPARING', referenceMs: 0 } })

    const result = texts(view)

    expect(result.state).toBe('WaitingStart')
    expect(result.status).toBe('준비중')
    expect(result.body).toBe(
      '방장이 넷플릭스에서 재생하면 5화 처음부터 함께 시작해요',
    )
    expect(result.button).toBeNull()
  })

  it('편성 방(scheduledStartsAt 12:00Z) 시작 전이면 WaitingStart 「준비중」 그대로, 카드는 「21:00에 자동으로 시작해요」 / 「편성 방송이라 … 5화 처음부터 재생돼요」, en도 KST 21:00 — 편성 방(FDH-337 N9)', () => {
    const view = makeView({ room: { status: 'PREPARING', referenceMs: 0 } })

    const model = pickBar(view, LOCAL, '2026-10-28T12:00:00Z')
    if (model === null) throw new Error('pickBar가 null을 돌려줬다')

    expect(barTexts(model)).toMatchObject({
      state: 'WaitingStart',
      status: '준비중',
      title: '21:00에 자동으로 시작해요',
      body: '편성 방송이라 시간이 되면 모두 함께 5화 처음부터 재생돼요',
      button: null,
      toggle: 'open',
    })
    expect(barTexts(model, 'en')).toMatchObject({
      title: 'Starts automatically at 21:00',
      body: "This is a scheduled broadcast, so everyone starts E5 from the beginning together when it's time",
    })
  })

  it('편성 시각은 기기 시간대와 상관없이 KST 24시간제다 — 15:30Z는 다음 날 「00:30」, +09:00 오프셋 21:30은 「21:30」 — 편성 방(FDH-337 N9)', () => {
    const view = makeView({ room: { status: 'PREPARING', referenceMs: 0 } })
    const title = (scheduledStartsAt: string) => {
      const model = pickBar(view, LOCAL, scheduledStartsAt)
      return model === null ? null : barTexts(model).title
    }

    expect(title('2026-10-28T15:30:00Z')).toBe('00:30에 자동으로 시작해요')
    expect(title('2026-10-28T21:30:00+09:00')).toBe('21:30에 자동으로 시작해요')
  })

  it('편성 방이 아니거나(null) 시각을 읽을 수 없으면 시작 전 카드는 「방장이 시작하기를 기다리는 중이에요」 그대로, 편성 방도 시작한 뒤엔 InSync — 편성 방(FDH-337 N9)', () => {
    const preparing = makeView({
      room: { status: 'PREPARING', referenceMs: 0 },
    })
    const waiting = {
      state: 'WaitingStart',
      status: '준비중',
      title: '방장이 시작하기를 기다리는 중이에요',
      body: '방장이 넷플릭스에서 재생하면 5화 처음부터 함께 시작해요',
    }

    for (const scheduledStartsAt of [null, 'not-a-time']) {
      const model = pickBar(preparing, LOCAL, scheduledStartsAt)
      expect(model && barTexts(model)).toMatchObject(waiting)
    }
    expect(pickBar(makeView(), LOCAL, '2026-10-28T12:00:00Z')?.state).toBe(
      'InSync',
    )
  })

  it('기본 v에 차이 −2,000이면 InSync 「재생 중」, 카드·토글 없음 — #5', () => {
    const result = texts(makeView({ me: { diffMs: -2_000 } }))

    expect(result.state).toBe('InSync')
    expect(result.status).toBe('재생 중')
    expect(result.title).toBeNull()
    expect(result.toggle).toBeNull()
  })

  it('맞춘 지 3초 안이면 「재생 중 · 12:04로 맞춤」, 3초가 지나면 InSync — #6', () => {
    expect(texts(makeView({ me: { alignedAtMs: 99_000 } }))).toMatchObject({
      state: 'Snapped',
      status: '재생 중 · 12:04로 맞춤',
    })
    expect(texts(makeView({ me: { alignedAtMs: 97_000 } }))).toMatchObject({
      state: 'InSync',
      status: '재생 중',
    })
  })

  it('안내를 처음 그린 순간의 기준 위치로 시각을 고정해 now·기준이 바뀌어도 「12:04로 맞춤」이다 — #7', () => {
    const view = makeView({
      nowMs: 101_000,
      room: { referenceMs: 726_000 },
      me: { alignedAtMs: 99_000 },
    })

    const result = texts(view, { ...LOCAL, noticeTimeMs: 724_000 })

    expect(result.status).toBe('재생 중 · 12:04로 맞춤')
  })

  it('앞섬을 되돌린 지 3초 안이면 「재생 중 · 12:04로 맞췄어요」, 카드 없음 — #8', () => {
    const result = texts(makeView({ me: { aheadCorrectedAtMs: 99_500 } }))

    expect(result.state).toBe('AheadSnapped')
    expect(result.status).toBe('재생 중 · 12:04로 맞췄어요')
    expect(result.title).toBeNull()
  })

  it('12초 뒤처지면 Drift 「재생 중 · 12초 뒤」, 카드 「방 기준보다 12초 뒤예요」, 버튼 동기화 — #9', () => {
    const view = makeView({ me: { syncNeeded: true, diffMs: -12_000 } })

    const result = texts(view)

    expect(result.state).toBe('Drift')
    expect(result.status).toBe('재생 중 · 12초 뒤')
    expect(result.title).toBe('방 기준보다 12초 뒤예요')
    expect(result.button).toBe('동기화')
    expect(picked(view)?.card?.button).toBe('resync')
  })

  it('맞추는 중이면 Syncing 「방 기준으로 맞추는 중…」, 버튼 없음 — #10', () => {
    const view = makeView({
      me: { syncing: true, syncNeeded: true, diffMs: -12_000 },
    })

    const result = texts(view)

    expect(result.state).toBe('Syncing')
    expect(result.status).toBe('방 기준으로 맞추는 중…')
    expect(result.button).toBeNull()
  })

  it('방이 14:52에서 중지면 HostPaused 「중지 · 14:52」 — #11', () => {
    const view = makeView({ room: { status: 'PAUSED', referenceMs: 892_000 } })

    expect(texts(view)).toMatchObject({
      state: 'HostPaused',
      status: '중지 · 14:52',
    })
  })

  it('중지인데 1분 뒤처지면 「중지 · 1분 뒤」와 멈춘 위치 안내 — #12', () => {
    const view = makeView({
      room: { status: 'PAUSED', referenceMs: 892_000 },
      me: { syncNeeded: true, diffMs: -60_000 },
    })

    const result = texts(view)

    expect(result.state).toBe('PausedDrift')
    expect(result.status).toBe('중지 · 1분 뒤')
    expect(result.title).toBe('방은 14:52에서 중지됐어요')
    expect(result.body).toBe(
      '14:52까지 재생한 뒤 멈춰요. 동기화하면 바로 14:52로 가요',
    )
  })

  it('다른 회차를 보면 「재생 중 · 다른 회차」, 버튼 「5화로 이동」 — #13', () => {
    const view = makeView({ me: { video: 'other-episode', diffMs: null } })

    const result = texts(view)

    expect(result.state).toBe('OtherEpisode')
    expect(result.status).toBe('재생 중 · 다른 회차')
    expect(result.body).toBe('방은 5화를 보고 있어요')
    expect(result.button).toBe('5화로 이동')
    expect(picked(view)?.card?.button).toBe('openRoomEpisode')
  })

  it('다음 화 대기중이면 NextWaiting, 윗줄 「다음 화 대기중」, 「방장이 넘기면 다음 화로 가요」, 버튼 없음 — #14', () => {
    const result = texts(makeView({ me: { waitingNext: true } }))

    expect(result).toMatchObject({
      state: 'NextWaiting',
      status: '다음 화 대기중',
      title: '방장이 넘기면 다음 화로 가요',
      body: '5화 끝에서 멈춰 기다려요',
      button: null,
    })
  })

  it('종료 회차의 다음 화 대기중이면 제목 「방장 화면이 끝나면 시청이 끝나요」 — #15', () => {
    const view = makeView({
      room: { episode: EP12, finalEpisode: true },
      me: { waitingNext: true },
    })

    expect(texts(view)).toMatchObject({
      state: 'NextWaiting',
      title: '방장 화면이 끝나면 시청이 끝나요',
    })
  })

  it('12화가 끝나 방이 닫히면 Completed 「시청 완료」, 「…마지막 회차(12화)가 끝났어요」, 버튼 없음 — #16', () => {
    const room = { episode: EP12, completed: true, finalEpisode: true }
    const participant = texts(makeView({ room, closed: 'ended' }))
    const host = texts(makeHostView({ room, closed: 'ended' }))

    expect(participant).toMatchObject({
      state: 'Completed',
      status: '시청 완료',
      body: '방에서 정한 마지막 회차(12화)가 끝났어요',
      button: null,
    })
    expect(host).toMatchObject({ state: 'Completed', button: null })
  })

  it('영상이 없으면 「싱크 멈춤」, 「영상이 보이지 않습니다」, 버튼 다시 찾기 — #17', () => {
    const view = makeView({ me: { video: 'none', diffMs: null } })

    const result = texts(view)

    expect(result.state).toBe('NoVideo')
    expect(result.status).toBe('싱크 멈춤')
    expect(result.title).toBe('영상이 보이지 않습니다')
    expect(result.button).toBe('다시 찾기')
    expect(picked(view)?.card?.button).toBe('openRoomEpisode')
  })

  it('다시 연결하는 중이면 Reconnecting, 버튼 없음 — #18', () => {
    const result = texts(makeView({ connection: 'reconnecting' }))

    expect(result.state).toBe('Reconnecting')
    expect(result.title).toBe('연결이 끊겨 다시 연결하는 중이에요')
    expect(result.button).toBeNull()
  })

  it('v·room이 없거나 구독 중이면 셋 다 Loading 「싱크 불러오는 중…」, 토글 없음 — #19', () => {
    const views = [
      null,
      makeView({ room: null }),
      makeView({ connection: 'subscribing' }),
    ]

    for (const view of views) {
      expect(texts(view)).toMatchObject({
        state: 'Loading',
        status: '싱크 불러오는 중…',
        toggle: null,
      })
    }
  })

  it('강퇴로 닫히면 연결이 멈춰도 null — 아무것도 그리지 않는다 — #20', () => {
    const view = makeView({ closed: 'kicked', connection: 'stopped' })

    expect(pickBar(view, LOCAL)).toBeNull()
  })

  it('방이 종료되면 방장 PLAYING이어도 윗줄만 「시즌 1 · 5화」·「방 종료」, 카드·토글 없음 — #21', () => {
    const view = makeHostView({ closed: 'ended' })

    expect(texts(view)).toMatchObject({
      state: 'Collapsed',
      episode: '시즌 1 · 5화',
      status: '방 종료',
      title: null,
      toggle: null,
    })
  })

  it('연결이 stopped·failed면 둘 다 ConnectionLost, 버튼 다시 연결 — #22', () => {
    for (const connection of ['stopped', 'failed'] as const) {
      const view = makeView({ connection })

      expect(texts(view)).toMatchObject({
        state: 'ConnectionLost',
        title: '연결이 끊겼어요',
        button: '다시 연결',
        alert: true,
      })
      expect(picked(view)?.card?.button).toBe('reconnect')
    }
  })

  it('끝남이 연결 멈춤·차이보다 먼저다 — #53', () => {
    const view = makeView({
      connection: 'stopped',
      room: { completed: true },
      me: { syncNeeded: true, diffMs: -12_000 },
    })

    expect(texts(view).state).toBe('Completed')
  })

  it('내 영상 없음이 차이·광고 안내보다 먼저다 — #54', () => {
    const view = makeView({
      room: { status: 'AD' },
      notice: { kind: 'host-ad' },
      me: { video: 'none', syncNeeded: true, diffMs: -12_000 },
    })

    expect(texts(view).state).toBe('NoVideo')
  })

  it('링크가 없으면 참가자 NoVideo·방장 준비중 HostNoVideoReady·방장 HostOtherEpisode 셋 다 버튼 없이 링크 없음 본문이다 — #58', () => {
    const participant = makeView({
      room: { link: 'missing' },
      me: { video: 'none', diffMs: null },
    })
    const hostReady = makeHostView({
      room: { link: 'missing', status: 'PREPARING', referenceMs: 0 },
      me: { video: 'none', diffMs: null },
    })
    const hostOther = makeHostView({
      room: { link: 'missing' },
      me: { video: 'other-episode', diffMs: null },
    })

    for (const view of [participant, hostReady, hostOther]) {
      expect(texts(view)).toMatchObject({
        button: null,
        body: '이 회차는 넷플릭스 링크가 없어 열 수 없어요',
      })
      expect(picked(view)?.card?.button).toBeNull()
    }
  })

  it('회차 번호가 없으면 「회차 정보 없음」·버튼 「방 회차로 이동」, 시즌이 없으면 「5화」, 방장 이름이 없으면 「방장 알 수 없음」, en은 「S1 · E5」 — #64', () => {
    const noEpisode = makeView({
      room: {
        episode: { cowatchEpisodeId: 525, season: null, episode: null },
      },
      me: { video: 'other-episode', diffMs: null },
    })
    const noSeason = makeView({
      room: { episode: { cowatchEpisodeId: 525, season: null, episode: 5 } },
    })
    const noName = makeView({
      hostDisplay: { nickname: null, nicknameCode: null },
    })
    const enModel = pickBar(makeView(), LOCAL)

    expect(texts(noEpisode)).toMatchObject({
      episode: '회차 정보 없음',
      button: '방 회차로 이동',
      body: '방은 ?화를 보고 있어요',
    })
    expect(texts(noSeason).episode).toBe('5화')
    expect(texts(noName).host).toBe('방장 알 수 없음')
    expect(texts(makeView({ hostDisplay: null })).host).toBe('방장 알 수 없음')
    expect(enModel && barTexts(enModel, 'en').episode).toBe('S1 · E5')
  })

  it('방장이 끊기고 42초 남았으면 HostGone, 윗줄 「방장 연결 끊김」, 「방장 연결이 끊겼어요」 / 「42초 뒤 새 방장이 정해져요」, 버튼 없음 — #111', () => {
    const view = makeView({
      notice: { kind: 'host-away', remainingMs: 42_000 },
    })

    expect(texts(view)).toMatchObject({
      state: 'HostGone',
      status: '방장 연결 끊김',
      title: '방장 연결이 끊겼어요',
      body: '42초 뒤 새 방장이 정해져요',
      button: null,
      alert: false,
    })
  })

  it('끊김 초는 그 틱의 남은 시간을 올려 41,001 → 42초, 41,000 → 41초, 1 → 1초다 — #112', () => {
    const body = (remainingMs: number) =>
      texts(makeView({ notice: { kind: 'host-away', remainingMs } })).body

    expect([41_001, 41_000, 1].map(body)).toStrictEqual([
      '42초 뒤 새 방장이 정해져요',
      '41초 뒤 새 방장이 정해져요',
      '1초 뒤 새 방장이 정해져요',
    ])
  })

  it('남은 시간을 모르면 HostGoneSoon, 윗줄 「방장 연결 끊김」, 본문 「곧 새 방장이 정해져요」, 숫자 없음 — #113', () => {
    const view = makeView({ notice: { kind: 'host-away', remainingMs: null } })

    const result = texts(view)

    expect(result).toMatchObject({
      state: 'HostGoneSoon',
      status: '방장 연결 끊김',
      title: '방장 연결이 끊겼어요',
      body: '곧 새 방장이 정해져요',
      button: null,
    })
    expect(`${result.status} ${result.body}`).not.toMatch(/\d/)
  })

  it('새 방장 첫 보고 전이면 윗줄 「방장 준호」·「새 방장 연결 중…」, 카드·토글 없음 — #114', () => {
    const view = makeView({ hostDisplay: JUNHO, notice: { kind: 'new-host' } })

    expect(texts(view)).toMatchObject({
      state: 'NewHostConnecting',
      host: '방장 준호',
      status: '새 방장 연결 중…',
      title: null,
      toggle: null,
    })
  })

  it('방장 신호가 없으면 HostSilent 「방장 신호 없음」, 「방장 신호가 없어요」 / 「마지막 신호대로 이어 가요…」, 버튼 없음 — #115', () => {
    const view = makeView({ notice: { kind: 'host-silent' } })

    expect(texts(view)).toMatchObject({
      state: 'HostSilent',
      status: '방장 신호 없음',
      title: '방장 신호가 없어요',
      body: '마지막 신호대로 이어 가요. 신호가 오면 바로 맞춰요',
      button: null,
    })
  })

  it('방장이 광고 중이면 HostAd 「방장 광고 대기」, 「방장이 광고를 보고 있어요」 / 「광고가 끝나면 함께 이어 봐요」, 버튼 없음 — #116', () => {
    const view = makeView({
      room: { status: 'AD' },
      notice: { kind: 'host-ad' },
    })

    expect(texts(view)).toMatchObject({
      state: 'HostAd',
      status: '방장 광고 대기',
      title: '방장이 광고를 보고 있어요',
      body: '광고가 끝나면 함께 이어 봐요',
      button: null,
    })
  })

  it('방장이 버퍼링 중이면 HostBuffering 「방장 버퍼링 대기」, 카드·토글 없음 — #117', () => {
    const view = makeView({
      room: { status: 'BUFFERING' },
      notice: { kind: 'host-buffering' },
    })

    expect(texts(view)).toMatchObject({
      state: 'HostBuffering',
      status: '방장 버퍼링 대기',
      title: null,
      toggle: null,
    })
  })

  it('안내가 차이·다음 화 대기중·준비중보다 먼저이고 다른 회차가 안내보다 먼저다 — #118', () => {
    const away = { kind: 'host-away', remainingMs: 42_000 } as const
    const overDrift = makeView({
      notice: away,
      me: { syncNeeded: true, diffMs: -12_000, waitingNext: true },
    })
    const overPreparing = makeView({
      notice: { kind: 'host-silent' },
      room: { status: 'PREPARING', referenceMs: 0 },
    })
    const underOther = makeView({
      notice: away,
      me: { video: 'other-episode', diffMs: null },
    })

    expect(texts(overDrift).state).toBe('HostGone')
    expect(texts(overPreparing).state).toBe('HostSilent')
    expect(texts(underOther).state).toBe('OtherEpisode')
  })

  it('종료 회차 90% 이상(finalNearEnd)이면 FinalNearEnd, 윗줄 「방장 미나」·「재생 중」, 「마지막 회차예요」 / 「12화가 끝나면 같이보기가 끝나요」, 버튼 없음·펼침 — #124', () => {
    const view = makeView({
      room: { episode: EP12, finalEpisode: true, referenceMs: 1_340_000 },
      finalNearEnd: true,
    })

    expect(texts(view)).toMatchObject({
      state: 'FinalNearEnd',
      host: '방장 미나',
      status: '재생 중',
      title: '마지막 회차예요',
      body: '12화가 끝나면 같이보기가 끝나요',
      button: null,
      toggle: 'open',
    })
  })

  it('방이 중지(기준 3초 이내)면 HostPaused 「중지 · 14:52」, 「방장이 멈췄어요」 / 「방장이 재생하면 함께 이어져요」, 버튼 없음·펼침 — 「재생 버튼」을 말하지 않는다 — #126', () => {
    const view = makeView({ room: { status: 'PAUSED', referenceMs: 892_000 } })

    const result = texts(view)

    expect(result).toMatchObject({
      state: 'HostPaused',
      status: '중지 · 14:52',
      title: '방장이 멈췄어요',
      body: '방장이 재생하면 함께 이어져요',
      button: null,
      toggle: 'open',
    })
    expect(`${result.title} ${result.body}`).not.toMatch(/재생 버튼/)
  })

  it('참가자 우선: Drift·PausedDrift > AheadSnapped > Snapped > HostPaused > FinalNearEnd > InSync, 다음 화 대기중이 마지막 회차보다 먼저다 — #128', () => {
    const final = {
      room: { episode: EP12, finalEpisode: true, referenceMs: 1_340_000 },
      finalNearEnd: true,
    }
    const paused = {
      ...final,
      room: { ...final.room, status: 'PAUSED' as const },
    }
    const cases: [SyncView, string][] = [
      [makeView({ ...final, me: { waitingNext: true } }), 'NextWaiting'],
      [
        makeView({ ...final, me: { syncNeeded: true, diffMs: -12_000 } }),
        'Drift',
      ],
      [
        makeView({ ...paused, me: { syncNeeded: true, diffMs: -60_000 } }),
        'PausedDrift',
      ],
      [
        makeView({ ...final, me: { aheadCorrectedAtMs: 99_500 } }),
        'AheadSnapped',
      ],
      [makeView({ ...final, me: { alignedAtMs: 99_000 } }), 'Snapped'],
      [makeView(paused), 'HostPaused'],
      [makeView(final), 'FinalNearEnd'],
      [makeView({ room: final.room }), 'InSync'],
    ]

    expect(cases.map(([view]) => texts(view).state)).toEqual(
      cases.map(([, state]) => state),
    )
  })

  it.each([
    { kind: 'host-away', remainingMs: 42_000 },
    { kind: 'new-host' },
  ] as const)(
    '비회원 곧 끝남 안내가 떠 있으면($kind) 방장 부재 변형을 그리지 않고 방 상태 줄로 둔다',
    (notice) => {
      const view = makeView({ notice })

      const result = texts(view, { ...LOCAL, closing: true })

      expect(result.state).toBe('InSync')
      expect(result.status).toBe('재생 중')
      // 곧 끝남이 아니면 지금처럼 방장 부재 변형이다.
      expect(texts(view).state).toMatch(/^(HostGone|NewHostConnecting)$/)
    },
  )
})
