import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { delay, http, HttpResponse } from 'msw'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { markSessionHint } from '@/lib/session-hint'
import en from '@/locales/en.json'
import ko from '@/locales/ko.json'
import { MOCK_GUEST, mockGuestAccessToken } from '@/mocks/guest'
import { server } from '@/mocks/server'
import {
  emitMockTierEvent,
  findMockTierBoard,
  MOCK_TIER_BOARD_ID,
  MOCK_TIER_LARGE_BOARD_ID,
  MOCK_TIER_OWNER_VISITOR_ID,
  mockTierServer,
  rejectMockTierMove,
} from '@/mocks/tier-list'
import { setMockVisitorCookie } from '@/mocks/visitor'
import { useGuestSessionStore } from '@/stores/guest-session-store'
import { setIntersecting } from '@/test/intersection-observer'
import { setMatchingMediaQueries } from '@/test/match-media'
import { TRAY_CARD_STEP, TRAY_PAGE_SIZE } from './-tier-list/tier-tray-groups'
import { renderApp } from '@/test/test-utils'

const BOARD_PATH = `/event/tierlists/${MOCK_TIER_BOARD_ID}`
/** 목 대표 티어표의 epoch(`mocks/tier-list.ts`). */
const EPOCH = '9f2c01aa'

/** 스냅샷·댓글 요청의 `Authorization` — 받은 순서대로. */
function recordBoardTokens(): (string | null)[] {
  const tokens: (string | null)[] = []
  const onRequest = ({ request }: { request: Request }) => {
    if (new URL(request.url).pathname.startsWith(`/v1/tier-boards/t_`)) {
      tokens.push(request.headers.get('Authorization'))
    }
  }
  server.events.on('request:start', onRequest)
  return tokens
}

async function openBoard(language: 'ko' | 'en' = 'ko', path = BOARD_PATH) {
  // 처음에는 마지막 이동 줄이 화면 안이다.
  setIntersecting(true)
  const view = await renderApp({ initialPath: path, language })
  await screen.findByRole('heading', {
    level: 1,
    name: '2026 가을 신작 내 맘대로 티어',
  })
  // 목 실시간 대역이 붙으면 보는 사람 수(목 값 14 + 나)를 보낸다 — 그 뒤에 보낸 이벤트만 화면에 닿는다.
  await screen.findByText(
    language === 'ko' ? '지금 15명이 보고 있어요' : '15 watching now',
  )
  return view
}

/** 마지막 이동 줄 — 이름·줄은 굵은 글씨로 갈라져 있어 줄 전체 글자로 찾는다(PC는 뒤에 「 · 방금」이 붙는다). */
function findActivityLine(sentence: string) {
  return screen.findByText(
    (_, element) =>
      element?.tagName === 'SPAN' &&
      element.textContent?.startsWith(sentence) === true,
  )
}

function titlesIn(name: string): string[] {
  return within(screen.getByRole('group', { name }))
    .getAllByRole('button')
    .map((button) => button.getAttribute('aria-label') ?? '')
}

describe('티어표 화면', () => {
  it('줄 안은 키 순서로, 미선정 칸은 풀 순서에서 놓인 작품과 보관 작품을 빼고 그린다', async () => {
    await openBoard()

    expect(titlesIn('S 줄')).toEqual([
      '장송의 프리렌',
      '약사의 혼잣말',
      '던전밥',
    ])
    expect(titlesIn('C 줄')).toEqual(['귀멸의 칼날', '카우보이 비밥'])
    expect(
      within(screen.getByRole('group', { name: 'D 줄' })).queryAllByRole(
        'button',
      ),
    ).toHaveLength(0)
    const unranked = titlesIn(ko['tierList.board.unranked'])
    expect(unranked.slice(0, 3)).toEqual([
      '주술회전',
      '진격의 거인',
      '무직전생',
    ])
    expect(unranked).not.toContain('장송의 프리렌')
    expect(unranked).not.toContain('카우보이 비밥')
    expect(unranked).toHaveLength(16)
  })

  it('남의 티어표에는 「내 티어표」 배지와 연필이 없다', async () => {
    await openBoard()

    expect(
      screen.queryByText(ko['tierList.board.mine']),
    ).not.toBeInTheDocument()
    expect(
      screen.queryByRole('button', { name: ko['tierList.title.edit'] }),
    ).not.toBeInTheDocument()
  })

  it('새로고침이면 세션이 정해진 뒤 회원 토큰을 실어 스냅샷을 받는다', async () => {
    markSessionHint()
    server.use(
      http.post('*/auth/refresh', async () => {
        await delay(30)
        return HttpResponse.json({ accessToken: 'test-access-token' })
      }),
    )
    const tokens = recordBoardTokens()

    await openBoard()

    expect(new Set(tokens)).toEqual(new Set(['Bearer test-access-token']))
  })

  it('같이보기 비회원 토큰은 티어표 요청에 싣지 않는다', async () => {
    useGuestSessionStore
      .getState()
      .setAccessToken(mockGuestAccessToken(MOCK_GUEST))
    const tokens = recordBoardTokens()

    await openBoard()

    await waitFor(() => expect(tokens.length).toBeGreaterThan(1))
    expect(new Set(tokens)).toEqual(new Set([null]))
  })

  it('주인이면 배지와 연필이 있고, 제목을 저장하면 제목이 바뀐다', async () => {
    const user = userEvent.setup()
    setMockVisitorCookie(MOCK_TIER_OWNER_VISITOR_ID)
    await openBoard()

    expect(screen.getByText(ko['tierList.board.mine'])).toBeInTheDocument()
    await user.click(
      screen.getByRole('button', { name: ko['tierList.title.edit'] }),
    )
    const input = screen.getByRole('textbox', {
      name: ko['tierList.title.label'],
    })
    await user.clear(input)
    await user.type(input, '고친 제목{Enter}')

    expect(
      await screen.findByRole('heading', { level: 1, name: '고친 제목' }),
    ).toBeInTheDocument()
  })

  it('move를 받으면 마지막 이동 줄이 「졸린펭귄님이 「체인소 맨」을 B로 옮겼어요」가 된다', async () => {
    await openBoard()

    emitMockTierEvent(MOCK_TIER_BOARD_ID, {
      t: 'move',
      itemId: 9,
      tier: 'B',
      key: 'a5',
      seq: 100,
      epoch: EPOCH,
      by: '졸린펭귄',
    })

    expect(
      await findActivityLine('졸린펭귄님이 「체인소 맨」을 B로 옮겼어요'),
    ).toBeInTheDocument()
  })

  describe('화면 위 이동 알림', () => {
    function emitMove(seq: number, itemId = 9, by = '구름') {
      emitMockTierEvent(MOCK_TIER_BOARD_ID, {
        t: 'move',
        itemId,
        tier: 'B',
        key: `a${seq}`,
        seq,
        epoch: EPOCH,
        by,
      })
    }

    it('마지막 이동 줄이 화면 밖이면 다른 사람의 이동을 위에 띄운다', async () => {
      await openBoard()
      act(() => setIntersecting(false))

      emitMove(100)

      const toast = await screen.findByTestId('tier-move-toast')
      expect(toast).toHaveTextContent('구름님이 「체인소 맨」을 B로 옮겼어요')
      expect(toast).toHaveAttribute('data-visible', 'true')
    })

    it('마지막 이동 줄이 화면 안이면 위에 띄우지 않는다', async () => {
      await openBoard()

      emitMove(100)

      expect(await screen.findByTestId('tier-move-toast')).toHaveAttribute(
        'data-visible',
        'false',
      )
    })

    it('줄이 화면 안이어도 휴대폰에서 줄을 크게 보는 동안은 띄운다', async () => {
      setMatchingMediaQueries(['(pointer: coarse)'])
      const user = userEvent.setup()
      await openBoard()
      await user.click(screen.getAllByRole('button', { name: /크게 보기/ })[0])

      emitMove(100)

      expect(await screen.findByTestId('tier-move-toast')).toHaveAttribute(
        'data-visible',
        'true',
      )
    })
  })

  it('미선정으로 옮긴 move면 「미선정으로」다', async () => {
    await openBoard()

    emitMockTierEvent(MOCK_TIER_BOARD_ID, {
      t: 'move',
      itemId: 1,
      tier: 'U',
      key: null,
      seq: 100,
      epoch: EPOCH,
      by: null,
    })

    expect(
      await findActivityLine(
        '누군가님이 「장송의 프리렌」을 미선정으로 옮겼어요',
      ),
    ).toBeInTheDocument()
    await waitFor(() =>
      expect(titlesIn(ko['tierList.board.unranked'])[0]).toBe('장송의 프리렌'),
    )
  })

  it('drag를 받으면 그 작품에 「{by} 옮기는 중」 칩이 보이고 null이면 사라진다', async () => {
    await openBoard()

    emitMockTierEvent(MOCK_TIER_BOARD_ID, {
      t: 'drag',
      itemId: 3,
      by: '애니고인물',
      sid: 's1',
    })
    expect(await screen.findByText('애니고인물 옮기는 중')).toBeInTheDocument()

    emitMockTierEvent(MOCK_TIER_BOARD_ID, {
      t: 'drag',
      itemId: null,
      by: '애니고인물',
      sid: 's1',
    })
    await waitFor(() =>
      expect(
        screen.queryByText('애니고인물 옮기는 중'),
      ).not.toBeInTheDocument(),
    )
  })

  it('viewers {count: 3}을 받으면 「지금 3명이 보고 있어요」다', async () => {
    await openBoard()

    emitMockTierEvent(MOCK_TIER_BOARD_ID, { t: 'viewers', count: 3 })

    expect(
      await screen.findByText('지금 3명이 보고 있어요'),
    ).toBeInTheDocument()
  })

  describe('공유하기', () => {
    const shareLink = (language: 'ko' | 'en') =>
      `https://yris.moe/event/tierlists/${MOCK_TIER_BOARD_ID}?share_lang=${language}`

    afterEach(() => {
      vi.restoreAllMocks()
      Reflect.deleteProperty(navigator, 'share')
    })

    it('「공유하기」를 누르면 공유 창(Web Share가 있어도) 없이 클립보드에 공유 링크를 넣고 「링크를 복사했어요」를 띄운다 — 사라지기 전에 다시 누르면 다시 복사하고 말풍선은 하나다', async () => {
      // jsdom에는 공유 창이 없다 — 있는 브라우저처럼 달아 두고 부르지 않는지 본다.
      const share = vi.fn(() => Promise.resolve())
      Object.defineProperty(navigator, 'share', {
        configurable: true,
        value: share,
      })
      const user = userEvent.setup()
      await openBoard()
      const button = screen.getByRole('button', {
        name: ko['tierList.share.label'],
      })

      await user.click(button)
      await user.click(button)

      expect(share).not.toHaveBeenCalled()
      await expect(navigator.clipboard.readText()).resolves.toBe(
        shareLink('ko'),
      )
      expect(
        await screen.findAllByText(ko['tierList.share.copied']),
      ).toHaveLength(1)
    })

    it('화면 언어 en에서 공유하면 https://yris.moe/event/tierlists/{boardId}?share_lang=en이다', async () => {
      const user = userEvent.setup()
      await openBoard('en')

      await user.click(
        screen.getByRole('button', { name: en['tierList.share.label'] }),
      )

      expect(
        await screen.findByText(en['tierList.share.copied']),
      ).toBeInTheDocument()
      await expect(navigator.clipboard.readText()).resolves.toBe(
        shareLink('en'),
      )
    })

    it('클립보드가 거절하면 버튼 아래 판에 「링크를 복사하지 못했어요」와 공유 링크를 골라 둔 칸을 띄우고, Esc로 닫으면 판이 사라지고 초점은 「공유하기」다', async () => {
      // 클립보드 대역은 `userEvent.setup()`이 깐다 — 거절은 그 뒤에 단다.
      const user = userEvent.setup()
      vi.spyOn(navigator.clipboard, 'writeText').mockRejectedValue(
        new DOMException('거절', 'NotAllowedError'),
      )
      await openBoard()
      const button = screen.getByRole('button', {
        name: ko['tierList.share.label'],
      })

      await user.click(button)

      expect(
        await screen.findByText(ko['tierList.share.failed']),
      ).toBeInTheDocument()
      const link = screen.getByRole<HTMLInputElement>('textbox', {
        name: ko['tierList.share.linkLabel'],
      })
      expect(link).toHaveValue(shareLink('ko'))
      expect(link).toHaveFocus()
      expect([link.selectionStart, link.selectionEnd]).toEqual([
        0,
        shareLink('ko').length,
      ])
      expect(
        screen.queryByText(ko['tierList.share.copied']),
      ).not.toBeInTheDocument()

      await user.keyboard('{Escape}')

      expect(
        screen.queryByText(ko['tierList.share.failed']),
      ).not.toBeInTheDocument()
      expect(button).toHaveFocus()
    })
  })

  it('스냅샷이 404이면 「티어표를 찾을 수 없어요」와 목록 링크다', async () => {
    await renderApp({ initialPath: '/event/tierlists/t_missing' })

    expect(
      await screen.findByRole('heading', {
        name: ko['tierList.notFound.title'],
      }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('link', { name: ko['tierList.notFound.toList'] }),
    ).toHaveAttribute('href', '/event/tierlists')
  })

  it('휴대폰 배치는 뒤로·제목·공유 줄과 바닥 미선정 칸, 「댓글 N」 버튼을 둔다', async () => {
    setMatchingMediaQueries(['(pointer: coarse)'])
    await openBoard()

    expect(
      screen.getByRole('link', { name: ko['tierList.board.backToList'] }),
    ).toHaveAttribute('href', '/event/tierlists')
    expect(
      screen.getByRole('button', { name: /^댓글 \d+$/ }),
    ).toBeInTheDocument()
    // 휴대폰 배치는 댓글을 시트에서 연다 — 화면에 댓글 영역을 바로 그리지 않는다.
    expect(
      screen.queryByRole('heading', { name: /^댓글/ }),
    ).not.toBeInTheDocument()
  })
})

describe('비공개·잠금', () => {
  const toggle = (label: string) => screen.getByRole('button', { name: label })

  function lockBoard() {
    const board = findMockTierBoard(MOCK_TIER_BOARD_ID)
    if (board !== undefined) board.isLocked = true
  }

  it('주인이 비공개를 켜면 저장하고 안내가 뜨며, 다시 끌 수 있다', async () => {
    const user = userEvent.setup()
    setMockVisitorCookie(MOCK_TIER_OWNER_VISITOR_ID)
    await openBoard()

    await user.click(toggle(ko['tierList.settings.private']))

    await waitFor(() =>
      expect(toggle(ko['tierList.settings.private'])).toHaveAttribute(
        'aria-pressed',
        'true',
      ),
    )
    expect(findMockTierBoard(MOCK_TIER_BOARD_ID)?.isPrivate).toBe(true)
    expect(
      screen.getByText(ko['tierList.board.privateNote']),
    ).toBeInTheDocument()

    await user.click(toggle(ko['tierList.settings.private']))

    await waitFor(() =>
      expect(findMockTierBoard(MOCK_TIER_BOARD_ID)?.isPrivate).toBe(false),
    )
  })

  it('주인이 잠그면 문구가 바뀌고, 풀면 돌아온다', async () => {
    const user = userEvent.setup()
    setMockVisitorCookie(MOCK_TIER_OWNER_VISITOR_ID)
    await openBoard()

    await user.click(toggle(ko['tierList.settings.lock']))

    expect(
      await screen.findByText(ko['tierList.board.locked']),
    ).toBeInTheDocument()
    expect(
      screen.queryByText(ko['tierList.board.anyoneCanMove']),
    ).not.toBeInTheDocument()

    await user.click(toggle(ko['tierList.settings.lock']))

    expect(
      await screen.findByText(ko['tierList.board.anyoneCanMove']),
    ).toBeInTheDocument()
  })

  it('저장에 실패하면 알리고 값을 그대로 둔다', async () => {
    const user = userEvent.setup()
    setMockVisitorCookie(MOCK_TIER_OWNER_VISITOR_ID)
    await openBoard()
    server.use(
      http.patch('*/v1/tier-boards/:boardId/settings', () =>
        HttpResponse.json({ status: 500 }, { status: 500 }),
      ),
    )

    await user.click(toggle(ko['tierList.settings.lock']))

    expect(await screen.findByRole('alert')).toHaveTextContent(
      ko['tierList.settings.failed'],
    )
    expect(toggle(ko['tierList.settings.lock'])).toHaveAttribute(
      'aria-pressed',
      'false',
    )
  })

  it('주인이 아니면 바꾸는 버튼이 없고, settings를 받으면 잠겼다고 알린다', async () => {
    await openBoard()

    expect(
      screen.queryByRole('button', { name: ko['tierList.settings.lock'] }),
    ).not.toBeInTheDocument()

    emitMockTierEvent(MOCK_TIER_BOARD_ID, {
      t: 'settings',
      isPrivate: false,
      isLocked: true,
    })

    expect(
      await screen.findByText(ko['tierList.board.locked']),
    ).toBeInTheDocument()
  })

  it('잠긴 판은 빈 줄에 끌어 놓으라는 안내가 없다', async () => {
    lockBoard()
    await openBoard()

    expect(
      screen.queryByText(ko['tierList.board.dropHere']),
    ).not.toBeInTheDocument()
  })

  it('휴대폰에서 잠긴 판의 작품을 눌러도 줄 고르기가 뜨지 않고, 잠겼다고 보인다', async () => {
    setMatchingMediaQueries(['(pointer: coarse)'])
    lockBoard()
    const user = userEvent.setup()
    await openBoard()

    expect(
      screen.getByText(ko['tierList.board.lockedBadge']),
    ).toBeInTheDocument()
    await user.click(
      screen.getAllByRole('button', { name: '장송의 프리렌' })[0],
    )

    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })
})

describe('작품 홍보 띠', () => {
  const GUIDE_PROMO = /본 화까지만, 스포 없이 줄거리 보기$/
  const COWATCH_PROMO = /명이 같이 보는 중$/

  function promoLinks() {
    return [
      ...screen.queryAllByRole('link', { name: GUIDE_PROMO }),
      ...screen.queryAllByRole('link', { name: COWATCH_PROMO }),
    ]
  }

  it('공개 방은 없고 가이드가 있는 작품을 누르면 「본 화까지만, 스포 없이 줄거리 보기」 띠가 그 작품 가이드로 이어진다', async () => {
    const user = userEvent.setup()
    await openBoard()

    await user.click(screen.getByRole('button', { name: '진격의 거인' }))

    expect(
      await screen.findByRole('link', {
        name: '「진격의 거인」 본 화까지만, 스포 없이 줄거리 보기',
      }),
    ).toHaveAttribute('href', '/anime/2/guide')
  })

  it('지금 같이 보는 공개 방이 있는 작품을 누르면 「지금 N명이 같이 보는 중」 띠가 그 작품으로 거른 로비로 이어진다', async () => {
    const user = userEvent.setup()
    await openBoard()

    await user.click(screen.getByRole('button', { name: '장송의 프리렌' }))

    expect(
      await screen.findByRole('link', {
        name: /^「장송의 프리렌」 지금 [1-9]\d*명이 같이 보는 중$/,
      }),
    ).toHaveAttribute('href', '/cowatch?cowatchTitleId=31')
  })

  it('가이드 작품이 없는 작품은 띠가 없고, 띠를 닫으면 이 티어표에서는 다른 작품을 눌러도 더 뜨지 않는다', async () => {
    const user = userEvent.setup()
    await openBoard()

    await user.click(screen.getByRole('button', { name: '던전밥' }))
    expect(promoLinks()).toHaveLength(0)

    await user.click(screen.getByRole('button', { name: '진격의 거인' }))
    await screen.findByRole('link', { name: GUIDE_PROMO })
    await user.click(
      screen.getByRole('button', { name: ko['tierList.promo.close'] }),
    )
    expect(promoLinks()).toHaveLength(0)

    await user.click(screen.getByRole('button', { name: '주술회전' }))
    expect(promoLinks()).toHaveLength(0)
  })

  it('같은 작품은 한 번만 띄운다 — A 다음 B를 누르고 A를 다시 누르면 B 띠가 그대로다', async () => {
    const user = userEvent.setup()
    await openBoard()

    await user.click(screen.getByRole('button', { name: '진격의 거인' }))
    await screen.findByRole('link', { name: GUIDE_PROMO })
    await user.click(screen.getByRole('button', { name: '주술회전' }))
    await screen.findByRole('link', { name: /^「주술회전」/ })

    await user.click(screen.getByRole('button', { name: '진격의 거인' }))

    expect(promoLinks()).toHaveLength(1)
    expect(
      screen.getByRole('link', { name: /^「주술회전」/ }),
    ).toBeInTheDocument()
  })
})

describe('미선정 칸 검색', () => {
  const UNRANKED = ko['tierList.board.unranked']

  function searchBox() {
    return screen.getByRole('searchbox', {
      name: ko['tierList.board.searchLabel'],
    })
  }

  it('미선정 칸 검색칸에 「진격」을 넣으면 진격의 거인만 보이고 머리 개수가 「1 / 16」이며, 지우기(×)나 Esc로 비우면 전부 보이고 초점은 검색칸이다', async () => {
    const user = userEvent.setup()
    await openBoard()

    await user.type(searchBox(), '진격')

    expect(titlesIn(UNRANKED)).toEqual(['진격의 거인'])
    expect(
      screen.getByRole('tab', { name: `${UNRANKED} 1 / 16` }),
    ).toBeInTheDocument()

    await user.click(
      screen.getByRole('button', { name: ko['tierList.board.searchClear'] }),
    )
    expect(titlesIn(UNRANKED)).toHaveLength(16)
    expect(
      screen.getByRole('tab', { name: `${UNRANKED} 16` }),
    ).toBeInTheDocument()
    expect(searchBox()).toHaveFocus()

    await user.type(searchBox(), '진격')
    await user.keyboard('{Escape}')
    expect(searchBox()).toHaveValue('')
    expect(titlesIn(UNRANKED)).toHaveLength(16)
  })

  it('S에 놓인 작품 제목으로 찾고 미선정에 맞는 작품이 없으면 「줄에 있음: 장송의 프리렌(S)」과 없음 문구가 보인다', async () => {
    const user = userEvent.setup()
    await openBoard()

    await user.type(searchBox(), '프리렌')

    expect(screen.getByText('줄에 있음: 장송의 프리렌(S)')).toBeInTheDocument()
    expect(
      screen.getByText('‘프리렌’에 맞는 미선정 작품이 없어요'),
    ).toBeInTheDocument()
    expect(
      within(screen.getByRole('group', { name: UNRANKED })).queryAllByRole(
        'button',
      ),
    ).toHaveLength(0)
  })

  it('`?q=주술&share_lang=en`으로 들어오면 주술회전으로 걸러진 채 열리고, 「진격」을 넣고 300ms 뒤 주소는 q=진격이며 share_lang은 그대로다', async () => {
    const user = userEvent.setup()
    const { router } = await openBoard(
      'ko',
      `${BOARD_PATH}?q=${encodeURIComponent('주술')}&share_lang=en`,
    )

    expect(searchBox()).toHaveValue('주술')
    expect(titlesIn(UNRANKED)).toEqual(['주술회전'])

    await user.clear(searchBox())
    await user.type(searchBox(), '진격')

    await waitFor(() =>
      expect(router.state.location.search).toEqual({
        q: '진격',
        share_lang: 'en',
      }),
    )
  })

  it('휴대폰 배치에서도 바닥 미선정 칸의 검색칸으로 거르고, 초성 「ㅈㄱㅇㄱㅇ」은 진격의 거인에 맞는다', async () => {
    setMatchingMediaQueries(['(pointer: coarse)'])
    const user = userEvent.setup()
    await openBoard()

    await user.type(searchBox(), 'ㅈㄱㅇㄱㅇ')

    expect(titlesIn(UNRANKED)).toEqual(['진격의 거인'])
  })
})

// 작품이 많은 목 티어표를 여러 번 다시 그려 다른 테스트보다 오래 걸린다.
describe('미선정 칸 탭과 연도 칩', { timeout: 15_000 }, () => {
  const UNRANKED = ko['tierList.board.unranked']

  /** 쪽을 나눌 만큼 작품이 많은 목 티어표. */
  async function openLargeBoard() {
    await renderApp({
      initialPath: `/event/tierlists/${MOCK_TIER_LARGE_BOARD_ID}`,
      language: 'ko',
    })
    await screen.findByText('지금 10명이 보고 있어요')
  }

  function tab(name: string) {
    return screen.getByRole('button', { name })
  }

  it('처음에는 인기 탭이고 「인기 상위 100개」가 보이며 카드는 100장이고 연도 칩과 쪽 넘김이 없다', async () => {
    await openLargeBoard()

    expect(tab('인기')).toHaveAttribute('aria-current', 'page')
    expect(screen.getByText('인기 상위 100개')).toBeInTheDocument()
    expect(titlesIn(UNRANKED)).toHaveLength(100)
    expect(
      screen.queryByRole('group', { name: ko['tierList.board.yearLabel'] }),
    ).not.toBeInTheDocument()
    expect(
      screen.queryByRole('button', { name: ko['tierList.board.pageNext'] }),
    ).not.toBeInTheDocument()
  })

  it('머리 개수는 보기와 상관없이 미선정 전체 개수다', async () => {
    const user = userEvent.setup()
    await openBoard()

    await user.click(tab('그 이전'))

    expect(
      screen.getByRole('tab', { name: `${UNRANKED} 16` }),
    ).toBeInTheDocument()
    expect(titlesIn(UNRANKED)).toEqual([
      '신세기 에반게리온',
      '방영일 미상 작품',
    ])
    expect(screen.getByText('그 이전 2개 · 인기순')).toBeInTheDocument()
  })

  it('연대 탭을 고르면 그 연대 칩이 「전체」부터 최신 연도순이고 60장만 그리며, 다음 쪽을 누르면 카드가 갈리고 스크롤이 맨 위로 돌아간다', async () => {
    const user = userEvent.setup()
    await openLargeBoard()

    await user.click(tab('2010년대'))

    expect(
      screen.getByText(/^2010년대 전체 [\d,]+개 · 인기순$/),
    ).toBeInTheDocument()
    const years = within(
      screen.getByRole('group', { name: ko['tierList.board.yearLabel'] }),
    ).getAllByRole('button')
    // ToggleButton은 굵어져도 폭이 그대로이게 숨은 글자를 한 벌 더 둔다.
    expect(
      years.map((chip) => chip.textContent?.replace(/^(.+)\1$/, '$1')),
    ).toEqual([
      '전체',
      ...Array.from({ length: 10 }, (_, index) => String(2019 - index)),
    ])
    expect(years[0]).toHaveAttribute('aria-pressed', 'true')
    const first = titlesIn(UNRANKED)
    expect(first).toHaveLength(60)
    expect(screen.getByText(/^1~60 \/ \d+$/)).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: ko['tierList.board.pagePrev'] }),
    ).toBeDisabled()

    const list = screen.getByRole('group', { name: UNRANKED })
    list.scrollTop = 200
    await user.click(
      screen.getByRole('button', { name: ko['tierList.board.pageNext'] }),
    )

    expect(screen.getByText(/^61~\d+ \/ \d+$/)).toBeInTheDocument()
    const second = titlesIn(UNRANKED)
    expect(second.length).toBeLessThanOrEqual(60)
    expect(second.filter((title) => first.includes(title))).toEqual([])
    expect(list.scrollTop).toBe(0)
  })

  it('연도를 고르면 그 해만 분기 소제목 아래 최신 분기부터 보이고, 연대를 바꾸면 「전체」 첫 쪽으로 돌아간다', async () => {
    const user = userEvent.setup()
    await openLargeBoard()
    await user.click(tab('2010년대'))
    await user.click(
      screen.getByRole('button', { name: ko['tierList.board.pageNext'] }),
    )

    await user.click(screen.getByRole('button', { name: '2016' }))

    expect(screen.getByRole('button', { name: '2016' })).toHaveAttribute(
      'aria-pressed',
      'true',
    )
    expect(screen.getByText(/^2016년 \d+개$/)).toBeInTheDocument()
    expect(
      screen.queryByRole('button', { name: ko['tierList.board.pageNext'] }),
    ).not.toBeInTheDocument()
    const headings = within(screen.getByRole('group', { name: UNRANKED }))
      .getAllByRole('heading', { level: 3 })
      .map((heading) => heading.textContent)
    expect(headings).toEqual(['4분기', '3분기', '2분기', '1분기', '분기 미상'])

    await user.click(tab('2000년대'))
    expect(
      screen.getByText(/^2000년대 전체 [\d,]+개 · 인기순$/),
    ).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '전체' })).toHaveAttribute(
      'aria-pressed',
      'true',
    )
    expect(screen.getByText(/^1~60 \/ \d+$/)).toBeInTheDocument()
  })

  it('검색 중에는 탭과 칩이 숨고 미선정 전체를 60장씩 찾으며, 검색어를 바꾸면 첫 쪽으로 돌아가고 지우면 고른 탭으로 돌아온다', async () => {
    const user = userEvent.setup()
    await openLargeBoard()
    await user.click(tab('2000년대'))
    const box = screen.getByRole('searchbox', {
      name: ko['tierList.board.searchLabel'],
    })

    await user.type(box, '목 작품')

    expect(
      screen.queryByRole('button', { name: '2000년대' }),
    ).not.toBeInTheDocument()
    expect(
      screen.queryByRole('group', { name: ko['tierList.board.yearLabel'] }),
    ).not.toBeInTheDocument()
    expect(titlesIn(UNRANKED)).toHaveLength(60)
    expect(screen.getByText('미선정 전체에서 400개 찾음')).toBeInTheDocument()
    expect(screen.getByText('1~60 / 400')).toBeInTheDocument()

    await user.click(
      screen.getByRole('button', { name: ko['tierList.board.pageNext'] }),
    )
    expect(screen.getByText('61~120 / 400')).toBeInTheDocument()

    await user.type(box, ' 1')
    expect(screen.queryByText(/^61~/)).not.toBeInTheDocument()

    await user.clear(box)
    expect(tab('2000년대')).toHaveAttribute('aria-current', 'page')
  })

  it('휴대폰 배치는 쪽 넘김이 없고, 접힌 칸은 보이는 근처만 그리다가 밀면 뒤쪽 작품을 그린다', async () => {
    setMatchingMediaQueries(['(pointer: coarse)'])
    const user = userEvent.setup()
    await openLargeBoard()
    expect(screen.getByText('인기 상위 100개')).toBeInTheDocument()

    await user.click(tab('2010년대'))

    const viewLine = screen.getByText(/^2010년대 전체 \d+개/)
    const total = Number(/전체 (\d+)개/.exec(viewLine.textContent ?? '')?.[1])
    expect(total).toBeGreaterThan(TRAY_PAGE_SIZE)
    expect(
      screen.queryByRole('button', { name: ko['tierList.board.pageNext'] }),
    ).not.toBeInTheDocument()
    const first = titlesIn(UNRANKED)
    expect(first.length).toBeLessThan(40)

    const list = screen.getByRole('group', { name: UNRANKED })
    act(() => {
      list.scrollLeft = (total - 2) * TRAY_CARD_STEP
      list.dispatchEvent(new Event('scroll'))
    })

    const last = titlesIn(UNRANKED)
    expect(last).not.toContain(first[0])
    expect(last.length).toBeLessThan(40)
  })

  it('휴대폰 미선정 칸을 펼치면 쪽 없이 그 보기의 작품을 전부 그린다', async () => {
    setMatchingMediaQueries(['(pointer: coarse)'])
    const user = userEvent.setup()
    await openLargeBoard()

    await user.click(tab('2010년대'))
    const viewLine = screen.getByText(/^2010년대 전체 \d+개/)
    const total = Number(/전체 (\d+)개/.exec(viewLine.textContent ?? '')?.[1])
    await user.click(
      screen.getByRole('button', { name: ko['tierList.board.trayExpand'] }),
    )
    await screen.findByRole('button', {
      name: ko['tierList.board.trayCollapse'],
    })

    expect(titlesIn(UNRANKED)).toHaveLength(total)
  })

  it('화면 언어 en이면 탭과 보기 줄이 영어다', async () => {
    const user = userEvent.setup()
    await openBoard('en')

    await user.click(screen.getByRole('button', { name: 'Older' }))

    expect(
      screen.getByText('Older · 2 · Most popular first'),
    ).toBeInTheDocument()
  })
})

describe('휴대폰 줄 고르기', () => {
  const UNRANKED = ko['tierList.board.unranked']

  function sheet() {
    return screen.getByRole('dialog', { name: ko['tierList.place.question'] })
  }

  function tierButton(tier: string) {
    return within(sheet()).getByRole('button', { name: `${tier} 줄` })
  }

  async function openPhoneBoard() {
    setMatchingMediaQueries(['(pointer: coarse)'])
    const user = userEvent.setup()
    await openBoard()
    return user
  }

  it('미선정 작품을 짧게 누르면 제목·「2021년 1분기」·질문·줄 버튼 다섯 개·닫기가 있는 시트가 뜨고 「미선정으로」는 없다', async () => {
    const user = await openPhoneBoard()

    await user.click(screen.getByRole('button', { name: '무직전생' }))

    const dialog = sheet()
    expect(within(dialog).getByText('무직전생')).toBeInTheDocument()
    expect(within(dialog).getByText('2021년 1분기')).toBeInTheDocument()
    for (const tier of ['S', 'A', 'B', 'C', 'D']) {
      expect(tierButton(tier)).toBeInTheDocument()
    }
    expect(
      within(dialog).getByRole('button', { name: ko['tierList.place.close'] }),
    ).toBeInTheDocument()
    expect(
      within(dialog).queryByRole('button', {
        name: ko['tierList.place.toUnranked'],
      }),
    ).not.toBeInTheDocument()
  })

  it('분기를 모르면 연도만, 연도를 모르면 첫 방영 줄이 없다', async () => {
    const user = await openPhoneBoard()

    await user.click(screen.getByRole('button', { name: '스틸 볼 런' }))
    expect(within(sheet()).getByText('2026년')).toBeInTheDocument()
    await user.click(
      within(sheet()).getByRole('button', { name: ko['tierList.place.close'] }),
    )

    await user.click(screen.getByRole('button', { name: '그 이전' }))
    await user.click(screen.getByRole('button', { name: '방영일 미상 작품' }))
    expect(within(sheet()).queryByText(/년/)).not.toBeInTheDocument()
  })

  it('줄을 고르면 그 줄 끝에 놓이고 시트가 닫히며, 서버에 이동이 저장되고 낭독 문구가 나온다', async () => {
    const user = await openPhoneBoard()

    await user.click(screen.getByRole('button', { name: '무직전생' }))
    await user.click(tierButton('A'))

    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    await waitFor(() =>
      expect(titlesIn('A 줄')).toEqual([
        '봇치 더 록!',
        '스파이 패밀리',
        '최애의 아이',
        '무직전생',
      ]),
    )
    expect(titlesIn(UNRANKED)).not.toContain('무직전생')
    expect(
      findMockTierBoard(MOCK_TIER_BOARD_ID)?.placements.get(11)?.tier,
    ).toBe('A')
    expect(
      screen.getByText('「무직전생」을 A 줄에 놓았어요'),
    ).toBeInTheDocument()
  })

  it('줄에 있는 작품은 「미선정으로」로 내리고, 다른 줄을 고르면 그 줄 끝으로 옮긴다', async () => {
    const user = await openPhoneBoard()

    await user.click(screen.getByRole('button', { name: '체인소 맨' }))
    await user.click(
      within(sheet()).getByRole('button', {
        name: ko['tierList.place.toUnranked'],
      }),
    )
    await waitFor(() => expect(titlesIn(UNRANKED)).toContain('체인소 맨'))
    expect(
      within(screen.getByRole('group', { name: 'B 줄' })).queryAllByRole(
        'button',
      ),
    ).toHaveLength(0)

    await user.click(screen.getByRole('button', { name: '장송의 프리렌' }))
    await user.click(tierButton('C'))
    await waitFor(() => expect(titlesIn('C 줄').at(-1)).toBe('장송의 프리렌'))
  })

  it('서버가 이동을 거절하면 드래그처럼 원래 자리로 돌아간다', async () => {
    const user = await openPhoneBoard()
    const receive = vi
      .spyOn(mockTierServer, 'receive')
      .mockImplementationOnce((boardId, message) =>
        rejectMockTierMove(boardId, {
          type: 'rate-limited',
          itemId: (message.body as { itemId: number }).itemId,
        }),
      )

    await user.click(screen.getByRole('button', { name: '무직전생' }))
    await user.click(tierButton('A'))

    expect(receive).toHaveBeenCalledOnce()
    await waitFor(() => expect(titlesIn(UNRANKED)).toContain('무직전생'))
    expect(titlesIn('A 줄')).not.toContain('무직전생')
    receive.mockRestore()
  })

  it('닫기나 Esc로 닫으면 작품은 그대로다', async () => {
    const user = await openPhoneBoard()

    await user.click(screen.getByRole('button', { name: '무직전생' }))
    await user.click(
      within(sheet()).getByRole('button', { name: ko['tierList.place.close'] }),
    )
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: '무직전생' }))
    await user.keyboard('{Escape}')
    await waitFor(() =>
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument(),
    )
    expect(titlesIn(UNRANKED)).toContain('무직전생')
  })

  it('PC에서는 작품을 눌러도 시트가 뜨지 않는다', async () => {
    const user = userEvent.setup()
    await openBoard()

    await user.click(screen.getByRole('button', { name: '무직전생' }))

    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })
})

describe('휴대폰 크게 보기', () => {
  function zoomed(tier: string) {
    return screen.getByRole('dialog', { name: `${tier} 줄 크게 보기` })
  }

  function sheet() {
    return screen.getByRole('dialog', { name: ko['tierList.place.question'] })
  }

  async function openPhoneBoard() {
    setMatchingMediaQueries(['(pointer: coarse)'])
    const user = userEvent.setup()
    await openBoard()
    return user
  }

  it('줄마다 확대 버튼이 있고, 누르면 그 줄 작품만 보이며 닫으면 판으로 돌아간다', async () => {
    const user = await openPhoneBoard()

    for (const tier of ['S', 'A', 'B', 'C', 'D']) {
      expect(
        screen.getByRole('button', { name: `${tier} 줄 크게 보기` }),
      ).toBeInTheDocument()
    }
    await user.click(screen.getByRole('button', { name: 'A 줄 크게 보기' }))

    expect(
      within(zoomed('A'))
        .getAllByRole('button')
        .map((button) => button.getAttribute('aria-label')),
    ).toEqual([
      ko['tierList.board.zoomClose'],
      '봇치 더 록!',
      '스파이 패밀리',
      '최애의 아이',
    ])
    expect(
      within(zoomed('A')).queryByRole('button', { name: '체인소 맨' }),
    ).not.toBeInTheDocument()

    await user.click(
      within(zoomed('A')).getByRole('button', {
        name: ko['tierList.board.zoomClose'],
      }),
    )
    expect(
      screen.queryByRole('dialog', { name: 'A 줄 크게 보기' }),
    ).not.toBeInTheDocument()
    expect(titlesIn('A 줄')).toContain('봇치 더 록!')
  })

  it('크게 보기에서 작품을 눌러 다른 줄을 고르면 그 줄 끝으로 가고 어디로 갔는지 알린다', async () => {
    const user = await openPhoneBoard()

    await user.click(screen.getByRole('button', { name: 'A 줄 크게 보기' }))
    await user.click(
      within(zoomed('A')).getByRole('button', { name: '봇치 더 록!' }),
    )
    await user.click(within(sheet()).getByRole('button', { name: 'C 줄' }))

    await waitFor(() =>
      expect(
        within(zoomed('A')).queryByRole('button', { name: '봇치 더 록!' }),
      ).not.toBeInTheDocument(),
    )
    expect(findMockTierBoard(MOCK_TIER_BOARD_ID)?.placements.get(5)?.tier).toBe(
      'C',
    )
    expect(
      screen
        .getByText(/「봇치 더 록!」. C 줄에 놓았어요/)
        .closest('[role="status"]'),
    ).toHaveTextContent('C')
  })

  it('줄 고르기 시트는 지금 줄을 표시하고 고를 수 없게 한다', async () => {
    const user = await openPhoneBoard()

    await user.click(screen.getByRole('button', { name: 'A 줄 크게 보기' }))
    await user.click(
      within(zoomed('A')).getByRole('button', { name: '스파이 패밀리' }),
    )

    const current = within(sheet()).getByRole('button', { name: 'A 줄' })
    expect(current).toBeDisabled()
    expect(current).toHaveAttribute('aria-current', 'true')
    expect(within(sheet()).getByRole('button', { name: 'S 줄' })).toBeEnabled()
  })

  it('작품이 없는 줄은 비어 있다고 알린다', async () => {
    const user = await openPhoneBoard()

    await user.click(screen.getByRole('button', { name: 'D 줄 크게 보기' }))

    expect(
      within(zoomed('D')).getByText(ko['tierList.board.zoomEmpty']),
    ).toBeInTheDocument()
  })
})

describe('휴대폰 미선정 칸 펼치기', () => {
  const EXPAND = ko['tierList.board.trayExpand']
  const COLLAPSE = ko['tierList.board.trayCollapse']
  const OPEN = ko['tierList.board.trayOpen']
  const CLOSE = ko['tierList.board.trayClose']

  it('손잡이로 펼치고 접으며, 펼친 채 작품을 줄에 놓으면 그 줄 끝으로 가고 칸은 펼친 채 알린다', async () => {
    setMatchingMediaQueries(['(pointer: coarse)'])
    const user = userEvent.setup()
    await openBoard()

    await user.click(screen.getByRole('button', { name: EXPAND }))
    const collapse = await screen.findByRole('button', { name: COLLAPSE })
    expect(collapse).toHaveAttribute('aria-expanded', 'true')

    await user.click(screen.getByRole('button', { name: '무직전생' }))
    const dialog = screen.getByRole('dialog', {
      name: ko['tierList.place.question'],
    })
    await user.click(within(dialog).getByRole('button', { name: 'B 줄' }))

    await waitFor(() => expect(titlesIn('B 줄').at(-1)).toBe('무직전생'))
    expect(screen.getByRole('button', { name: COLLAPSE })).toBeInTheDocument()
    expect(
      screen
        .getByText('「무직전생」을 B 줄에 놓았어요')
        .closest('[role="status"]'),
    ).not.toBeNull()

    await user.click(screen.getByRole('button', { name: COLLAPSE }))
    expect(await screen.findByRole('button', { name: EXPAND })).toHaveAttribute(
      'aria-expanded',
      'false',
    )
  })

  it('닫으면 탭만 남아 작품을 그리지 않고, 손잡이나 탭을 누르면 다시 열린다', async () => {
    setMatchingMediaQueries(['(pointer: coarse)'])
    const user = userEvent.setup()
    await openBoard()
    const search = { name: '미선정 작품 찾기' }

    await user.click(screen.getByRole('button', { name: CLOSE }))

    await waitFor(() =>
      expect(screen.queryByRole('searchbox', search)).not.toBeInTheDocument(),
    )
    expect(screen.getByRole('tab', { name: /미선정/ })).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: OPEN }))
    expect(await screen.findByRole('searchbox', search)).toBeInTheDocument()

    await user.click(await screen.findByRole('button', { name: CLOSE }))
    await waitFor(() =>
      expect(screen.queryByRole('searchbox', search)).not.toBeInTheDocument(),
    )

    await user.click(screen.getByRole('tab', { name: /미선정/ }))
    expect(await screen.findByRole('searchbox', search)).toBeInTheDocument()
  })

  it('채팅을 보다 닫으면 새 메시지가 채팅 탭에 개수로 보이고, 채팅 탭을 누르면 채팅으로 열린다', async () => {
    setMatchingMediaQueries(['(pointer: coarse)'])
    const user = userEvent.setup()
    await openBoard()
    await user.click(screen.getByRole('tab', { name: /채팅/ }))

    await user.click(screen.getByRole('button', { name: CLOSE }))
    await waitFor(() =>
      expect(screen.queryByRole('list', { name: '실시간 채팅' })).toBeNull(),
    )

    emitMockTierEvent(MOCK_TIER_BOARD_ID, {
      t: 'chat',
      id: 'm1',
      sender: 'aaaa',
      by: '구름',
      text: '프리렌은 S죠',
      nonce: null,
    })
    expect(await screen.findByLabelText('새 메시지 1개')).toBeInTheDocument()

    await user.click(screen.getByRole('tab', { name: /채팅/ }))

    expect(
      await screen.findByRole('list', { name: '실시간 채팅' }),
    ).toBeInTheDocument()
    expect(screen.getByRole('tab', { name: /채팅/ })).toHaveAttribute(
      'aria-selected',
      'true',
    )
  })
})

describe('티어표 채팅', () => {
  function emitChat(id: string, text: string, sender = 'aaaa', by = '구름') {
    emitMockTierEvent(MOCK_TIER_BOARD_ID, {
      t: 'chat',
      id,
      sender,
      by,
      text,
      nonce: null,
    })
  }

  async function openChat() {
    const user = userEvent.setup()
    await openBoard()
    await user.click(screen.getByRole('tab', { name: /채팅/ }))
    return user
  }

  it('채팅 탭을 고르면 미선정 칸 자리를 채팅이 대체하고, 미선정 탭으로 돌아오면 작품이 보인다', async () => {
    const user = await openChat()

    expect(
      screen.queryByRole('searchbox', { name: '미선정 작품 찾기' }),
    ).not.toBeInTheDocument()
    expect(
      screen.getByRole('list', { name: '실시간 채팅' }),
    ).toBeInTheDocument()

    await user.click(screen.getByRole('tab', { name: /미선정/ }))

    expect(
      screen.getByRole('searchbox', { name: '미선정 작품 찾기' }),
    ).toBeInTheDocument()
  })

  it('PC에서 채팅 탭을 열면 입력칸에 초점이 간다', async () => {
    await openChat()

    expect(screen.getByRole('textbox', { name: '채팅 메시지' })).toHaveFocus()
  })

  it('미선정 탭을 보는 동안 온 메시지는 채팅 탭에 개수로 보이고, 탭을 열면 사라진다', async () => {
    const user = userEvent.setup()
    await openBoard()

    emitChat('m1', '프리렌은 S죠')
    emitChat('m2', '던전밥은요')

    expect(await screen.findByLabelText('새 메시지 2개')).toBeInTheDocument()

    await user.click(screen.getByRole('tab', { name: /채팅/ }))

    expect(screen.getByText('프리렌은 S죠')).toBeInTheDocument()
    expect(screen.queryByLabelText(/새 메시지/)).not.toBeInTheDocument()
  })

  it('보낸 글은 입력칸을 비우고 목록에 뜨며 내 글에는 메뉴가 없다', async () => {
    const user = await openChat()

    await user.type(
      screen.getByRole('textbox', { name: '채팅 메시지' }),
      '안녕하세요{Enter}',
    )

    expect(await screen.findByText('안녕하세요')).toBeInTheDocument()
    expect(screen.getByRole('textbox', { name: '채팅 메시지' })).toHaveValue('')
    expect(
      screen.queryByRole('button', { name: /메시지 메뉴/ }),
    ).not.toBeInTheDocument()
  })

  it('차단하면 그 사람의 글이 사라지고 안내가 뜨며, 모두 해제하면 돌아온다', async () => {
    const user = await openChat()
    emitChat('m1', '차단될 글')
    emitChat('m2', '남을 글', 'bbbb', '졸린펭귄')
    await screen.findByText('남을 글')

    await user.click(screen.getByRole('button', { name: '구름님 메시지 메뉴' }))
    await user.click(screen.getByRole('button', { name: '이 사람 차단' }))

    expect(screen.queryByText('차단될 글')).not.toBeInTheDocument()
    expect(screen.getByText('남을 글')).toBeInTheDocument()
    expect(localStorage.getItem('yris.tierChatBlocks')).toBe('["aaaa"]')
    expect(screen.getByText(/차단한 사람 1명/)).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: '모두 해제' }))

    expect(screen.getByText('차단될 글')).toBeInTheDocument()
  })

  it('신고하면 메시지 ID로 보내고 확인 문구가 뜬다', async () => {
    const paths: string[] = []
    const onRequest = ({ request }: { request: Request }) => {
      if (request.method === 'POST') {
        paths.push(new URL(request.url).pathname)
      }
    }
    server.events.on('request:start', onRequest)
    const user = await openChat()
    emitChat('m1', '신고할 글')
    await screen.findByText('신고할 글')

    await user.click(screen.getByRole('button', { name: '구름님 메시지 메뉴' }))
    await user.click(screen.getByRole('button', { name: '신고' }))
    await user.click(screen.getByRole('button', { name: '신고하기' }))

    expect(
      await screen.findByText('신고를 받았어요. 확인한 뒤 처리할게요'),
    ).toBeInTheDocument()
    expect(paths).toContain(
      `/v1/tier-boards/${MOCK_TIER_BOARD_ID}/chat/m1/reports`,
    )
    server.events.removeListener('request:start', onRequest)
  })

  it('한도를 넘겨 거절되면 안내가 뜨고 이동 거절로 다루지 않는다', async () => {
    await openChat()

    rejectMockTierMove(MOCK_TIER_BOARD_ID, {
      type: 'chat-rate-limited',
      itemId: null,
    })

    expect(await screen.findByRole('alert')).toHaveTextContent(
      '너무 빨리 보내고 있어요',
    )
  })

  it('휴대폰 배치에서도 탭으로 채팅을 열어 보낸다', async () => {
    setMatchingMediaQueries(['(pointer: coarse)'])
    const user = await openChat()

    await user.type(
      screen.getByRole('textbox', { name: '채팅 메시지' }),
      '휴대폰에서{Enter}',
    )

    expect(await screen.findByText('휴대폰에서')).toBeInTheDocument()
  })
})
