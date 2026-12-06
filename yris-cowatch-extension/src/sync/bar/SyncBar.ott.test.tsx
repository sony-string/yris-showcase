import { act, screen } from '@testing-library/react'
import { afterEach, describe, expect, it } from 'vitest'
import { i18n } from '@/lib/i18n'
import type { Provider } from '@/lib/ott/providers'
import { resetSyncActions } from '@/sync/engine/sync-actions'
import { resetSyncViewStore } from '@/sync/engine/sync-view-store'
import { resetSyncBarUiStore } from '@/sync/bar/sync-bar-ui-store'
import { renderSyncBar } from '@/sync/bar/test-render'
import { makeHostView, makeView } from '@/sync/bar/test-views'

/**
 * 싱크 바 문구의 방 OTT 이름(SPEC-FDH-409-extension §2.11 · §3.9 · §4 케이스 59·60). `useBarTranslate`가
 * 지금 방 `view.provider`로 모든 `t` 호출에 `ott`를 더한다.
 */

afterEach(() => {
  resetSyncViewStore()
  resetSyncActions()
  resetSyncBarUiStore()
})

const hostReady = (provider: Provider) =>
  makeHostView({ provider, room: { status: 'PREPARING', referenceMs: 0 } })

const linkMissing = (provider: Provider) =>
  makeView({
    provider,
    room: { link: 'missing' },
    me: { video: 'none', diffMs: null },
  })

describe('<SyncBar /> 방 OTT 이름', () => {
  it('TVING 방이면 방장 시작 전 카드 ko·en과 참가자 링크 없음 카드에 TVING이 들어간다 — FDH-409 #59', async () => {
    const { unmount } = renderSyncBar(hostReady('TVING'))
    expect(
      screen.getByText('TVING에서 ▶ 재생 버튼을 누르면 모두 함께 시작해요'),
    ).toBeInTheDocument()

    await act(() => i18n.changeLanguage('en'))
    expect(
      screen.getByText('Press ▶ Play on TVING to start everyone together'),
    ).toBeInTheDocument()
    unmount()

    await act(() => i18n.changeLanguage('ko'))
    renderSyncBar(linkMissing('TVING'))
    expect(
      screen.getByText('이 회차는 TVING 링크가 없어 열 수 없어요'),
    ).toBeInTheDocument()
  })

  it('쿠팡플레이 방이면 같은 카드 ko·en에 쿠팡플레이·Coupang Play가 들어간다 — cowatch-extension#66', async () => {
    const { unmount } = renderSyncBar(hostReady('COUPANG_PLAY'))
    expect(
      screen.getByText(
        '쿠팡플레이에서 ▶ 재생 버튼을 누르면 모두 함께 시작해요',
      ),
    ).toBeInTheDocument()

    await act(() => i18n.changeLanguage('en'))
    expect(
      screen.getByText(
        'Press ▶ Play on Coupang Play to start everyone together',
      ),
    ).toBeInTheDocument()
    unmount()

    await act(() => i18n.changeLanguage('ko'))
    renderSyncBar(linkMissing('COUPANG_PLAY'))
    expect(
      screen.getByText('이 회차는 쿠팡플레이 링크가 없어 열 수 없어요'),
    ).toBeInTheDocument()
  })

  it('넷플릭스 방이면 같은 카드가 지금 글자 그대로다 — FDH-409 #60', () => {
    const { unmount } = renderSyncBar(hostReady('NETFLIX'))
    expect(
      screen.getByText('넷플릭스에서 ▶ 재생 버튼을 누르면 모두 함께 시작해요'),
    ).toBeInTheDocument()
    unmount()

    renderSyncBar(linkMissing('NETFLIX'))
    expect(
      screen.getByText('이 회차는 넷플릭스 링크가 없어 열 수 없어요'),
    ).toBeInTheDocument()
  })
})
