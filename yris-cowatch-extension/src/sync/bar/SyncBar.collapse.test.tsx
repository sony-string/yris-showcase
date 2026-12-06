import { act, render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it } from 'vitest'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import { resetSyncActions } from '@/sync/engine/sync-actions'
import {
  resetSyncViewStore,
  useSyncViewStore,
} from '@/sync/engine/sync-view-store'
import type { SyncView } from '@/sync/engine/types'
import { pickBar } from '@/sync/bar/pick-bar'
import { SyncBar } from '@/sync/bar/SyncBar'
import {
  resetSyncBarUiStore,
  useSyncBarUiStore,
} from '@/sync/bar/sync-bar-ui-store'
import { renderSyncBar, updateView } from '@/sync/bar/test-render'
import {
  EP12,
  JUNHO,
  LOCAL,
  makeHostView,
  makeView,
} from '@/sync/bar/test-views'

afterEach(() => {
  resetSyncViewStore()
  resetSyncActions()
  resetSyncBarUiStore()
})

const DRIFT = makeView({ me: { syncNeeded: true, diffMs: -12_000 } })
const HOST_INTRO = makeHostView({ host: { becameHostAtMs: 98_000 } })
const HOST_GONE = (remainingMs: number) =>
  makeView({ notice: { kind: 'host-away', remainingMs } })
const HOST_SILENT = makeView({ notice: { kind: 'host-silent' } })

/** 접힌 채 시작한다(사용자가 앞서 접어 둔 패널). */
function startCollapsed() {
  useSyncBarUiStore.getState().toggle()
}

/** 보이는 글만 — 숨은 polite 영역(`sync-bar-announcer`)에 넣은 같은 글은 뺀다. */
const SHOWN = { ignore: 'script, style, [data-testid="sync-bar-announcer"] *' }

const expandButton = () =>
  screen.getByRole('button', { name: '싱크 바 펼치기' })
const collapseButton = () =>
  screen.getByRole('button', { name: '싱크 바 접기' })

describe('<SyncBar />', () => {
  it('Drift를 접으면 윗줄 「재생 중 · 12초 뒤」와 「싱크 바 펼치기」 aria-expanded false만 있고 카드가 없다 — #23', () => {
    startCollapsed()
    renderSyncBar(DRIFT)

    expect(screen.getByText('재생 중 · 12초 뒤')).toBeInTheDocument()
    expect(expandButton()).toHaveAttribute('aria-expanded', 'false')
    expect(
      screen.queryByText('방 기준보다 12초 뒤예요'),
    ).not.toBeInTheDocument()
    expect(
      screen.queryByRole('button', { name: '동기화' }),
    ).not.toBeInTheDocument()
  })

  it('방장에서 참가자(방장 준호)로 바뀌면 HostRevoked, 그 뒤 9,999ms까지 그대로이고 10,000ms에 InSync — #51', () => {
    const asParticipant = (nowMs: number) =>
      makeView({ nowMs, hostDisplay: JUNHO })
    renderSyncBar(makeHostView())

    updateView(asParticipant(100_000))
    expect(screen.getByText('참가자로 바뀜')).toBeInTheDocument()
    expect(
      screen.getByText('방장이 준호 님으로 바뀌었어요', { selector: 'p' }),
    ).toBeInTheDocument()

    updateView(asParticipant(109_999))
    expect(screen.getByText('참가자로 바뀜')).toBeInTheDocument()

    updateView(asParticipant(110_000))
    expect(screen.queryByText('참가자로 바뀜')).not.toBeInTheDocument()
    expect(screen.getByText('재생 중', SHOWN)).toBeInTheDocument()
  })

  it('방 A 방장인 채 지금 방이 B(참가자)로 바뀌면 B는 InSync이고 HostRevoked가 없다 — #51', () => {
    renderSyncBar(makeHostView(), 'A')

    showRoom('B', makeView({ hostDisplay: JUNHO }))

    expect(screen.queryByText('참가자로 바뀜')).not.toBeInTheDocument()
    expect(screen.getByText('재생 중', SHOWN)).toBeInTheDocument()
    expect(screen.getByText('방장 준호')).toBeInTheDocument()
  })

  it('방장 HostIntro를 접으면 윗줄 「재생 중」과 펼치기 버튼만 있고 카드가 없다 — #52', () => {
    startCollapsed()
    renderSyncBar(HOST_INTRO)

    expect(screen.getByText('재생 중')).toBeInTheDocument()
    expect(expandButton()).toBeInTheDocument()
    expect(screen.queryByText('내가 방장이에요')).not.toBeInTheDocument()
  })

  it('HostIntro에서 「싱크 바 접기」를 누르면 카드가 사라지고 펼치기로 바뀌며, 다시 누르면 돌아온다 — #87', async () => {
    const { user } = renderSyncBar(HOST_INTRO)

    await user.click(collapseButton())
    expect(screen.queryByText('내가 방장이에요')).not.toBeInTheDocument()
    expect(expandButton()).toHaveAttribute('aria-expanded', 'false')

    await user.click(expandButton())
    expect(screen.getByText('내가 방장이에요')).toBeInTheDocument()
    expect(collapseButton()).toHaveAttribute('aria-expanded', 'true')
  })

  it('펼친 동안엔 화살표가 위(뒤집힘), 접으면 아래를 본다', async () => {
    const { user } = renderSyncBar(HOST_INTRO)
    expect(collapseButton().querySelector('.rotate-180')).not.toBeNull()

    await user.click(collapseButton())
    expect(expandButton().querySelector('.rotate-180')).toBeNull()

    await user.click(expandButton())
    expect(collapseButton().querySelector('.rotate-180')).not.toBeNull()
  })

  it('접힌 채 Drift로 바뀌면 접힌 채이고 HostGone으로 바뀌면 펼쳐진다 — #88', () => {
    startCollapsed()
    renderSyncBar(makeView())

    updateView(DRIFT)
    expect(expandButton()).toBeInTheDocument()

    updateView(HOST_GONE(42_000))
    expect(collapseButton()).toHaveAttribute('aria-expanded', 'true')
    expect(screen.getByText('42초 뒤 새 방장이 정해져요')).toBeInTheDocument()
  })

  const autoExpand: [string, SyncView][] = [
    ['HostGone', HOST_GONE(42_000)],
    [
      'HostGoneSoon',
      makeView({ notice: { kind: 'host-away', remainingMs: null } }),
    ],
    ['HostSilent', HOST_SILENT],
    [
      'HostAd',
      makeView({ room: { status: 'AD' }, notice: { kind: 'host-ad' } }),
    ],
    ['HostRevoked', makeView({ hostDisplay: JUNHO })],
    ['ConnectionLost', makeView({ connection: 'stopped' })],
    ['Reconnecting', makeView({ connection: 'reconnecting' })],
    [
      'Completed',
      makeView({
        room: { episode: EP12, completed: true, finalEpisode: true },
      }),
    ],
    ['HostIntro', HOST_INTRO],
    [
      'HostNearEnd',
      makeHostView({
        room: { referenceMs: 1_340_000 },
        host: { canNext: true },
      }),
    ],
    ['NextWaiting', makeView({ me: { waitingNext: true } })],
    [
      'HostPausedPlay',
      makeHostView({ room: { status: 'PAUSED', referenceMs: 892_000 } }),
    ],
    [
      'HostFinalNearEnd',
      makeHostView({
        room: { episode: EP12, finalEpisode: true, referenceMs: 1_340_000 },
        finalNearEnd: true,
      }),
    ],
    [
      'HostPaused',
      makeView({ room: { status: 'PAUSED', referenceMs: 892_000 } }),
    ],
    [
      'FinalNearEnd',
      makeView({
        room: { episode: EP12, finalEpisode: true, referenceMs: 1_340_000 },
        finalNearEnd: true,
      }),
    ],
  ]

  const staysCollapsed: [string, SyncView][] = [
    [
      'OtherEpisode',
      makeView({ me: { video: 'other-episode', diffMs: null } }),
    ],
    ['NoVideo', makeView({ me: { video: 'none', diffMs: null } })],
    ['HostNoVideo', makeHostView({ me: { video: 'none', diffMs: null } })],
    [
      'HostOtherEpisode',
      makeHostView({ me: { video: 'other-episode', diffMs: null } }),
    ],
    ['Drift', DRIFT],
    ['Host', makeHostView()],
  ]

  /**
   * 접어 둔 채 카드 있는 저절로 펼치지 않는 변형(방장 HostOtherEpisode·참가자 NoVideo)에서 시작한다.
   * HostRevoked는 방장 → 참가자로 바뀌어야 생기므로 방장에서 시작한다.
   */
  function collapsedBefore(state: string, target: SyncView) {
    startCollapsed()
    const fromHost = target.role === 'host' || state === 'HostRevoked'
    renderSyncBar(
      fromHost
        ? makeHostView({ me: { video: 'other-episode', diffMs: null } })
        : makeView({ me: { video: 'none', diffMs: null } }),
    )
    expect(expandButton()).toBeInTheDocument()
  }

  it.each(autoExpand)('접힌 채 %s로 바뀌면 펼쳐진다 — #89', (state, target) => {
    if (state !== 'HostRevoked')
      expect(pickBar(target, LOCAL)?.state).toBe(state)
    collapsedBefore(state, target)

    updateView(target)

    expect(collapseButton()).toHaveAttribute('aria-expanded', 'true')
  })

  it.each(staysCollapsed)(
    '접힌 채 %s로 바뀌면 접힌 채다 — #89',
    (state, target) => {
      expect(pickBar(target, LOCAL)?.state).toBe(state)
      startCollapsed()
      renderSyncBar(target.role === 'host' ? HOST_INTRO : HOST_SILENT)
      expect(expandButton()).toBeInTheDocument()

      updateView(target)

      expect(expandButton()).toHaveAttribute('aria-expanded', 'false')
    },
  )

  it('Host를 접으면 버퍼링(HostRoomPaused)을 지나 다시 재생돼도 접힌 채이고, HostIntro를 접으면 10초 뒤 Host가 돼도 접힌 채다 — #130', async () => {
    const first = renderSyncBar(makeHostView())

    await first.user.click(collapseButton())
    updateView(
      makeHostView({ room: { status: 'BUFFERING', referenceMs: 892_000 } }),
    )
    updateView(makeHostView())

    expect(expandButton()).toHaveAttribute('aria-expanded', 'false')
    expect(screen.getByText('재생 중', SHOWN)).toBeInTheDocument()
    expect(
      screen.queryByText('내가 방장이에요', { selector: 'p' }),
    ).not.toBeInTheDocument()
    first.unmount()
    resetSyncBarUiStore()

    const { user } = renderSyncBar(HOST_INTRO)
    await user.click(collapseButton())
    updateView(
      makeHostView({ nowMs: 110_000, host: { becameHostAtMs: 98_000 } }),
    )

    expect(expandButton()).toHaveAttribute('aria-expanded', 'false')
    expect(
      screen.queryByText('내가 방장이에요', { selector: 'p' }),
    ).not.toBeInTheDocument()
  })

  it('Host 윗줄 왕관은 14px, 「재생 중」은 text-primary, 카드 왕관은 18px이고 참가자 InSync에는 왕관이 없다 — #131', () => {
    const host = renderSyncBar(makeHostView())

    const status = screen.getByText('재생 중', SHOWN).parentElement
    expect(status).toHaveClass('text-primary')
    expect(status?.querySelector('svg')).toHaveStyle({
      width: '14px',
      height: '14px',
    })
    const card = screen
      .getByText('내가 방장이에요', { selector: 'p' })
      .closest('div.bg-muted')
    expect(card?.querySelector('svg')).toHaveStyle({
      width: '18px',
      height: '18px',
    })
    host.unmount()

    renderSyncBar(makeView())

    const participant = screen.getByText('재생 중', SHOWN).parentElement
    expect(participant?.querySelector('svg')).toBeNull()
    expect(participant).not.toHaveClass('text-primary')
  })

  it('HostGone에서 사용자가 접으면 초가 바뀌어도 접힌 채다 — #90', async () => {
    const { user } = renderSyncBar(HOST_GONE(42_000))

    await user.click(collapseButton())
    updateView(HOST_GONE(41_000))

    expect(expandButton()).toBeInTheDocument()
    expect(screen.getByText('방장 연결 끊김')).toBeInTheDocument()
  })

  /** 지금 방을 바꾼다. 결선처럼 같은 흐름에서 그 방의 화면 모델(`view`)도 함께 넣는다. */
  function showRoom(roomId: string, view: SyncView | null) {
    act(() => {
      useOpenRoomsStore.getState().show(roomId)
      useSyncViewStore.setState({ view })
    })
  }

  it('접힌 채 지금 방이 B로 바뀌면 B의 첫 변형이 HostGone이어도 접힌 채이고, B 안에서 HostSilent로 바뀌면 펼쳐지며, 패널을 다시 열면 펼쳐진다 — #91', () => {
    startCollapsed()
    const { unmount } = renderSyncBar(DRIFT)

    showRoom('B', HOST_GONE(42_000))
    expect(expandButton()).toHaveAttribute('aria-expanded', 'false')
    expect(screen.getByText('방장 연결 끊김')).toBeInTheDocument()

    updateView(HOST_GONE(41_000))
    expect(expandButton()).toBeInTheDocument()

    updateView(HOST_SILENT)
    expect(collapseButton()).toHaveAttribute('aria-expanded', 'true')

    act(() => useSyncBarUiStore.getState().toggle())
    expect(expandButton()).toBeInTheDocument()
    unmount()

    // 패널을 다시 열면 패널 페이지가 새로 떠 접힘 스토어도 처음 값이다.
    resetSyncBarUiStore()
    render(<SyncBar />)
    expect(collapseButton()).toHaveAttribute('aria-expanded', 'true')
  })

  it('접힌 채 B로 바뀌는 사이 화면 모델이 비어 Loading을 지나도 B의 첫 변형 HostGone에는 접힌 채이고, B 안에서 HostSilent로 바뀌면 펼쳐진다 — #91', () => {
    startCollapsed()
    renderSyncBar(DRIFT)

    showRoom('B', null)
    expect(screen.getByText('싱크 불러오는 중…')).toBeInTheDocument()

    updateView(HOST_GONE(42_000))
    expect(expandButton()).toHaveAttribute('aria-expanded', 'false')

    updateView(HOST_SILENT)
    expect(collapseButton()).toHaveAttribute('aria-expanded', 'true')
    expect(
      screen.getByText('방장 신호가 없어요', { selector: 'p' }),
    ).toBeInTheDocument()
  })
})
