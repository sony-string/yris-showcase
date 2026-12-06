import { act, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it } from 'vitest'
import { i18n } from '@/lib/i18n'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import { resetSyncActions } from '@/sync/engine/sync-actions'
import {
  resetSyncViewStore,
  useSyncViewStore,
} from '@/sync/engine/sync-view-store'
import type { SyncView } from '@/sync/engine/types'
import { SyncBar } from '@/sync/bar/SyncBar'
import { resetSyncBarUiStore } from '@/sync/bar/sync-bar-ui-store'
import { renderSyncBar, updateView } from '@/sync/bar/test-render'
import {
  JUNHO,
  makeHostView,
  makeView,
  type ViewPatch,
} from '@/sync/bar/test-views'

afterEach(() => {
  resetSyncViewStore()
  resetSyncActions()
  resetSyncBarUiStore()
})

const button = (name: string) => screen.getByRole('button', { name })

/**
 * 숨은 polite 영역. Astryx Button마다 자기 로딩용 `role="status"` 영역을 두어 역할로는 가리지
 * 못해 시험 ID로 찾는다(testing.md 최후 수단).
 */
const announcer = () => screen.getByTestId('sync-bar-announcer')

/**
 * polite 영역의 변화를 지켜본다. `take()`는 지난 `take()` 뒤 쌓인 것을 준다 — `reads`는 화면
 * 낭독기가 새로 읽을 것(글이 있는 노드가 들어오거나 글자가 바뀜), `mutations`는 모든 변화다.
 * 같은 글자로 그대로 두면 React가 DOM을 건드리지 않아 둘 다 0이다.
 */
function watchAnnouncer() {
  const observer = new MutationObserver(() => {})
  observer.observe(announcer(), {
    childList: true,
    characterData: true,
    subtree: true,
  })
  return {
    take() {
      const records = observer.takeRecords()
      const reads = records.filter((record) =>
        record.type === 'characterData'
          ? record.target.textContent !== ''
          : [...record.addedNodes].some((node) => node.textContent !== ''),
      ).length
      return { reads, mutations: records.length }
    },
    stop: () => observer.disconnect(),
  }
}

const drift = (diffMs: number) => makeView({ me: { syncNeeded: true, diffMs } })

const hostGone = (remainingMs: number | null) =>
  makeView({ notice: { kind: 'host-away', remainingMs } })

const HOST_NEAR_END = makeHostView({
  room: { referenceMs: 1_340_000 },
  host: { canNext: true },
})

describe('<SyncBar />', () => {
  it('ko → en으로 바꾸면 Drift가 다시 마운트 없이 바로 영어가 된다 — #92', async () => {
    renderSyncBar(drift(-12_000))
    const syncButton = button('동기화')

    await act(() => i18n.changeLanguage('en'))

    expect(screen.getByText('Playing · 12s behind')).toBeInTheDocument()
    expect(screen.getByText("You're 12s behind the room")).toBeInTheDocument()
    expect(button('Sync now')).toBe(syncButton)
  })

  it('맞춤 안내를 처음 그린 순간의 기준 위치로 시각을 고정해 그 뒤 기준이 바뀌어도 「12:04로 맞춤」이다 — #6, #7', () => {
    const snapped = (nowMs: number, referenceMs: number) =>
      makeView({ nowMs, room: { referenceMs }, me: { alignedAtMs: 99_000 } })
    renderSyncBar(snapped(100_000, 724_000))

    updateView(snapped(101_000, 726_000))
    expect(screen.getByText('재생 중 · 12:04로 맞춤')).toBeInTheDocument()

    updateView(snapped(101_900, 727_000))
    expect(screen.getByText('재생 중 · 12:04로 맞춤')).toBeInTheDocument()
    expect(screen.queryByText(/12:07/)).not.toBeInTheDocument()
  })

  it('앞섬 되돌림 안내도 처음 그린 순간의 기준 위치로 시각을 고정해 그 뒤 기준이 바뀌어도 「12:04로 맞췄어요」이다 — #8', () => {
    const corrected = (nowMs: number, referenceMs: number) =>
      makeView({
        nowMs,
        room: { referenceMs },
        me: { aheadCorrectedAtMs: 99_500 },
      })
    renderSyncBar(corrected(100_000, 724_000))
    expect(screen.getByText('재생 중 · 12:04로 맞췄어요')).toBeInTheDocument()

    updateView(corrected(101_000, 726_000))
    expect(screen.getByText('재생 중 · 12:04로 맞췄어요')).toBeInTheDocument()

    updateView(corrected(102_400, 727_000))
    expect(screen.getByText('재생 중 · 12:04로 맞췄어요')).toBeInTheDocument()
  })

  it.each<[string, ViewPatch]>([
    ['Syncing', { me: { syncing: true, syncNeeded: true } }],
    ['HostBuffering', { notice: { kind: 'host-buffering' } }],
  ])(
    '맞춤 안내가 %s에 가려 있다 처음 그려지면 그 순간의 기준 위치로 시각을 고정한다 — #7',
    (_hiddenBy, hiding) => {
      const aligned = (nowMs: number, referenceMs: number) => ({
        nowMs,
        room: { referenceMs },
        me: { alignedAtMs: 99_000 },
      })
      // 안내 조건은 100,000(12:04)부터 참이지만 더 위 변형이 윗줄을 가린다.
      renderSyncBar(
        makeView({
          ...aligned(100_000, 724_000),
          ...hiding,
          me: { alignedAtMs: 99_000, ...hiding.me },
        }),
      )
      expect(screen.queryByText(/맞춤/)).not.toBeInTheDocument()

      updateView(makeView(aligned(101_000, 726_000)))
      expect(screen.getByText('재생 중 · 12:06으로 맞춤')).toBeInTheDocument()

      updateView(makeView(aligned(101_500, 727_000)))
      expect(screen.getByText('재생 중 · 12:06으로 맞춤')).toBeInTheDocument()
    },
  )

  it('InSync → Drift면 polite 영역에 「방 기준보다 12초 뒤예요」를 1회 넣고 13초가 돼도 새로 넣지 않는다 — #94', () => {
    renderSyncBar(makeView())
    const watch = watchAnnouncer()

    updateView(drift(-12_000))
    expect(watch.take().reads).toBe(1)
    updateView(drift(-13_000))

    expect(announcer()).toHaveTextContent('방 기준보다 12초 뒤예요')
    expect(watch.take().mutations).toBe(0)
  })

  it('HostGone 42 → 41 → … → HostGoneSoon이면 polite에 시작 때 「방장 연결이 끊겼어요」 1회, 초에는 넣지 않고 HostGoneSoon에서 「곧 새 방장이 정해져요」 1회 — #95', () => {
    renderSyncBar(makeView())
    const watch = watchAnnouncer()

    updateView(hostGone(42_000))
    expect(watch.take().reads).toBe(1)
    expect(announcer()).toHaveTextContent('방장 연결이 끊겼어요')

    for (const remainingMs of [41_000, 40_000, 1_000]) {
      updateView(hostGone(remainingMs))
    }
    expect(watch.take().mutations).toBe(0)

    updateView(hostGone(null))
    expect(watch.take().reads).toBe(1)
    expect(announcer()).toHaveTextContent('곧 새 방장이 정해져요')
  })

  it('경고 카드가 끼었다 같은 변형으로 돌아오면 같은 제목 대신 본문을 넣는다(Drift → ConnectionLost → Drift)', () => {
    renderSyncBar(makeView())
    const watch = watchAnnouncer()

    updateView(drift(-12_000))
    expect(watch.take().reads).toBe(1)

    updateView(makeView({ connection: 'stopped' }))
    expect(screen.getByRole('alert')).toHaveTextContent('연결이 끊겼어요')
    expect(watch.take().mutations).toBe(0)

    updateView(drift(-12_000))
    expect(watch.take().reads).toBe(1)
    expect(announcer()).toHaveTextContent(
      '뒤로 가거나 멈추는 건 자유예요. 방보다 앞서 갈 수는 없어요',
    )
  })

  it('ConnectionLost 카드는 role="alert"로 그리고 polite 영역은 바꾸지 않는다 — #96', () => {
    renderSyncBar(makeView())
    const watch = watchAnnouncer()

    updateView(makeView({ connection: 'stopped' }))

    expect(screen.getByRole('alert')).toHaveTextContent('연결이 끊겼어요')
    expect(announcer()).toBeEmptyDOMElement()
    expect(watch.take().mutations).toBe(0)
  })

  it.each<[string, SyncView, SyncView, string]>([
    ['HostGone', makeView(), hostGone(42_000), '방장 연결이 끊겼어요'],
    [
      'HostRevoked',
      makeHostView(),
      makeView({ hostDisplay: JUNHO }),
      '방장이 준호 님으로 바뀌었어요',
    ],
  ])(
    '%s 카드는 role="alert" 없이 polite 영역에 1회 넣는다 — #96',
    (_state, before, after, title) => {
      renderSyncBar(before)
      const watch = watchAnnouncer()

      updateView(after)

      expect(screen.getByText(title, { selector: 'p' })).toBeInTheDocument()
      expect(screen.queryByRole('alert')).not.toBeInTheDocument()
      expect(watch.take().reads).toBe(1)
      expect(announcer()).toHaveTextContent(title)
    },
  )

  it('HostNearEnd에서 Tab은 접기 → 다음 화로 순서다 — #98', async () => {
    const { user } = renderSyncBar(HOST_NEAR_END)

    for (const element of [button('싱크 바 접기'), button('다음 화로')]) {
      await user.tab()
      expect(element).toHaveFocus()
    }
  })

  it('채팅 입력창에 포커스가 있으면 Drift·HostGone·ConnectionLost가 떠도 포커스가 그대로다 — #99', async () => {
    const user = userEvent.setup()
    useOpenRoomsStore.getState().show('R')
    useSyncViewStore.setState({ view: makeView() })
    render(
      <>
        <SyncBar />
        <input aria-label="채팅 입력" />
      </>,
    )
    const chatInput = screen.getByRole('textbox', { name: '채팅 입력' })
    await user.click(chatInput)

    updateView(drift(-12_000))
    expect(chatInput).toHaveFocus()

    updateView(hostGone(42_000))
    expect(
      screen.getByText('방장 연결이 끊겼어요', { selector: 'p' }),
    ).toBeInTheDocument()
    expect(chatInput).toHaveFocus()

    updateView(makeView({ connection: 'stopped' }))
    expect(screen.getByRole('alert')).toBeInTheDocument()
    expect(chatInput).toHaveFocus()
  })
})
