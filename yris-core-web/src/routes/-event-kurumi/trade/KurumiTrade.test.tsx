import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import {
  afterEach,
  beforeAll,
  beforeEach,
  describe,
  expect,
  it,
  vi,
} from 'vitest'
import ko from '@/locales/ko.json'
import { server } from '@/mocks/server'
import { setMatchingMediaQueries } from '@/test/match-media'
import { preloadRouteChunks, renderApp } from '@/test/test-utils'
import type { TradeCharacter } from './trade-characters'
import {
  canRetire,
  createGame,
  equityOf,
  FINAL_REPORT_TICK,
  FINAL_WARNING_TICK,
  hidePhone,
  marginGaugeOf,
  openPosition,
  retire,
  stepGame,
  TICK_MS,
  type Leverage,
  type TradeGame,
} from './trade-engine'
import { COIN_COUNT } from './TradeFxCoins'
import {
  decodeRecord,
  encodeRecord,
  recordOf,
  type TradeRecord,
} from './trade-result'
import { RESULT_DELAY_TICKS } from './use-trade-game'

/**
 * 「청산이냐 개부자냐」 화면 흐름. 게임 시계(`setInterval`)만 가짜로 돌리고, 판의 시드는 `Math.random`을 그 판
 * 시작 순간에만 고정해 정한다 — 어떤 시드가 어떤 판이 되는지는 엔진(순수 모듈)을 그대로 돌려 미리 고른다.
 */

const TRADE = '/event/kurumi/trade'
const INTRO = '청산이냐 개부자냐'
const CHARACTER = '누구 돈으로 굴려 볼래?'
const KURUMI = /^쿠루미 · 시드 300,000엔 · /
const LEVERAGE = '레버리지를 고르세요'
const LEVERAGE_FIXED = '레버리지는 이미 정해져 있어요'
const DISCLAIMER = '실제 거래·투자 권유가 아닌 게임이에요'
const COMMENTS = '쿠루미에게 훈수하기'
const TMDB_NOTICE =
  'This service uses TMDB and the TMDB APIs but is not endorsed, certified, or otherwise approved by TMDB.'

type User = ReturnType<typeof userEvent.setup>

/** 엔진으로 미리 돌려 조건에 맞는 첫 시드를 고른다. */
function findSeed(
  leverage: Leverage,
  predicate: (seed: number) => boolean,
): number {
  for (let seed = 1; seed < 5000; seed += 1) {
    if (predicate(seed)) return seed
  }
  throw new Error(`${leverage}배에서 조건에 맞는 시드가 없다`)
}

/** 시작하자마자 사자로 들어가 아무것도 안 누르면(아빠도 못 숨김) 끝나는 판 — 인물을 안 주면 쿠루미. */
function holdLong(
  seed: number,
  leverage: Leverage,
  character: TradeCharacter = 'kurumi',
): TradeGame {
  let game = openPosition(createGame({ seed, leverage, character }), 1)
  while (game.status === 'running') game = stepGame(game)
  return game
}

/** 훈수 목록 요청 수 — 거래 중에는 부르지 않고 결과가 나오면 처음 부르는지 센다. */
function countCommentListRequests() {
  const counter = { count: 0 }
  server.events.on('request:start', ({ request }) => {
    const url = new URL(request.url)
    if (
      request.method === 'GET' &&
      url.pathname === '/v1/events/kurumi/comments'
    ) {
      counter.count += 1
    }
  })
  return counter
}

/** 훈수 쓰기 요청 본문만 기록한다. */
function recordCommentPostBodies() {
  const bodies: unknown[] = []
  server.events.on('request:start', ({ request }) => {
    const url = new URL(request.url)
    if (
      request.method !== 'POST' ||
      url.pathname !== '/v1/events/kurumi/comments'
    ) {
      return
    }
    void request
      .clone()
      .json()
      .then((body: unknown) => bodies.push(body))
  })
  return bodies
}

async function openTrade(path = TRADE) {
  const user = userEvent.setup()
  const rendered = await renderApp({ initialPath: path })
  return { user, ...rendered }
}

/** 인트로 「시작하기」를 누르고 인물 카드를 고른다 — 기본은 쿠루미(예전 게임 그대로). */
async function startAs(user: User, character: RegExp = KURUMI) {
  await user.click(screen.getByRole('button', { name: '시작하기' }))
  await user.click(screen.getByRole('button', { name: character }))
}

/** 레버리지 보기를 누른다 — 그 순간만 `Math.random`을 시드로 고정한다. 보기 이름 기본은 한국어 「n배 · 」. */
async function pickLeverage(
  user: User,
  leverage: Leverage,
  seed: number,
  name = new RegExp(`^${leverage}배 · `),
) {
  const random = vi
    .spyOn(Math, 'random')
    .mockReturnValue((seed + 0.5) / 2 ** 32)
  await user.click(screen.getByRole('button', { name }))
  random.mockRestore()
}

/** 게임 시계를 `ticks`만큼 돌린다. */
function tick(ticks: number) {
  act(() => {
    vi.advanceTimersByTime(ticks * TICK_MS)
  })
}

beforeAll(async () => {
  await preloadRouteChunks('/event/kurumi', '/event/kurumi/trade')
})

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval'] })
})

afterEach(() => {
  vi.useRealTimers()
  server.events.removeAllListeners()
})

describe('KurumiTrade 화면 흐름', () => {
  it('인트로 → 레버리지 고르기 → 거래 → 결과로 한 화면씩 넘어가고, 결과에 칭호·기록, 한 줄의 다시 도전·결과 공유, Yris 안내·고지·훈수 댓글이 차례로 있다', async () => {
    const seed = findSeed(1000, (candidate) => {
      const game = holdLong(candidate, 1000)
      return game.status === 'liquidated' && game.tick < 60 * 5
    })
    const expected = holdLong(seed, 1000)
    const { user } = await openTrade()

    expect(
      screen.getByRole('heading', { level: 1, name: INTRO }),
    ).toBeInTheDocument()
    expect(document.title).toBe(
      '청산이냐 개부자냐 · 쿠루미 투자 대작전 | Yris(이리스)',
    )
    expect(
      screen.getByText('시드 30만 엔으로 호주달러/엔을 굴려라'),
    ).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: '시작하기' }))
    expect(
      screen.getByRole('heading', { level: 1, name: CHARACTER }),
    ).toHaveFocus()
    await user.click(screen.getByRole('button', { name: KURUMI }))
    expect(
      screen.getByRole('heading', { level: 1, name: LEVERAGE }),
    ).toHaveFocus()
    for (const name of [
      /^25배 · 일본 법정 최대/,
      /^100배 · 해외 업자/,
      /^1000배 · 쿠루미 모드/,
    ]) {
      expect(screen.getByRole('button', { name })).toBeInTheDocument()
    }

    await pickLeverage(user, 1000, seed)
    expect(
      screen.getByRole('heading', {
        level: 1,
        name: '호주달러/엔 1000배 거래 중',
      }),
    ).toBeInTheDocument()
    expect(screen.getByText('300,000엔')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: '오른다 ↑ 사자' }))
    expect(screen.getByRole('button', { name: '청산' })).toBeEnabled()
    expect(screen.getByRole('button', { name: '물타기' })).toBeEnabled()
    expect(
      screen.queryByRole('button', { name: '오른다 ↑ 사자' }),
    ).not.toBeInTheDocument()

    tick(expected.tick)
    expect(screen.getByText('강제 청산!')).toBeInTheDocument()
    tick(RESULT_DELAY_TICKS)

    const result = within(screen.getByRole('article'))
    expect(
      result.getByRole('heading', { level: 1, name: '강제 청산 당했습니다' }),
    ).toHaveFocus()
    expect(result.getByText('내 결과')).toBeInTheDocument()
    expect(result.getByText('칭호')).toBeInTheDocument()
    for (const label of ['최고 잔고', '버틴 시간', '거래 수', '물타기 수']) {
      expect(result.getByText(label)).toBeInTheDocument()
    }
    expect(
      result.getByText(`${Math.floor(expected.tick / 5)}초`),
    ).toBeInTheDocument()
    const retry = result.getByRole('button', { name: '다시 도전' })
    const share = result.getByRole('button', { name: '결과 공유' })
    expect(retry.parentElement).toBe(share.parentElement?.parentElement)
    const guide = screen.getByRole('link', {
      name: /Yris에서 『FX 전사 쿠루미』 1화 가이드 보기/,
    })
    expect(guide).toHaveAttribute('href', '/anime/24/guide/1/1')
    const order = [
      screen.getByRole('article'),
      guide,
      screen.getByText(DISCLAIMER),
      screen.getByRole('region', { name: COMMENTS }),
    ]
    for (const [index, node] of order.slice(1).entries()) {
      expect(
        order[index].compareDocumentPosition(node) &
          Node.DOCUMENT_POSITION_FOLLOWING,
      ).toBeTruthy()
    }

    await user.click(retry)
    expect(
      screen.getByRole('heading', { level: 1, name: LEVERAGE }),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('region', { name: COMMENTS }),
    ).not.toBeInTheDocument()
  })

  it('아무것도 누르지 않아도 2분 50초에 쿠루미가 대신 눌러 반드시 결판이 난다', async () => {
    const seed = findSeed(
      25,
      (candidate) => createGame({ seed: candidate, leverage: 25 }).lazyFinalWin,
    )
    const dadTick = createGame({ seed, leverage: 25 }).dad.tick
    const { user } = await openTrade()
    await startAs(user)
    await pickLeverage(user, 25, seed)

    tick(dadTick)
    const dad = screen.getByRole('alertdialog', { name: '아빠 귀가!' })
    expect(within(dad).getByRole('button', { name: '폰 숨기기' })).toHaveFocus()
    expect(screen.getByRole('button', { name: '오른다 ↑ 사자' })).toBeDisabled()
    await user.click(within(dad).getByRole('button', { name: '폰 숨기기' }))
    expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument()

    tick(168 * 5 - dadTick)
    expect(screen.getByRole('button', { name: '발표 대기 중…' })).toBeDisabled()
    tick(5)
    expect(screen.getByText('답답해서 내가 눌렀어♪')).toBeInTheDocument()

    tick(5 + RESULT_DELAY_TICKS)
    const result = within(screen.getByRole('article'))
    expect(
      result.getByRole('heading', { level: 1, name: '개부자 등극' }),
    ).toBeInTheDocument()
    expect(result.getByText('쿠루미 덕분')).toBeInTheDocument()
    expect(result.getByText('170초')).toBeInTheDocument()
  }, 30_000)

  it('인트로 시작 버튼 아래에서 훈수 댓글을 볼 수 있고, 인트로에서 쓴 훈수에는 결과가 남지 않는다', async () => {
    const posts = recordCommentPostBodies()
    const { user } = await openTrade()

    const comments = within(screen.getByRole('region', { name: COMMENTS }))
    const list = await comments.findByRole('list', { name: '훈수 목록' })
    expect(within(list).getAllByRole('listitem').length).toBeGreaterThan(0)
    expect(
      screen
        .getByRole('button', { name: '시작하기' })
        .compareDocumentPosition(list) & Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy()
    expect(
      comments.queryByText('이 결과가 훈수에 같이 남아요.'),
    ).not.toBeInTheDocument()

    await user.type(comments.getByLabelText('이름'), '단타왕')
    await user.click(comments.getByLabelText('훈수 한마디'))
    await user.paste('시작 전에 한마디')
    await user.click(comments.getByRole('button', { name: '남기기' }))

    await waitFor(() =>
      expect(within(list).getAllByRole('listitem')[0]).toHaveTextContent(
        '시작 전에 한마디',
      ),
    )
    expect(posts).toStrictEqual([
      { content: '시작 전에 한마디', guestName: '단타왕' },
    ])
  })

  it('거래 중에는 훈수 목록을 부르지 않고 결과가 나오면 결과 아래 훈수 댓글이 처음 부른다', async () => {
    const seed = findSeed(1000, (candidate) => {
      const game = holdLong(candidate, 1000)
      return game.status === 'liquidated' && game.tick < 60 * 5
    })
    const expected = holdLong(seed, 1000)
    const { user } = await openTrade()
    await startAs(user)
    await pickLeverage(user, 1000, seed)
    const listRequests = countCommentListRequests()
    await user.click(screen.getByRole('button', { name: '오른다 ↑ 사자' }))
    tick(expected.tick)
    expect(listRequests.count).toBe(0)
    expect(
      screen.queryByRole('region', { name: COMMENTS }),
    ).not.toBeInTheDocument()

    tick(RESULT_DELAY_TICKS)

    expect(
      await screen.findByRole('list', { name: '훈수 목록' }),
    ).toBeInTheDocument()
  })

  it('내 결과 아래 훈수 쓰기 칸에는 결과·칭호·최고 잔고가 같이 남는다는 안내가 있고, 남긴 훈수는 공유 주소와 같은 기록과 함께 보내져 목록 맨 위에 그 결과로 보인다', async () => {
    const seed = findSeed(1000, (candidate) => {
      const game = holdLong(candidate, 1000)
      return game.status === 'liquidated' && game.tick < 60 * 5
    })
    const expected = holdLong(seed, 1000)
    const record = recordOf(expected)
    expect(record?.title).toBe('speedrun')
    const detail = `청산 · 3초 컷 전사 · 최고 ${new Intl.NumberFormat('ko').format(record?.peak ?? 0)}엔`
    const posts = recordCommentPostBodies()
    const { user } = await openTrade()
    await startAs(user)
    await pickLeverage(user, 1000, seed)
    await user.click(screen.getByRole('button', { name: '오른다 ↑ 사자' }))
    tick(expected.tick + RESULT_DELAY_TICKS)

    const comments = within(screen.getByRole('region', { name: COMMENTS }))
    const notice = comments.getByText('이 결과가 훈수에 같이 남아요.')
    const preview = within(notice.parentElement as HTMLElement)
    expect(preview.getByText('청산이냐 개부자냐')).toBeInTheDocument()
    expect(preview.getByText(detail)).toBeInTheDocument()
    const list = await comments.findByRole('list', { name: '훈수 목록' })
    await user.type(comments.getByLabelText('이름'), '단타왕')
    await user.click(comments.getByLabelText('훈수 한마디'))
    await user.paste('1000배는 참으세요')
    await user.click(comments.getByRole('button', { name: '남기기' }))

    await waitFor(() =>
      expect(within(list).getAllByRole('listitem')[0]).toHaveTextContent(
        '1000배는 참으세요',
      ),
    )
    expect(
      within(within(list).getAllByRole('listitem')[0]).getByText(detail),
    ).toBeInTheDocument()
    expect(posts).toStrictEqual([
      {
        content: '1000배는 참으세요',
        guestName: '단타왕',
        result: { game: 'TRADE', code: encodeRecord(record as TradeRecord) },
      },
    ])
  })

  it.each([
    {
      language: 'ko',
      start: '시작하기',
      character: KURUMI,
      leverage: /^1000배 · /,
      buy: '오른다 ↑ 사자',
      headline: '강제 청산 당했습니다',
      disclaimer:
        'Yris는 『FX 전사 쿠루미』의 원작자·제작사·권리사와 제휴·후원·승인 관계가 없습니다. 『FX 전사 쿠루미』와 등장인물의 권리는 각 권리사에 있습니다.',
    },
    {
      language: 'en',
      start: 'Start',
      character: /^Kurumi · Seed ¥300,000 · /,
      leverage: /^1000x · /,
      buy: 'Up ↑ Buy',
      headline: 'You got liquidated',
      disclaimer:
        'Yris is not affiliated with, sponsored by, or endorsed by the creators, producers, or rights holders of FX Fighter Kurumi-chan. FX Fighter Kurumi-chan and its characters belong to their respective rights holders.',
    },
  ] as const)(
    '게임 1 결과 화면 맨 아래 출처 줄에 Yris가 작품 권리사와 관계없다는 고지가 $language 문장으로 보인다',
    async ({
      language,
      start,
      character,
      leverage,
      buy,
      headline,
      disclaimer,
    }) => {
      const seed = findSeed(1000, (candidate) => {
        const game = holdLong(candidate, 1000)
        return game.status === 'liquidated' && game.tick < 60 * 5
      })
      const expected = holdLong(seed, 1000)
      const user = userEvent.setup()
      await renderApp({ initialPath: TRADE, language })
      await user.click(screen.getByRole('button', { name: start }))
      await user.click(screen.getByRole('button', { name: character }))
      await pickLeverage(user, 1000, seed, leverage)
      await user.click(screen.getByRole('button', { name: buy }))
      tick(expected.tick + RESULT_DELAY_TICKS)

      expect(
        within(screen.getByRole('article')).getByRole('heading', {
          level: 1,
          name: headline,
        }),
      ).toBeInTheDocument()
      // 출처 줄(바닥 `footer`) 안, TMDB 고지 다음 마지막 문단이다.
      const note = screen.getByText(disclaimer)
      const sourceNote = note.closest('footer')
      expect(sourceNote).not.toBeNull()
      expect(
        within(sourceNote as HTMLElement)
          .getByText(TMDB_NOTICE)
          .compareDocumentPosition(note) & Node.DOCUMENT_POSITION_FOLLOWING,
      ).toBeTruthy()
      expect(note.nextElementSibling).toBeNull()
    },
  )
})

describe('KurumiTrade 무한 모드', () => {
  const ENDLESS = /^무한 모드/

  /** 엔진으로 미리 돌려, 사자로 들고 있기만 해서 은퇴할 수 있게 되는 판과 그 틱을 고른다. */
  function retireSeed(leverage: Leverage): { seed: number; tick: number } {
    for (let seed = 1; seed < 5000; seed += 1) {
      let game = openPosition(
        createGame({ seed, leverage, mode: 'endless' }),
        1,
      )
      while (game.status === 'running' && game.tick < 2000) {
        game = stepGame(game)
        if (canRetire(game)) return { seed, tick: game.tick }
      }
    }
    throw new Error('은퇴까지 가는 판이 없다')
  }

  async function startEndless(leverage: Leverage, seed: number) {
    const opened = await openTrade()
    await startAs(opened.user)
    await opened.user.click(screen.getByRole('radio', { name: ENDLESS }))
    await pickLeverage(opened.user, leverage, seed)
    return opened
  }

  it('레버리지마다 3분 승부(기본)와 무한 모드를 고를 수 있고, 무한 모드 보기에는 판 길이 대신 다른 설명이 붙는다', async () => {
    const { user } = await openTrade()
    await startAs(user)

    expect(screen.getByRole('radio', { name: /^3분 승부/ })).toBeChecked()
    expect(
      screen.getByRole('button', { name: /느긋하게 1~3분/ }),
    ).toBeInTheDocument()

    await user.click(screen.getByRole('radio', { name: ENDLESS }))

    expect(screen.getByRole('radio', { name: ENDLESS })).toBeChecked()
    for (const name of [/^25배 · /, /^100배 · /, /^1000배 · /]) {
      expect(screen.getByRole('button', { name })).toBeInTheDocument()
    }
    expect(
      screen.queryByRole('button', { name: /느긋하게 1~3분/ }),
    ).not.toBeInTheDocument()
  })

  it('무한 모드는 시계에 끝 시각이 없고 3분이 지나도 고용지표 없이 거래가 이어진다', async () => {
    const seed = 21
    const { user } = await startEndless(25, seed)

    expect(screen.getByText('호주달러/엔 · 25배 · 무한')).toBeInTheDocument()
    expect(screen.getByText('0:00')).toBeInTheDocument()
    expect(screen.queryByText(/ \/ 2:50/)).not.toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: '은퇴는 2,000만 엔부터' }),
    ).toBeDisabled()

    // 엔진을 나란히 돌려 아빠가 오는 틱에만 화면을 멈춰 숨긴다.
    let game = createGame({ seed, leverage: 25, mode: 'endless' })
    let unplayed = 0
    while (game.tick < 180 * 5) {
      game = stepGame(game)
      unplayed += 1
      if (game.dad.state === 'active') {
        tick(unplayed)
        unplayed = 0
        await user.click(screen.getByRole('button', { name: '폰 숨기기' }))
        game = hidePhone(game)
      }
    }
    tick(unplayed)

    expect(screen.getByText('3:00')).toBeInTheDocument()
    expect(screen.queryByRole('article')).not.toBeInTheDocument()
    expect(screen.queryByText('운명의 고용지표')).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: '오른다 ↑ 사자' })).toBeEnabled()
  }, 30_000)

  it('2,000만 엔을 넘겨도 판이 끝나지 않고, 은퇴를 누르면 최고 잔고 등급의 칭호로 결과가 나오고 공유 주소·훈수에 무한 모드 기록이 실린다', async () => {
    const { seed, tick: retireTick } = retireSeed(1000)
    let expected = openPosition(
      createGame({ seed, leverage: 1000, mode: 'endless' }),
      1,
    )
    while (expected.tick < retireTick) expected = stepGame(expected)
    const posts = recordCommentPostBodies()
    const { user } = await startEndless(1000, seed)
    await user.click(screen.getByRole('button', { name: '오른다 ↑ 사자' }))

    tick(retireTick)
    expect(equityOf(expected)).toBeGreaterThanOrEqual(20_000_000)
    expect(screen.queryByText('개부자 등극!!')).not.toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '은퇴하기' }))

    expect(screen.getByText('은퇴!!')).toHaveAttribute('data-fx', 'end-stamp')
    expect(screen.getByRole('button', { name: '은퇴하기' })).toBeDisabled()
    expect(
      screen.queryByRole('button', { name: '은퇴는 2,000만 엔부터' }),
    ).not.toBeInTheDocument()
    tick(RESULT_DELAY_TICKS)
    const result = within(screen.getByRole('article'))
    expect(
      result.getByRole('heading', { level: 1, name: '개부자 은퇴' }),
    ).toHaveFocus()
    expect(result.getByText('호주달러/엔 · 1000배 · 무한')).toBeInTheDocument()
    const record = recordOf(retire(expected)) as TradeRecord
    expect(
      result.getByText(ko[`event.kurumi.trade.title.${record.title}.name`]),
    ).toBeInTheDocument()
    expect(result.getByText(/^모치코: /)).toHaveTextContent(/들고 은퇴♪/)

    const comments = within(screen.getByRole('region', { name: COMMENTS }))
    await comments.findByRole('list', { name: '훈수 목록' })
    await user.type(comments.getByLabelText('이름'), '은퇴자')
    await user.click(comments.getByLabelText('훈수 한마디'))
    await user.paste('먼저 갑니다')
    await user.click(comments.getByRole('button', { name: '남기기' }))

    await waitFor(() => expect(posts).toHaveLength(1))
    const post = posts[0] as { result: { game: string; code: string } }
    expect(post.result).toStrictEqual({
      game: 'TRADE',
      code: encodeRecord(record),
    })
    expect(post.result.code).toMatch(/^er\.1000\./)
  })

  it('고른 모드는 다시 도전해도 남아 있다', async () => {
    const hold = (seed: number) => {
      let game = openPosition(
        createGame({ seed, leverage: 1000, mode: 'endless' }),
        1,
      )
      while (game.status === 'running' && game.tick < 300) {
        game = stepGame(game)
      }
      return game
    }
    const seed = findSeed(
      1000,
      (candidate) => hold(candidate).status === 'liquidated',
    )
    const game = hold(seed)
    const { user } = await startEndless(1000, seed)
    await user.click(screen.getByRole('button', { name: '오른다 ↑ 사자' }))
    tick(game.tick + RESULT_DELAY_TICKS)

    await user.click(screen.getByRole('button', { name: '다시 도전' }))

    expect(screen.getByRole('radio', { name: ENDLESS })).toBeChecked()
  })

  it('친구의 무한 모드 결과 주소는 은퇴 제목·등급 칭호와 줄이지 않은 금액을 그대로 보인다', async () => {
    await openTrade(`${TRADE}?r=er.25.5120.3400000000.towerMansion`)

    const friend = within(screen.getByRole('article'))
    expect(
      friend.getByRole('heading', { level: 1, name: '개부자 은퇴' }),
    ).toBeInTheDocument()
    expect(friend.getByText('타워맨션 현금 구매자')).toBeInTheDocument()
    expect(friend.getByText('3,400,000,000엔')).toBeInTheDocument()
    expect(friend.getByText('호주달러/엔 · 25배 · 무한')).toBeInTheDocument()
  })
})

describe('KurumiTrade 공유', () => {
  it('결과 공유의 링크 복사는 /event/kurumi/trade?r=<결과> 주소를 복사하고, 그 주소로 온 사람은 친구의 결과와 나도 도전·Yris 안내·훈수 댓글을 보고 나도 도전을 누르면 인트로로 간다', async () => {
    const seed = findSeed(100, (candidate) => {
      const game = holdLong(candidate, 100)
      return game.status === 'liquidated' && game.tick < 90 * 5
    })
    const expected = holdLong(seed, 100)
    const first = await openTrade()
    await startAs(first.user)
    await pickLeverage(first.user, 100, seed)
    await first.user.click(
      screen.getByRole('button', { name: '오른다 ↑ 사자' }),
    )
    tick(expected.tick + RESULT_DELAY_TICKS)
    await first.user.click(screen.getByRole('button', { name: '결과 공유' }))
    const dialog = await screen.findByRole('dialog', { name: '결과 공유하기' })
    await first.user.click(
      within(dialog).getByRole('button', { name: '링크 복사' }),
    )

    const shared = new URL(await navigator.clipboard.readText())
    expect(shared.pathname).toBe(TRADE)
    const record = decodeRecord(shared.searchParams.get('r') ?? '')
    expect(record).toMatchObject({
      outcome: 'liquidated',
      leverage: 100,
      seconds: Math.floor(expected.tick / 5),
    })
    first.unmount()

    const { user, router } = await openTrade(`${TRADE}${shared.search}`)
    const friend = within(screen.getByRole('article'))
    expect(friend.getByText('친구의 결과')).toBeInTheDocument()
    expect(
      friend.getByRole('heading', { level: 1, name: '강제 청산 당했습니다' }),
    ).toBeInTheDocument()
    expect(screen.getByText(DISCLAIMER)).toBeInTheDocument()
    expect(
      screen.getByRole('link', { name: /1화 가이드 보기/ }),
    ).toHaveAttribute('href', '/anime/24/guide/1/1')
    expect(screen.getByRole('region', { name: COMMENTS })).toBeInTheDocument()

    await user.click(friend.getByRole('button', { name: '나도 도전' }))
    expect(
      screen.getByRole('heading', { level: 1, name: INTRO }),
    ).toBeInTheDocument()
    expect(router.state.location.pathname).toBe(TRADE)
    expect(router.state.location.search).not.toHaveProperty('r')
  })

  it('친구 결과 주소는 칭호·버틴 시간·최고 잔고를 그대로 보인다', async () => {
    await openTrade(`${TRADE}?r=r.1000.27.21345678.audGod`)

    const friend = within(screen.getByRole('article'))
    expect(
      friend.getByRole('heading', { level: 1, name: '개부자 등극' }),
    ).toBeInTheDocument()
    expect(friend.getByText('호주달러의 신')).toBeInTheDocument()
    expect(friend.getByText('27초')).toBeInTheDocument()
    expect(friend.getByText('21,345,678엔')).toBeInTheDocument()
    expect(friend.getByText('호주달러/엔 · 1000배')).toBeInTheDocument()
  })

  it.each([
    'r.1000.27.123.audGod',
    'l.50.10.300000.donor',
    'x.25.10.300000.donor',
    'hello',
  ])(
    '깨진 결과 주소(r=%s)는 조용히 무시하고 인트로를 그린다',
    async (value) => {
      await openTrade(`${TRADE}?r=${value}`)

      expect(
        screen.getByRole('heading', { level: 1, name: INTRO }),
      ).toBeInTheDocument()
      expect(screen.queryByText('친구의 결과')).not.toBeInTheDocument()
    },
  )
})

describe('KurumiTrade 접근성·움직임', () => {
  /** 시작하자마자 사자로 들어가 아빠를 숨기며 마진콜까지 가는 판과 그 틱. */
  function marginCallSeed(): { seed: number; callTick: number } {
    for (let seed = 1; seed < 5000; seed += 1) {
      let game = openPosition(createGame({ seed, leverage: 100 }), 1)
      while (game.status === 'running' && game.tick < 300) {
        game = stepGame(game)
        if (game.dad.state === 'active') break
        if (marginGaugeOf(game) === 'call' && game.shock !== null) {
          return { seed, callTick: game.tick }
        }
      }
    }
    throw new Error('마진콜 판이 없다')
  }

  it('차트는 화면 읽기에서 숨기고 잔고·현재가는 5초마다, 속보는 뜰 때 polite로 알린다', async () => {
    const seed = 21
    const newsTick = createGame({ seed, leverage: 25 }).schedule[0].tick
    const { user } = await openTrade()
    await startAs(user)
    await pickLeverage(user, 25, seed)

    const chart = document.querySelector('svg[preserveAspectRatio="none"]')
    expect(chart?.closest('[aria-hidden="true"]')).not.toBeNull()
    const status = screen.getByText(
      /^평가 잔고 300,000엔, 현재가 \d+\.\d{3}, 경과 0:00$/,
    )
    expect(status).toHaveAttribute('aria-live', 'polite')

    tick(newsTick)
    expect(screen.getByText(/^속보: /)).toHaveAttribute('aria-live', 'polite')
    tick(25 - newsTick)
    expect(status).toHaveTextContent(/경과 0:05$/)
  })

  it('움직임 줄이기면 흔들림·깜빡임이 없고, 보통이면 값이 튈 때 흔들린다', async () => {
    const { seed, callTick } = marginCallSeed()
    // jsdom에는 Web Animations가 없다 — 흔들림·번쩍임 호출을 세려고 잠시 단다.
    const animate = vi.fn()
    Object.defineProperty(HTMLElement.prototype, 'animate', {
      value: animate,
      configurable: true,
    })

    for (const isReduced of [true, false]) {
      setMatchingMediaQueries(
        isReduced ? ['(prefers-reduced-motion: reduce)'] : [],
      )
      animate.mockClear()
      const { user, unmount, container } = await openTrade()
      await startAs(user)
      await pickLeverage(user, 100, seed)
      await user.click(screen.getByRole('button', { name: '오른다 ↑ 사자' }))
      tick(callTick)

      expect(screen.getByText(/마진콜!$/)).toBeInTheDocument()
      if (isReduced) {
        expect(
          container.querySelector('[data-motion="reduced"]'),
        ).not.toBeNull()
        expect(container.querySelector('.animate-pulse')).toBeNull()
        expect(animate).not.toHaveBeenCalled()
      } else {
        expect(container.querySelector('.animate-pulse')).not.toBeNull()
        expect(animate).toHaveBeenCalled()
      }
      unmount()
    }
    Reflect.deleteProperty(HTMLElement.prototype, 'animate')
  })
})

describe('KurumiTrade 연출', () => {
  /** jsdom에는 Web Animations·진동이 없다 — 부른 것을 세려고 잠시 단다. */
  function installMotionSpies() {
    const animate = vi.fn()
    const vibrate = vi.fn()
    Object.defineProperty(HTMLElement.prototype, 'animate', {
      value: animate,
      configurable: true,
    })
    Object.defineProperty(navigator, 'vibrate', {
      value: vibrate,
      configurable: true,
    })
    return { animate, vibrate }
  }

  afterEach(() => {
    Reflect.deleteProperty(HTMLElement.prototype, 'animate')
    Reflect.deleteProperty(navigator, 'vibrate')
  })

  function fx(container: HTMLElement, name: string) {
    return container.querySelectorAll(`[data-fx="${name}"]`)
  }

  /** 1000배 사자로 들고 있으면 금방 강제 청산되는 판. */
  function quickLiquidation() {
    const seed = findSeed(1000, (candidate) => {
      const game = holdLong(candidate, 1000)
      return game.status === 'liquidated' && game.tick < 60 * 5
    })
    return { seed, end: holdLong(seed, 1000).tick }
  }

  /** 25배를 아무것도 안 누르고(아빠는 숨김) 2:50 고용지표가 내 편/남의 편인 판. */
  function lazySeed(isWin: boolean) {
    return findSeed(
      25,
      (candidate) =>
        createGame({ seed: candidate, leverage: 25 }).lazyFinalWin === isWin,
    )
  }

  async function startLazyGame(seed: number) {
    const dadTick = createGame({ seed, leverage: 25 }).dad.tick
    const opened = await openTrade()
    await startAs(opened.user)
    await pickLeverage(opened.user, 25, seed)
    tick(dadTick)
    await opened.user.click(screen.getByRole('button', { name: '폰 숨기기' }))
    return { ...opened, dadTick }
  }

  it('강제 청산 순간 화면이 흑백으로 바뀌며 금이 가고 「강제 청산!」 도장이 쾅 찍히고, 그동안 버튼은 못 누르며, 도장이 내려앉고 약 1.2초 뒤(끝난 지 1.6초) 결과로 넘어간다', async () => {
    const { animate, vibrate } = installMotionSpies()
    const { seed, end } = quickLiquidation()
    const { user, container } = await openTrade()
    await startAs(user)
    await pickLeverage(user, 1000, seed)
    await user.click(screen.getByRole('button', { name: '오른다 ↑ 사자' }))

    tick(end)
    const stamp = screen.getByText('강제 청산!')
    expect(stamp).toHaveAttribute('data-fx', 'end-stamp')
    expect(stamp.closest('[aria-hidden="true"]')).not.toBeNull()
    expect(fx(container, 'crack')).toHaveLength(1)
    expect(container.querySelector('[data-motion]')).toHaveClass('grayscale')
    for (const button of screen.getAllByRole('button', {
      name: /사자|팔자/,
    })) {
      expect(button).toBeDisabled()
    }
    expect(animate).toHaveBeenCalled()
    expect(vibrate).toHaveBeenCalledWith([60, 30, 200])

    tick(6)
    expect(screen.getByText('강제 청산!')).toBeInTheDocument()
    expect(screen.queryByRole('article')).not.toBeInTheDocument()
    tick(RESULT_DELAY_TICKS - 6)
    expect(
      within(screen.getByRole('article')).getByRole('heading', {
        level: 1,
        name: '강제 청산 당했습니다',
      }),
    ).toBeInTheDocument()
    expect(screen.queryByText('강제 청산!')).not.toBeInTheDocument()
  })

  it('개부자 순간 금빛 섬광과 함께 엔화 동전·지폐가 30~50개 쏟아지고 「개부자 등극!!」 도장이 찍힌 뒤 결과로 넘어간다', async () => {
    installMotionSpies()
    const { container, dadTick } = await startLazyGame(lazySeed(true))

    tick(FINAL_REPORT_TICK - dadTick)
    expect(screen.getByText('개부자 등극!!')).toHaveAttribute(
      'data-fx',
      'end-stamp',
    )
    const coins = fx(container, 'coin')
    expect(coins.length).toBe(COIN_COUNT)
    expect(coins.length).toBeGreaterThanOrEqual(30)
    expect(coins.length).toBeLessThanOrEqual(50)
    expect(fx(container, 'flash').length).toBeGreaterThan(0)

    tick(RESULT_DELAY_TICKS)
    expect(
      within(screen.getByRole('article')).getByRole('heading', {
        level: 1,
        name: '개부자 등극',
      }),
    ).toBeInTheDocument()
    expect(fx(container, 'coin')).toHaveLength(0)
  }, 30_000)

  it('2:47부터 「운명의 고용지표」 3·2·1 큰 숫자와 차트만 남기고 어두워지는 막이 뜨고, 발표 순간 결판이 난다', async () => {
    installMotionSpies()
    const { container, dadTick } = await startLazyGame(lazySeed(false))

    tick(FINAL_WARNING_TICK - 1 - dadTick)
    expect(fx(container, 'countdown')).toHaveLength(0)
    expect(fx(container, 'dim')).toHaveLength(0)
    for (const value of ['3', '2', '1']) {
      tick(value === '3' ? 1 : 5)
      expect(fx(container, 'countdown')[0]).toHaveTextContent(value)
      expect(fx(container, 'dim')).toHaveLength(1)
      expect(screen.getByText('운명의 고용지표')).toBeInTheDocument()
    }

    tick(FINAL_REPORT_TICK - FINAL_WARNING_TICK - 10)
    expect(fx(container, 'countdown')).toHaveLength(0)
    expect(fx(container, 'dim')).toHaveLength(0)
    expect(screen.getByText('강제 청산!')).toBeInTheDocument()
  }, 30_000)

  /** 사자로 들고 있다가 아빠가 오기 전 마진콜에 들어가는 판과 그 틱. */
  function marginCall(): { seed: number; callTick: number } {
    for (let seed = 1; seed < 5000; seed += 1) {
      let game = openPosition(createGame({ seed, leverage: 100 }), 1)
      while (game.status === 'running' && game.dad.state === 'waiting') {
        game = stepGame(game)
        if (marginGaugeOf(game) === 'call') {
          return { seed, callTick: game.tick }
        }
      }
    }
    throw new Error('마진콜 판이 없다')
  }

  it('마진콜이면 화면 가장자리 경광등이 깜빡이고 「MARGIN CALL」 테이프가 붙고 쿠루미 얼굴이 떨며 휴대폰이 짧게 진동한다', async () => {
    const { vibrate } = installMotionSpies()
    const { seed, callTick } = marginCall()
    const { user, container } = await openTrade()
    await startAs(user)
    await pickLeverage(user, 100, seed)
    await user.click(screen.getByRole('button', { name: '오른다 ↑ 사자' }))

    tick(callTick - 1)
    expect(fx(container, 'beacon')).toHaveLength(0)
    expect(vibrate).not.toHaveBeenCalled()
    tick(1)
    expect(screen.getByText(/마진콜!$/)).toBeInTheDocument()
    expect(fx(container, 'beacon')).toHaveLength(1)
    expect(fx(container, 'tape')[0]).toHaveTextContent('MARGIN CALL')
    expect(container.querySelector('[data-fx-face]')).toHaveAttribute(
      'data-fx-face',
      'tremble',
    )
    expect(vibrate).toHaveBeenCalledWith([70, 40, 70])
    // 화면 읽기에는 기존 알림이 그대로 읽힌다.
    expect(
      screen.getByText('마진콜! 증거금 유지율이 100% 아래예요.'),
    ).toHaveAttribute('aria-live', 'polite')
  })

  /** 사자로 들고 있다가 아빠가 오기 전 크게 튀는 첫 순간(모치코 전화 빼고). */
  function firstShock(): { seed: number; shockTick: number; isUp: boolean } {
    for (let seed = 1; seed < 5000; seed += 1) {
      let game = openPosition(createGame({ seed, leverage: 100 }), 1)
      while (game.status === 'running' && game.dad.state === 'waiting') {
        game = stepGame(game)
        if (game.shock?.tick === game.tick) {
          if (game.headline?.id === 'mochikoCall') break
          return {
            seed,
            shockTick: game.tick,
            isUp: game.shock.direction === 1,
          }
        }
      }
    }
    throw new Error('값이 튀는 판이 없다')
  }

  it('속보로 값이 크게 튀면 차트 위에 「폭등!!」·「폭락!!」 도장과 잔고 변화 숫자가 1초 뜨고 사라진다', async () => {
    installMotionSpies()
    const { seed, shockTick, isUp } = firstShock()
    const { user, container } = await openTrade()
    await startAs(user)
    await pickLeverage(user, 100, seed)
    await user.click(screen.getByRole('button', { name: '오른다 ↑ 사자' }))

    tick(shockTick - 1)
    expect(fx(container, 'shock-stamp')).toHaveLength(0)
    tick(1)
    expect(fx(container, 'shock-stamp')[0]).toHaveTextContent(
      isUp ? '폭등!!' : '폭락!!',
    )
    // 가장 최근(마지막)에 뜬 숫자가 이번 튐이다.
    const floats = fx(container, 'float')
    const float = floats[floats.length - 1]
    expect(float).toHaveTextContent(isUp ? /^\+[\d,]+엔$/ : /^−[\d,]+엔$/)
    expect(float).toHaveClass(
      isUp ? 'text-(--ku-success)' : 'text-(--ku-danger)',
    )

    tick(5)
    expect(fx(container, 'shock-stamp')).toHaveLength(0)
    expect(fx(container, 'float')).toHaveLength(0)
  })

  it('1000배를 고르면 「쿠루미 모드 ON」 띠가 번쩍 지나가고 1.6초 뒤 사라진다', async () => {
    installMotionSpies()
    const { user, container } = await openTrade()
    await startAs(user)
    await pickLeverage(user, 1000, 7)

    expect(screen.getByText('쿠루미 모드 ON')).toBeInTheDocument()
    expect(fx(container, 'flash')).toHaveLength(1)
    tick(8)
    expect(screen.queryByText('쿠루미 모드 ON')).not.toBeInTheDocument()
  })

  it('움직임 줄이기면 경광등·금·동전·번쩍임 없이 도장·테이프 글자만 멈춘 채 보이고, 애니메이션도 진동도 걸지 않는다', async () => {
    const { animate, vibrate } = installMotionSpies()
    setMatchingMediaQueries(['(prefers-reduced-motion: reduce)'])

    const call = marginCall()
    const first = await openTrade()
    await startAs(first.user)
    await pickLeverage(first.user, 100, call.seed)
    await first.user.click(
      screen.getByRole('button', { name: '오른다 ↑ 사자' }),
    )
    tick(call.callTick)
    expect(screen.getByText(/마진콜!$/)).toBeInTheDocument()
    expect(fx(first.container, 'beacon')).toHaveLength(0)
    expect(fx(first.container, 'tape')[0]).toHaveTextContent('MARGIN CALL')
    first.unmount()

    const { seed, end } = quickLiquidation()
    const { user, container } = await openTrade()
    await startAs(user)
    await pickLeverage(user, 1000, seed)
    // 1000배라도 번쩍임 없이 띠 글자만 보인다.
    expect(screen.getByText('쿠루미 모드 ON')).toBeInTheDocument()
    expect(fx(container, 'flash')).toHaveLength(0)
    await user.click(screen.getByRole('button', { name: '오른다 ↑ 사자' }))
    tick(end)
    expect(screen.getByText('강제 청산!')).toBeInTheDocument()
    for (const name of ['crack', 'coin', 'flash', 'beacon', 'splash']) {
      expect(fx(container, name)).toHaveLength(0)
    }

    expect(animate).not.toHaveBeenCalled()
    expect(vibrate).not.toHaveBeenCalled()
  })
})

describe('KurumiTrade 인물 고르기', () => {
  const MEBUKI = /^메부키 · 시드 613,200엔 · /
  const YASUKO = /^야스코 · 시드 76,573엔 · /
  const MOCHIKO = /^모치코 · 시드 12,014,110엔 · /

  /** 메부키·모치코 판에서 아무것도 안 누르고 끼어들기 전에 조건에 맞는 첫 속보가 뜨는 판과 그 틱. */
  function newsBeforeInterrupt(
    character: TradeCharacter,
    leverage: Leverage,
    predicate: (game: TradeGame) => boolean,
  ): { seed: number; game: TradeGame } {
    for (let seed = 1; seed < 5000; seed += 1) {
      let game = createGame({ seed, leverage, character })
      while (game.tick < game.dad.tick - 1) {
        game = stepGame(game)
        if (game.headline?.tick === game.tick && predicate(game)) {
          return { seed, game }
        }
      }
    }
    throw new Error('조건에 맞는 속보가 없다')
  }

  it('인물 고르기 화면에 쿠루미·모치코·메부키·야스코 카드 넷이 시드·통화쌍·레버리지·목표와 함께 보인다', async () => {
    const { user } = await openTrade()
    await user.click(screen.getByRole('button', { name: '시작하기' }))

    expect(
      screen.getByRole('heading', { level: 1, name: CHARACTER }),
    ).toHaveFocus()
    const cards = within(
      screen.getByRole('region', { name: CHARACTER }),
    ).getAllByRole('button')
    const names = [
      /^쿠루미 · 시드 300,000엔 · 호주달러\/엔 · 25·100·1000배 · 목표 20,000,000엔 · 쿠루미의 감: /,
      /^모치코 · 시드 12,014,110엔 · 미국달러\/엔 · 25·100·1000배 · 목표 100,000,000엔 · /,
      /^메부키 · 시드 613,200엔 · 파운드\/엔 · 500배 고정 · 목표 20,000,000엔 · 메부키 예언: /,
      /^야스코 · 시드 76,573엔 · 유로\/달러 · 25배 고정 · 목표 20,000,000엔 · 칼손절: /,
    ]
    expect(cards).toHaveLength(names.length)
    for (const [index, name] of names.entries()) {
      expect(cards[index]).toHaveAccessibleName(name)
    }
  })

  it('메부키를 고르면 레버리지 보기는 500배 한 장뿐이고, 「인물 바꾸기」(누르는 칸 44px)를 누르면 인물 고르기로 돌아간다', async () => {
    const { user } = await openTrade()
    await startAs(user, MEBUKI)

    expect(
      screen.getByRole('heading', { level: 1, name: LEVERAGE_FIXED }),
    ).toHaveFocus()
    const options = screen.getAllByRole('button', { name: /^\d+배 · / })
    expect(options).toHaveLength(1)
    expect(options[0]).toHaveAccessibleName(
      '500배 · 해외 업자 · 대개 40초 안팎, 고민할 틈 없음',
    )
    // 목표가 쿠루미와 같은 2,000만 엔이라 모드 설명도 쿠루미 문구 그대로다.
    expect(
      screen.getByRole('radio', { name: /^3분 승부/ }),
    ).toHaveAccessibleDescription(/^2,000만 엔이면 바로 개부자/)
    expect(screen.getByRole('button', { name: '인물 바꾸기' })).toHaveClass(
      'min-h-11',
    )

    await user.click(screen.getByRole('button', { name: '인물 바꾸기' }))
    expect(
      screen.getByRole('heading', { level: 1, name: CHARACTER }),
    ).toHaveFocus()
  })

  it('야스코 판 거래 화면은 유로/달러이고 시드 76,573엔에서 시작하며 가격은 소수 다섯째 자리까지 보인다', async () => {
    const { user } = await openTrade()
    await startAs(user, YASUKO)
    await pickLeverage(user, 25, 21)

    expect(
      screen.getByRole('heading', { level: 1, name: '유로/달러 25배 거래 중' }),
    ).toBeInTheDocument()
    expect(screen.getByText('유로/달러 · 25배')).toBeInTheDocument()
    expect(screen.getByText('76,573엔')).toBeInTheDocument()
    expect(
      screen.getByText(/^평가 잔고 76,573엔, 현재가 1\.\d{5}, 경과 0:00$/),
    ).toHaveAttribute('aria-live', 'polite')
    expect(screen.getByText(/^1\.\d{5}$/)).toBeInTheDocument()
    expect(screen.getByRole('img', { name: /야스코$/ })).toHaveAttribute(
      'src',
      '/images/event/kurumi/quiz/yasuko.webp',
    )
  })

  it('메부키 판에서 힌트 없는 속보가 뜨면 속보 띠에 메부키가 외친 방향 딱지가 붙고, 메부키가 그 방향을 외치며, 화면 읽기에도 같이 알린다', async () => {
    const { seed, game } = newsBeforeInterrupt(
      'mebuki',
      500,
      (candidate) => candidate.headline?.call !== undefined,
    )
    const call = game.headline?.call === 1 ? '오른다' : '내린다'
    const { user } = await openTrade()
    await startAs(user, MEBUKI)
    await pickLeverage(user, 500, seed)

    expect(screen.queryByText(/^메부키: /)).not.toBeInTheDocument()
    tick(game.tick)

    expect(screen.getByText(new RegExp(`^메부키: ${call}`))).toHaveAttribute(
      'data-call',
      game.headline?.call === 1 ? 'up' : 'down',
    )
    expect(game.speech.category).toBe(
      game.headline?.call === 1 ? 'prophecyUp' : 'prophecyDown',
    )
    expect(
      screen.getByText(
        (ko as Record<string, string>)[
          `event.kurumi.trade.line.mebuki.${game.speech.category}.${game.speech.index}`
        ],
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByText(new RegExp(`^속보: .+ · 메부키: ${call}$`)),
    ).toHaveAttribute('aria-live', 'polite')
  })

  it('다시 도전하면 고른 인물 그대로 그 인물의 레버리지 화면으로 돌아간다', async () => {
    const seed = findSeed(500, (candidate) => {
      const game = holdLong(candidate, 500, 'mebuki')
      return game.status === 'liquidated' && game.tick < 60 * 5
    })
    const end = holdLong(seed, 500, 'mebuki').tick
    const { user } = await openTrade()
    await startAs(user, MEBUKI)
    await pickLeverage(user, 500, seed)
    await user.click(screen.getByRole('button', { name: '오른다 ↑ 사자' }))
    tick(end + RESULT_DELAY_TICKS)

    await user.click(screen.getByRole('button', { name: '다시 도전' }))

    expect(
      screen.getByRole('heading', { level: 1, name: LEVERAGE_FIXED }),
    ).toBeInTheDocument()
    const options = screen.getAllByRole('button', { name: /^\d+배 · / })
    expect(options).toHaveLength(1)
    expect(options[0]).toHaveAccessibleName(/^500배 · /)
  })

  it('쿠루미 아닌 인물 판의 대사·속보는 그 인물 문구로 보이고 {{name}} 자리에는 쿠루미 이름이 들어간다', async () => {
    const seed = findSeed(
      500,
      (candidate) =>
        createGame({ seed: candidate, leverage: 500, character: 'mebuki' })
          .speech.index === 1,
    )
    const first = await openTrade()
    await startAs(first.user, MEBUKI)
    await pickLeverage(first.user, 500, seed)

    expect(
      screen.getByText('쿠루미 말만 따르면 반드시 이긴댔어!'),
    ).toBeInTheDocument()
    expect(screen.getByText(/^메부키의 한마디:/)).toBeInTheDocument()
    expect(document.body.textContent).not.toContain('{{')
    first.unmount()

    const call = newsBeforeInterrupt(
      'mochiko',
      25,
      (candidate) => candidate.headline?.id === 'mochikoCall',
    )
    const { user } = await openTrade()
    await startAs(user, MOCHIKO)
    await pickLeverage(user, 25, call.seed)
    tick(call.game.tick)

    expect(
      screen.getByText('쿠루미: "모치코, 지금 뭐 들고 있어?"'),
    ).toBeInTheDocument()
    expect(document.body.textContent).not.toContain('{{')
  })
})
