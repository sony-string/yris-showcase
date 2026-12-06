import { act, screen } from '@testing-library/react'
import { afterEach, describe, expect, it } from 'vitest'
import { resetSyncActions } from '@/sync/engine/sync-actions'
import { resetSyncViewStore } from '@/sync/engine/sync-view-store'
import { resetSyncBarUiStore } from '@/sync/bar/sync-bar-ui-store'
import {
  holdKeyOnButton,
  renderSyncBar,
  updateView,
} from '@/sync/bar/test-render'
import { makeHostView, makeView } from '@/sync/bar/test-views'

afterEach(() => {
  resetSyncViewStore()
  resetSyncActions()
  resetSyncBarUiStore()
})

const button = (name: string) => screen.getByRole('button', { name })

const DRIFT = makeView({ me: { syncNeeded: true, diffMs: -12_000 } })

const HOST_NEAR_END = makeHostView({
  room: { referenceMs: 1_340_000 },
  host: { canNext: true },
})

describe('<SyncBar />', () => {
  it('「다음 화로」는 확인 창 없이 곧바로 nextEpisode 1회 — #84', async () => {
    const { handler, user } = renderSyncBar(HOST_NEAR_END)

    await user.click(button('다음 화로'))

    expect(handler).toHaveBeenCalledExactlyOnceWith({ a: 'nextEpisode' })
    expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it('참가자 버튼 동기화·5화로 이동·다시 찾기·다시 연결은 resync·openRoomEpisode·openRoomEpisode·reconnect를 1회씩 부른다 — #86', async () => {
    const cases = [
      { view: DRIFT, name: '동기화', action: { a: 'resync' } },
      {
        view: makeView({ me: { video: 'other-episode', diffMs: null } }),
        name: '5화로 이동',
        action: { a: 'openRoomEpisode' },
      },
      {
        view: makeView({ me: { video: 'none', diffMs: null } }),
        name: '다시 찾기',
        action: { a: 'openRoomEpisode' },
      },
      {
        view: makeView({ connection: 'stopped' }),
        name: '다시 연결',
        action: { a: 'reconnect' },
      },
    ]
    const { handler, user } = renderSyncBar(makeView())

    for (const { view, name, action } of cases) {
      handler.mockClear()
      updateView(view)
      await user.click(button(name))
      expect(handler).toHaveBeenCalledExactlyOnceWith(action)
    }
  })

  it('참가자는 기본·90% 위치여도 host가 없어 InSync이고 「다음 화로」가 없다 — #100', () => {
    renderSyncBar(makeView({ room: { referenceMs: 1_340_000 }, host: null }))

    expect(screen.getByText('재생 중')).toBeInTheDocument()
    expect(
      screen.queryByRole('button', { name: '다음 화로' }),
    ).not.toBeInTheDocument()
  })

  it('동기화에 Enter·Space를 누른 채 되풀이 입력 4번이 와도 누름마다 1회(합계 2회), 다음 화로에 Enter 되풀이 4번이면 1회 — #110', () => {
    const cases = [
      { view: DRIFT, name: '동기화', key: 'Enter' },
      { view: DRIFT, name: '동기화', key: ' ' },
      { view: HOST_NEAR_END, name: '다음 화로', key: 'Enter' },
    ] as const
    const { handler } = renderSyncBar(makeView())

    for (const { view, name, key } of cases) {
      updateView(view)
      const target = button(name)
      act(() => target.focus())
      holdKeyOnButton(target, key, 4)
    }

    expect(handler.mock.calls.map(([action]) => action)).toStrictEqual([
      { a: 'resync' },
      { a: 'resync' },
      { a: 'nextEpisode' },
    ])
  })
})
