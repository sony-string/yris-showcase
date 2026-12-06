import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { renderApp } from '@/test/test-utils'
import type { EventListItem } from '@/schemas/event-list'
import { EVENT_CARD_WIDE_MEDIA } from './-event-list/EventListCard'
import ko from '@/locales/ko.json'
import en from '@/locales/en.json'

/**
 * `/event` 이벤트 목록 (GitHub #179 · 계약 `CONTRACT.md` · Figma 5590:76 PC · 5591:141 휴대폰).
 *
 * 카드는 받은 순서대로 사진 → 제목 → 설명 → CTA이고 카드 전체가 링크 하나다. 빈 문구는 그 줄만 빠진다.
 * 사진은 `<picture>`가 화면 폭으로 고르므로(jsdom은 고르지 않는다) 두 주소가 어느 자리에 걸렸는지 본다.
 */

const eventListRequests: URL[] = []

beforeEach(() => {
  eventListRequests.length = 0
  server.events.on('request:start', ({ request }) => {
    if (request.url.includes('/v1/event-list')) {
      eventListRequests.push(new URL(request.url))
    }
  })
})

afterEach(() => {
  server.events.removeAllListeners('request:start')
})

function item(
  bannerId: number,
  overrides: Partial<EventListItem> = {},
): EventListItem {
  return {
    bannerId,
    imagePcUrl: `https://asset.yris.test/main-banner/${bannerId}/pc.img`,
    imageMobileUrl: `https://asset.yris.test/main-banner/${bannerId}/mobile.img`,
    linkUrl: '/event/tierlists',
    title: `이벤트 ${bannerId}`,
    description: `설명 ${bannerId}`,
    ctaLabel: `참여하기 ${bannerId}`,
    isNew: false,
    ...overrides,
  }
}

function givenEventList(items: EventListItem[]) {
  server.use(
    http.get('*/v1/event-list', () =>
      HttpResponse.json({
        hasNew: items.some((entry) => entry.isNew),
        items,
      }),
    ),
  )
}

async function openEventList(language: 'ko' | 'en' = 'ko') {
  return renderApp({ initialPath: '/event', language })
}

/** 카드 목록의 카드들 — 목록이 그려질 때까지 기다린다. */
async function findCards() {
  const list = await screen.findByRole('list', { name: ko['eventList.title'] })
  return within(list).getAllByRole('listitem')
}

function eventListClicks() {
  return (window.dataLayer ?? []).flatMap((entry) =>
    (entry as { event?: string }).event === 'event_list_click'
      ? [(entry as { event_params: unknown }).event_params]
      : [],
  )
}

describe('이벤트 목록 — 화면', () => {
  it('제목 「이벤트」와 한 줄 소개를 보이고 문서 제목도 이벤트다', async () => {
    await openEventList()

    expect(
      screen.getByRole('heading', { level: 1, name: ko['eventList.title'] }),
    ).toBeInTheDocument()
    expect(screen.getByText(ko['eventList.lead'])).toBeInTheDocument()
    await waitFor(() =>
      expect(document.title).toBe(
        `${ko['meta.eventList.title']} | ${ko['meta.siteName']}`,
      ),
    )
  })

  it('목 목록은 지금 있는 콘텐츠 다섯 개이고 NEW는 둘이다', async () => {
    await openEventList()

    const cards = await findCards()
    expect(cards).toHaveLength(5)
    expect(
      cards.filter(
        (card) => within(card).queryByText(ko['eventList.newBadge']) !== null,
      ),
    ).toHaveLength(2)
  })

  it('카드는 받은 순서대로 그리고, 카드마다 제목 → 설명 → CTA가 링크 하나 안에 있다', async () => {
    givenEventList([item(3), item(1), item(2)])
    await openEventList()

    const cards = await findCards()
    expect(
      cards.map((card) => within(card).getByRole('heading').textContent),
    ).toEqual(['이벤트 3', '이벤트 1', '이벤트 2'])

    const [first] = cards
    const link = within(first as HTMLElement).getByRole('link')
    expect(within(first as HTMLElement).getAllByRole('link')).toHaveLength(1)
    expect(link).toHaveTextContent(/^이벤트 3\s*설명 3\s*참여하기 3$/)
  })

  it('NEW를 켠 카드에만 NEW 배지가 붙는다', async () => {
    givenEventList([
      item(1, { isNew: true }),
      item(2),
      item(3, { isNew: true }),
    ])
    await openEventList()

    const cards = await findCards()
    expect(
      cards.map(
        (card) => within(card).queryByText(ko['eventList.newBadge']) !== null,
      ),
    ).toEqual([true, false, true])
  })

  it('제목·설명·CTA가 비면 그 줄만 없고, 셋 다 비면 사진만 남아 링크 이름은 「이벤트 열기」다', async () => {
    givenEventList([
      item(1, { title: null }),
      item(2, { description: null }),
      item(3, { ctaLabel: null }),
      item(4, { title: null, description: null, ctaLabel: null }),
    ])
    await openEventList()

    const [noTitle, noDescription, noCta, imageOnly] = (await findCards()).map(
      (card) => within(card),
    )
    expect(noTitle?.queryByRole('heading')).not.toBeInTheDocument()
    expect(noTitle?.getByText('설명 1')).toBeInTheDocument()
    expect(noTitle?.getByText('참여하기 1')).toBeInTheDocument()

    expect(noDescription?.getByRole('heading')).toHaveTextContent('이벤트 2')
    expect(noDescription?.queryByText('설명 2')).not.toBeInTheDocument()
    expect(noDescription?.getByText('참여하기 2')).toBeInTheDocument()

    expect(noCta?.getByText('설명 3')).toBeInTheDocument()
    expect(noCta?.queryByText('참여하기 3')).not.toBeInTheDocument()

    expect(imageOnly?.getByRole('link')).toHaveAccessibleName(
      ko['eventList.openLink'],
    )
    expect(imageOnly?.getByRole('link')).toHaveTextContent('')
  })

  it('사진은 <picture>로 넓은 화면(md 이상)은 PC 사진, 좁은 화면은 모바일 사진이다', async () => {
    givenEventList([item(7)])
    await openEventList()

    const [card] = await findCards()
    const source = card?.querySelector('picture > source')
    const image = card?.querySelector('picture > img')
    expect(source).toHaveAttribute('media', EVENT_CARD_WIDE_MEDIA)
    expect(EVENT_CARD_WIDE_MEDIA).toBe('(min-width: 768px)')
    expect(source).toHaveAttribute(
      'srcset',
      'https://asset.yris.test/main-banner/7/pc.img',
    )
    expect(image).toHaveAttribute(
      'src',
      'https://asset.yris.test/main-banner/7/mobile.img',
    )
    expect(image).toHaveAttribute('alt', '')
  })

  it('사진이 깨지면 사진 자리만 남고 문구는 그대로다', async () => {
    givenEventList([item(7)])
    await openEventList()

    const [card] = await findCards()
    const image = card?.querySelector('picture > img')
    // 사진 받기 실패는 사용자 상호작용이 아니라 브라우저가 내는 사건이라 직접 일으킨다.
    fireEvent.error(image as HTMLImageElement)

    expect(card?.querySelector('picture')).toBeNull()
    expect(within(card as HTMLElement).getByRole('heading')).toHaveTextContent(
      '이벤트 7',
    )
  })

  it('빈 목록이면 「아직 열린 이벤트가 없어요」를 보인다', async () => {
    givenEventList([])
    await openEventList()

    expect(await screen.findByText(ko['eventList.empty'])).toBeInTheDocument()
    expect(
      screen.queryByRole('list', { name: ko['eventList.title'] }),
    ).not.toBeInTheDocument()
  })

  it('불러오는 동안에는 카드 자리 스켈레톤이다', async () => {
    server.use(http.get('*/v1/event-list', () => new Promise<never>(() => {})))
    await openEventList()

    expect(
      screen.getByRole('status', { name: ko['eventList.loading'] }),
    ).toBeInTheDocument()
  })

  it('조회가 실패하면 그 자리에 다시 시도를 두고, 누르면 다시 받아 카드를 그린다', async () => {
    const user = userEvent.setup()
    server.use(
      http.get(
        '*/v1/event-list',
        () => new HttpResponse(null, { status: 500 }),
      ),
    )
    await openEventList()

    const failure = await screen.findByRole('alert')
    expect(failure).toHaveTextContent(ko['eventList.loadError'])
    // 셸(헤더 네비)은 그대로 남아 돌아갈 길이 있다.
    expect(screen.getByRole('link', { name: ko['nav.main'] })).toBeVisible()

    givenEventList([item(1)])
    await user.click(
      within(failure).getByRole('button', { name: ko['common.retry'] }),
    )

    expect(await findCards()).toHaveLength(1)
  })

  it('헤더 배지와 목록이 같은 조회를 써서 요청은 한 번이고 언어를 싣지 않는다', async () => {
    await openEventList()
    await findCards()

    expect(eventListRequests).toHaveLength(1)
    expect(eventListRequests[0]?.search).toBe('')
  })

  it('영어 화면에서는 제목·소개가 en 번들 값이다', async () => {
    await openEventList('en')

    expect(
      screen.getByRole('heading', { level: 1, name: en['eventList.title'] }),
    ).toBeInTheDocument()
    expect(screen.getByText(en['eventList.lead'])).toBeInTheDocument()
  })
})

describe('이벤트 목록 — 링크·클릭 기록', () => {
  it('안쪽 링크는 같은 탭에서 라우터로 옮긴다', async () => {
    const user = userEvent.setup()
    givenEventList([item(1, { linkUrl: '/event/tierlists' })])
    const { router } = await openEventList()

    const [card] = await findCards()
    const link = within(card as HTMLElement).getByRole('link')
    expect(link).toHaveAttribute('href', '/event/tierlists')
    expect(link).not.toHaveAttribute('target')
    await user.click(link)

    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/event/tierlists'),
    )
  })

  it('바깥 링크는 새 탭이다', async () => {
    givenEventList([item(1, { linkUrl: 'https://x.com/yris_live' })])
    await openEventList()

    const [card] = await findCards()
    const link = within(card as HTMLElement).getByRole('link')
    expect(link).toHaveAttribute('href', 'https://x.com/yris_live')
    expect(link).toHaveAttribute('target', '_blank')
    expect(link).toHaveAttribute('rel', 'noopener')
  })

  it('2번째 카드를 누르면 event_list_click {banner_id, position:2}', async () => {
    const user = userEvent.setup()
    givenEventList([item(5), item(9, { linkUrl: '/anime' })])
    await openEventList()

    const [, second] = await findCards()
    await user.click(within(second as HTMLElement).getByRole('link'))

    expect(eventListClicks()).toEqual([{ banner_id: 9, position: 2 }])
  })
})
