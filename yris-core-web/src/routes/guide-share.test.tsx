import { afterEach, describe, expect, it, vi } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { guideAnime } from '@/mocks/handlers'
import { PHONE_LAYOUT_QUERY } from '@/hooks/use-phone-layout'
import { setMatchingMediaQueries } from '@/test/match-media'
import { renderApp } from '@/test/test-utils'
import ko from '@/locales/ko.json'

/**
 * 가이드 히어로의 「공유하기」 — 휴대폰은 기기 공유 시트, PC(와 공유 시트가 없는 브라우저)는 링크 복사.
 *
 * jsdom 에는 `navigator.share` 가 없어 휴대폰 경우는 테스트가 달고 매번 걷는다. 클립보드는
 * `userEvent.setup()` 이 까는 대역이다 — 그래서 실패 대역은 setup 뒤에 단다.
 */

const GUIDE = `/anime/${guideAnime.animeId}/guide/1/3`
const SHARE_URL = `https://yris.moe/anime/${guideAnime.animeId}/guide/1/3`
/** 목 응답의 회차 제목 — 공유 시트에 실리면 스포일러다. */
const EPISODE_TITLE = '검의 마을'

afterEach(() => {
  vi.restoreAllMocks()
  Reflect.deleteProperty(navigator, 'share')
})

function stubShare(share: (data: ShareData) => Promise<void>) {
  const spy = vi.fn(share)
  Object.defineProperty(navigator, 'share', { configurable: true, value: spy })
  return spy
}

async function openGuide() {
  const user = userEvent.setup()
  await renderApp({ initialPath: GUIDE })
  await screen.findByRole('heading', { level: 1, name: '장송의 프리렌' })
  return user
}

async function clickShare(user: ReturnType<typeof userEvent.setup>) {
  await user.click(screen.getByRole('button', { name: ko['guide.share.open'] }))
}

describe('가이드 공유하기', () => {
  it('PC에서는 공유 시트가 있어도 열지 않고 지금 회차의 yris.moe 링크를 복사한 뒤 복사했다고 알린다', async () => {
    const share = stubShare(() => Promise.resolve())
    const user = await openGuide()

    await clickShare(user)

    expect(
      await screen.findByText(ko['guide.share.copied']),
    ).toBeInTheDocument()
    expect(await navigator.clipboard.readText()).toBe(SHARE_URL)
    expect(share).not.toHaveBeenCalled()
  })

  it('휴대폰에서는 지금 회차 링크로 공유 시트를 열고, 회차 제목은 싣지 않는다', async () => {
    setMatchingMediaQueries([PHONE_LAYOUT_QUERY])
    const share = stubShare(() => Promise.resolve())
    const user = await openGuide()
    const writeText = vi.spyOn(navigator.clipboard, 'writeText')

    await clickShare(user)

    await waitFor(() => expect(share).toHaveBeenCalledTimes(1))
    const data = share.mock.calls[0]?.[0]
    expect(data?.url).toBe(SHARE_URL)
    expect(data?.title).toContain('장송의 프리렌')
    expect(JSON.stringify(data)).not.toContain(EPISODE_TITLE)
    expect(writeText).not.toHaveBeenCalled()
    expect(screen.queryByText(ko['guide.share.copied'])).not.toBeInTheDocument()
  })

  it('공유 시트를 닫으면 복사도 알림도 없다', async () => {
    setMatchingMediaQueries([PHONE_LAYOUT_QUERY])
    const share = stubShare(() =>
      Promise.reject(new DOMException('닫음', 'AbortError')),
    )
    const user = await openGuide()
    const writeText = vi.spyOn(navigator.clipboard, 'writeText')

    await clickShare(user)

    await waitFor(() => expect(share).toHaveBeenCalledTimes(1))
    expect(writeText).not.toHaveBeenCalled()
    expect(screen.queryByText(ko['guide.share.copied'])).not.toBeInTheDocument()
    expect(
      screen.queryByText(ko['guide.share.copyFailed']),
    ).not.toBeInTheDocument()
  })

  it('공유 시트가 닫힘 말고 다른 이유로 실패하면 링크를 복사한다', async () => {
    setMatchingMediaQueries([PHONE_LAYOUT_QUERY])
    stubShare(() => Promise.reject(new DOMException('막힘', 'NotAllowedError')))
    const user = await openGuide()

    await clickShare(user)

    expect(
      await screen.findByText(ko['guide.share.copied']),
    ).toBeInTheDocument()
    expect(await navigator.clipboard.readText()).toBe(SHARE_URL)
  })

  it('휴대폰이라도 공유 시트가 없는 브라우저면 링크를 복사한다', async () => {
    setMatchingMediaQueries([PHONE_LAYOUT_QUERY])
    const user = await openGuide()

    await clickShare(user)

    expect(
      await screen.findByText(ko['guide.share.copied']),
    ).toBeInTheDocument()
    expect(await navigator.clipboard.readText()).toBe(SHARE_URL)
  })

  it('복사가 거부되면 주소창의 주소를 복사하라고 알린다', async () => {
    const user = await openGuide()
    vi.spyOn(navigator.clipboard, 'writeText').mockRejectedValue(
      new Error('거부'),
    )

    await clickShare(user)

    expect(
      await screen.findByText(ko['guide.share.copyFailed']),
    ).toBeInTheDocument()
    expect(screen.queryByText(ko['guide.share.copied'])).not.toBeInTheDocument()
  })
})
