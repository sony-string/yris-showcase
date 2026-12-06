import { act, within } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { ME, log, mountChat } from '@/test/chat-panel'
import { state } from '@/sync/engine/test-fixtures'
import type { SyncStateFull } from '@/sync/engine/schemas'

/** SPEC-FDH-376 §4 케이스 10·14·19·20·23 — 확장 채팅의 방장 재생 조작 알림 줄. */

const apiFetch = vi.hoisted(() => vi.fn())
vi.mock('@/lib/api-fetch', () => ({ apiFetch }))

afterEach(() => {
  vi.restoreAllMocks()
  apiFetch.mockReset()
})

let version = 1_000

const syncWire = (overrides: Partial<SyncStateFull> = {}) => ({
  type: 'sync.state',
  eventId: `e${version}`,
  payload: state({ changeVersion: (version += 1), ...overrides }),
})

describe('방장 재생 조작 알림 줄', () => {
  it('10·14·23 첫 방송은 기준, 오프닝 건너뛰기는 방장 변경 줄과 같은 모양 한 줄', async () => {
    const fake = await mountChat(apiFetch)
    act(() => fake.message('R', 'sync', syncWire({ cause: 'seek' })))
    expect(within(log()).queryByText(/방장이/)).not.toBeInTheDocument()

    act(() =>
      fake.message('R', 'sync', syncWire({ cause: 'seek', skip: 'intro' })),
    )

    const line = within(log()).getByText('방장이 오프닝을 건너뛰었어요')
    expect(line.querySelectorAll('span.bg-border')).toHaveLength(2)
    expect(within(line).queryByRole('button')).not.toBeInTheDocument()
    expect(log().lastElementChild).toBe(line)
  })

  it('19 회차가 바뀌면 같은 시즌은 화만 적어 한 줄', async () => {
    const fake = await mountChat(apiFetch)
    act(() => fake.message('R', 'sync', syncWire()))
    act(() =>
      fake.message(
        'R',
        'sync',
        syncWire({
          cause: 'episode',
          episode: { cowatchEpisodeId: 526, season: 1, episode: 6 },
        }),
      ),
    )
    expect(
      within(log()).getByText('방장이 6화로 넘어갔어요'),
    ).toBeInTheDocument()
  })

  it('20 내가 방장이면 줄이 없다', async () => {
    const fake = await mountChat(apiFetch, {}, { host: ME })
    act(() => fake.message('R', 'sync', syncWire()))
    act(() =>
      fake.message('R', 'sync', syncWire({ cause: 'seek', skip: 'recap' })),
    )
    expect(within(log()).queryByText(/방장이/)).not.toBeInTheDocument()
  })
})
