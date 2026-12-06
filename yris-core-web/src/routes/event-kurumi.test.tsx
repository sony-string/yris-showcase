import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { delay, http, HttpResponse } from 'msw'
import { afterEach, beforeAll, describe, expect, it } from 'vitest'
import { SITE_FOOTER_ID } from '@/components/Footer'
import { server } from '@/mocks/server'
import { preloadRouteChunks, renderApp } from '@/test/test-utils'

/** 화면마다 h1 — 표지는 이벤트 이름, 게임은 게임 제목이다. */
const COVER = '쿠루미 투자 대작전'
const TRADE = '청산이냐 개부자냐'
const QUIZ = '내 투자 성향, 누구랑 닮았을까?'
const COMMENTS = '쿠루미에게 훈수하기'
const DISCLAIMER = '실제 거래·투자 권유가 아닌 게임이에요'

/** 표지 그림 대체 글·출처 줄 — 출처 줄의 고지·권리 표기는 번역하지 않는 원문이다. */
const COVER_ART_ALT =
  '휴대폰을 들고 놀란 얼굴로 돌아보는 쿠루미. 뒤로 캔들 차트가 늘어서 있어요.'
const SOURCE_CREDIT =
  '그림 출처: TMDB · 『FX 전사 쿠루미』 저작권은 각 권리사에 있어요'
const KURUMI_RIGHTS =
  '©でむにゃん・炭酸だいすき／KADOKAWA／「FX戦士くるみちゃん」製作委員会'
const TMDB_NOTICE =
  'This service uses TMDB and the TMDB APIs but is not endorsed, certified, or otherwise approved by TMDB.'
/** 출처 줄 맨 끝 「관계없음」 고지 — 표시 언어의 문장으로 보인다. */
const SOURCE_DISCLAIMER = {
  ko: 'Yris는 『FX 전사 쿠루미』의 원작자·제작사·권리사와 제휴·후원·승인 관계가 없습니다. 『FX 전사 쿠루미』와 등장인물의 권리는 각 권리사에 있습니다.',
  en: 'Yris is not affiliated with, sponsored by, or endorsed by the creators, producers, or rights holders of FX Fighter Kurumi-chan. FX Fighter Kurumi-chan and its characters belong to their respective rights holders.',
} as const

/** 인물마다 다섯 문항을 모두 그 인물 보기로 고르는 답(보기 글자). */
const ANSWERS = {
  kurumi: [
    '거래 앱. 레버리지부터 최대로',
    '물타기 버튼 위. 평단만 낮추면 돼',
    '일단 분석… 하다가 결국 탄다',
    '수업 중에도 몰래. 화장실에서도',
    '포기하는 순간 지는 승부',
  ],
  mochiko: [
    '증권 앱. 관심 종목 차트부터 훑는다',
    '계획대로 손절. 감정은 안 섞는다',
    '누가 먼저 샀는지부터 본다',
    '정해 둔 시간에만. 남는 시간엔 귀여운 굿즈 구경',
    '확률과 타이밍의 게임',
  ],
  mebuki: [
    '쇼핑 앱. 어차피 투자로 불릴 거니까',
    '앱 끄고 낮잠. 자고 나면 오르겠지~',
    '‘가즈아’ 이모티콘부터 보낸다',
    '차트는 모르겠고 수익률만 본다',
    '일 안 하고 돈 버는 꿈의 지름길',
  ],
  yasuko: [
    '가계부 앱. 지난번에 데인 기억부터',
    '블로그 켜기. ‘이래서 내가 말했잖아’',
    '‘그거 나도 물려 봤어’ 장문 답장',
    '안 본다. 보면 또 누르고 싶어지니까',
    '한 번 데어 보면 알게 되는 무서운 세계',
  ],
} as const

const FIRST_QUESTION = '알바비가 들어왔다! 제일 먼저 여는 앱은?'

function region(name: string) {
  return within(screen.getByRole('region', { name }))
}

function screenHeading(name: string) {
  return screen.findByRole('heading', { level: 1, name })
}

type User = ReturnType<typeof userEvent.setup>

async function openEvent(path = '/event/kurumi', heading = COVER) {
  const user = userEvent.setup()
  const rendered = await renderApp({ initialPath: path })
  await screenHeading(heading)
  return { user, ...rendered }
}

const quiz = () => region(QUIZ)

/** 성향 테스트를 열고 「시작하기」로 1번 문항까지 간다. */
async function openQuestions(path = '/event/kurumi/quiz') {
  const opened = await openEvent(path, QUIZ)
  await opened.user.click(quiz().getByRole('button', { name: '시작하기' }))
  return opened
}

/** 지금 보이는 문항 제목 — 한 화면에 한 문항이다. */
function currentQuestion() {
  return quiz().getByRole('heading', { level: 2 })
}

/** 보기를 고른다 — 보기 이름으로 찾는다(역할 질의는 큰 문서에서 한 번에 수백 ms가 걸린다). */
async function pick(user: User, label: string) {
  await user.click(quiz().getByText(label))
}

/** 고른 보기(눌림 상태) 이름 — 없으면 null. */
function pickedOption(): string | null {
  const pressed = quiz()
    .getAllByRole('button')
    .find((button) => button.getAttribute('aria-pressed') === 'true')
  return pressed?.textContent ?? null
}

async function answerQuiz(user: User, labels: readonly string[]) {
  for (const label of labels) await pick(user, label)
}

/** 시장 응답을 덮는다 — 코스피 등락률만 바꾸고 나머지는 계약 예시 모양 그대로. */
function givenMarket(
  kospi: { value: number; change: number; changeRate: number },
  marketStatus: 'OPEN' | 'CLOSED',
) {
  server.use(
    http.get('*/v1/events/kurumi/market', () =>
      HttpResponse.json({
        indices: [
          { code: 'KOSPI', ...kospi },
          { code: 'KOSDAQ', value: 742.55, change: 3.1, changeRate: 0.42 },
        ],
        marketStatus,
        asOf: '2026-10-29T07:00:00Z',
      }),
    ),
  )
}

/** 지수 칸 — 이름으로 찾는다. */
function indexTile(name: string) {
  const label = quiz().getByText(name)
  const tile = label.closest('li')
  expect(tile).not.toBeNull()
  return tile as HTMLElement
}

/** 훈수 목록 요청 수 — 표지·시장·문항 화면이 목록을 부르지 않는지 센다. */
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

beforeAll(async () => {
  // 테스트 도중 화면을 옮겨 다니므로 첫 이동의 청크 로드가 화면 대기 시간에 들어가지 않게 미리 받는다.
  await preloadRouteChunks(
    '/event/kurumi',
    '/event/kurumi/',
    '/event/kurumi/trade',
    '/event/kurumi/quiz',
  )
})

afterEach(() => {
  server.events.removeAllListeners()
})

// 이벤트 화면 셸 규칙(`EVENT_PAGE_PATHS`) — 쿠루미는 표지와 하위 주소 모두 사이트 머리줄·바닥줄 없이 창 전체를 쓴다.
// 같은 `/event/` 아래 티어표가 셸 그대로인 것은 `__root.test.tsx`가 본다.
describe('EventKurumiPage 셸', () => {
  it.each([
    ['/event/kurumi', COVER],
    ['/event/kurumi/trade', TRADE],
    ['/event/kurumi/quiz', QUIZ],
  ])(
    '%s에서는 사이트 헤더·푸터가 없고 본문이 창을 그대로 쓴다',
    async (path, heading) => {
      await openEvent(path, heading)

      expect(screen.queryByRole('banner')).not.toBeInTheDocument()
      // 쿠루미 출처 줄도 `<footer>`라 역할이 아니라 사이트 푸터의 id로 본다.
      expect(document.getElementById(SITE_FOOTER_ID)).toBeNull()
      expect(screen.getByRole('main')).not.toHaveClass('max-w-360', 'px-4')
    },
  )
})

/** 데이터 영역(`window.dataLayer`)에 마지막으로 들어간 `event_share`의 값 — 방문 분석은 GTM이 GA로 넘긴다. */
function lastShare(): unknown {
  return (window.dataLayer ?? [])
    .flatMap((entry) =>
      typeof entry === 'object' &&
      entry !== null &&
      'event' in entry &&
      entry.event === 'event_share' &&
      'event_params' in entry
        ? [entry.event_params]
        : [],
    )
    .at(-1)
}

describe('EventKurumiPage 표지', () => {
  it('표지는 구석 Yris 칩·표지·공유하기와 게임 1·게임 2 큰 버튼 둘·출처 줄만 그리고 처음으로는 없다', async () => {
    await openEvent()

    expect(document.title).toBe(`${COVER} | Yris(이리스)`)
    expect(screen.getByRole('link', { name: 'Yris로 가기' })).toHaveAttribute(
      'href',
      '/',
    )
    expect(screen.getByRole('button', { name: '공유하기' })).toBeEnabled()
    const games = screen
      .getAllByRole('link')
      .filter((link) => link.textContent?.startsWith('GAME'))
    expect(games.map((link) => link.getAttribute('href'))).toStrictEqual([
      '/event/kurumi/trade',
      '/event/kurumi/quiz',
    ])
    expect(games[0]).toHaveTextContent(new RegExp(`^GAME 1→${TRADE}`))
    expect(games[1]).toHaveTextContent(`GAME 2→${QUIZ}`)
    expect(screen.getByText(SOURCE_CREDIT)).toBeInTheDocument()
    expect(screen.queryByRole('region')).not.toBeInTheDocument()
    expect(
      screen.queryByRole('link', { name: '처음으로' }),
    ).not.toBeInTheDocument()
  })

  it('표지 캐릭터 자리는 공식 그림을 대체 글과 함께 곧바로 받아 보인다', async () => {
    await openEvent()

    const art = screen.getByRole('img', { name: COVER_ART_ALT })
    expect(art).toHaveAttribute(
      'src',
      '/images/event/kurumi/cover-backdrop.webp',
    )
    expect(art).toHaveAttribute('width', '1200')
    expect(art).toHaveAttribute('height', '675')
    expect(art).toHaveAttribute('loading', 'eager')
  })

  it('표지 맨 아래 출처 줄은 그림 출처와 권리 표기, 사이트 바닥줄과 같은 TMDB 로고·고지 원문을 단다', async () => {
    await openEvent()

    // 사이트 바닥줄에도 TMDB 로고·고지가 있어 출처 줄 안에서만 찾는다.
    const sourceNote = screen.getByText(SOURCE_CREDIT).closest('footer')
    expect(sourceNote).not.toBeNull()
    const note = within(sourceNote as HTMLElement)
    expect(note.getByText(KURUMI_RIGHTS)).toHaveAttribute('lang', 'ja')
    expect(note.getByRole('img', { name: 'TMDB' })).toHaveAttribute(
      'src',
      '/brand/tmdb_blue_short.svg',
    )
    expect(note.getByText(TMDB_NOTICE)).toHaveAttribute('lang', 'en')
  })

  it('표지의 공유하기는 「이벤트 공유하기」 창(X·링크 복사, 이미지 저장 없음)을 열고, 링크 복사는 이벤트 주소를 복사해 알림 막대로 알리며 결과 없이 event_share로 센다', async () => {
    const { user } = await openEvent()

    await user.click(screen.getByRole('button', { name: '공유하기' }))
    const dialog = within(
      await screen.findByRole('dialog', { name: '이벤트 공유하기' }),
    )
    expect(
      new URL(
        dialog.getByRole('link', { name: 'X에 올리기' }).getAttribute('href') ??
          '',
      ).searchParams.get('url'),
    ).toBe('https://yris.moe/event/kurumi')
    expect(
      dialog.queryByRole('button', { name: '이미지 저장' }),
    ).not.toBeInTheDocument()
    await user.click(dialog.getByRole('button', { name: '링크 복사' }))

    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(await navigator.clipboard.readText()).toBe(
      'https://yris.moe/event/kurumi',
    )
    expect(
      await screen.findByText(
        '주소를 복사했어요. 원하는 곳에 붙여 넣어 보세요.',
      ),
    ).toBeInTheDocument()
    expect(lastShare()).toStrictEqual({
      event_id: 'kurumi',
      share_method: 'copy',
    })
  })

  it.each([
    { game: TRADE, path: '/event/kurumi/trade' },
    { game: QUIZ, path: '/event/kurumi/quiz' },
  ])(
    '표지의 「$game」 버튼을 누르면 $path 화면으로 옮겨 가고 처음으로를 누르면 표지로 돌아온다',
    async ({ game, path }) => {
      const { user, router } = await openEvent()

      await user.click(screen.getByRole('link', { name: new RegExp(game) }))

      expect(await screenHeading(game)).toBeInTheDocument()
      expect(router.state.location.pathname).toBe(path)
      expect(document.title).toBe(`${game} · ${COVER} | Yris(이리스)`)
      // 게임 1 인트로에는 훈수 댓글 구역이 하나 더 있다.
      expect(screen.getAllByRole('region')).toHaveLength(
        path === '/event/kurumi/trade' ? 2 : 1,
      )

      await user.click(screen.getByRole('link', { name: '처음으로' }))
      expect(await screenHeading(COVER)).toBeInTheDocument()
      expect(router.state.location.pathname).toBe('/event/kurumi')
    },
  )

  it.each(['/event/kurumi/report', '/event/kurumi/portfolio'])(
    '지운 화면 주소 %s는 이벤트 틀 안의 없는 페이지이고 처음으로로 표지에 갈 수 있다',
    async (path) => {
      const { user } = await openEvent(path, '페이지를 찾을 수 없어요')

      expect(document.title).toBe('페이지를 찾을 수 없어요 | Yris(이리스)')
      await user.click(screen.getByRole('link', { name: '처음으로' }))
      expect(await screenHeading(COVER)).toBeInTheDocument()
    },
  )

  it('옛 공유 주소 /event/kurumi?t=는 더 넘기지 않고 표지를 그대로 보인다', async () => {
    const { router } = await openEvent('/event/kurumi?t=kurumi')

    expect(router.state.location.pathname).toBe('/event/kurumi')
    expect(screen.queryByRole('region')).not.toBeInTheDocument()
  })

  it('표지·오늘의 시장·문항 화면은 훈수 목록을 부르지 않고 결과가 보일 때 결과 아래에서 처음 부른다', async () => {
    const listRequests = countCommentListRequests()
    const { user } = await openEvent()
    await user.click(screen.getByRole('link', { name: new RegExp(QUIZ) }))
    await screenHeading(QUIZ)
    await user.click(quiz().getByRole('button', { name: '시작하기' }))
    await answerQuiz(user, ANSWERS.kurumi.slice(0, 4))
    expect(listRequests.count).toBe(0)

    await pick(user, ANSWERS.kurumi[4])

    expect(
      await screen.findByRole('list', { name: '훈수 목록' }),
    ).toBeInTheDocument()
    expect(listRequests.count).toBe(1)
  })
})

describe('EventKurumiPage 오늘의 시장', () => {
  it('성향 테스트 첫 화면은 코스피·코스닥 값과 등락(내리면 파랑 ▼, 오르면 빨강 ▲)·장중·한국 시각 기준 시각, 크게 내린 장의 헤드라인을 보인다', async () => {
    await openEvent('/event/kurumi/quiz', QUIZ)

    expect(
      await quiz().findByText('코스피 ▼1.80%… 내 계좌만 파란 거 아니지?'),
    ).toBeInTheDocument()
    const kospi = indexTile('코스피')
    expect(kospi).toHaveTextContent('2,580.12')
    expect(kospi).toHaveTextContent('하락▼ 47.30 (−1.80%)')
    expect(within(kospi).getByText(/47\.30/)).toHaveClass('text-(--ku-down)')
    const kosdaq = indexTile('코스닥')
    expect(kosdaq).toHaveTextContent('742.55')
    expect(kosdaq).toHaveTextContent('상승▲ 3.10 (+0.42%)')
    expect(within(kosdaq).getByText(/3\.10/)).toHaveClass('text-(--ku-up)')
    expect(quiz().getByText('장중')).toBeInTheDocument()
    // 계약 예시 기준 시각 05:20 UTC = 한국 14:20.
    expect(quiz().getByText(/10월 29일 14:20 기준/)).toBeInTheDocument()
    expect(quiz().getByRole('button', { name: '시작하기' })).toBeEnabled()
    expect(quiz().queryByRole('progressbar')).not.toBeInTheDocument()
  })

  it('코스피가 조금 오른 마감 장이면 빨간 ▲와 「나만 못 탔어?」 헤드라인, 장 마감을 보인다', async () => {
    givenMarket({ value: 2611.4, change: 31, changeRate: 1.2 }, 'CLOSED')
    await openEvent('/event/kurumi/quiz', QUIZ)

    expect(
      await quiz().findByText('코스피 ▲1.20%! 나만 못 탔어?'),
    ).toBeInTheDocument()
    expect(indexTile('코스피')).toHaveTextContent('상승▲ 31.00 (+1.20%)')
    expect(quiz().getByText('장 마감')).toBeInTheDocument()
    expect(quiz().getByText(/10월 29일 16:00 기준/)).toBeInTheDocument()
  })

  it('지수를 받지 못하면 숫자 없이 고정 헤드라인을 보이고 시작하기로 그대로 진행한다', async () => {
    server.use(
      http.get('*/v1/events/kurumi/market', () =>
        HttpResponse.json(
          { type: 'market-unavailable', title: 'x', status: 503 },
          { status: 503 },
        ),
      ),
    )
    const { user } = await openEvent('/event/kurumi/quiz', QUIZ)

    expect(
      await quiz().findByText('오늘도 시장은 당신 편이 아니다'),
    ).toBeInTheDocument()
    expect(quiz().queryByText('코스피')).not.toBeInTheDocument()
    expect(quiz().queryByText('장중')).not.toBeInTheDocument()

    await user.click(quiz().getByRole('button', { name: '시작하기' }))
    expect(currentQuestion()).toHaveTextContent(FIRST_QUESTION)
  })

  it('지수를 받는 중에도 시작하기를 누를 수 있다', async () => {
    server.use(
      http.get('*/v1/events/kurumi/market', async () => {
        await delay('infinite')
        return HttpResponse.json({})
      }),
    )
    const { user } = await openEvent('/event/kurumi/quiz', QUIZ)

    expect(quiz().getByText('시장 눈치 보는 중…')).toBeInTheDocument()
    await user.click(quiz().getByRole('button', { name: '시작하기' }))
    expect(currentQuestion()).toHaveTextContent(FIRST_QUESTION)
  })
})

describe('EventKurumiPage 내 투자 성향 테스트', () => {
  it('시작하기를 누르면 첫 문항부터 한 문항씩 보이고 진행은 「문항 1 / 5」, 첫 문항에는 이전 문항이 없다', async () => {
    await openQuestions()

    expect(currentQuestion()).toHaveTextContent(FIRST_QUESTION)
    const progress = quiz().getByRole('progressbar', { name: '문항' })
    expect(progress).toHaveAttribute('aria-valuenow', '1')
    expect(progress).toHaveAttribute('aria-valuetext', '1 / 5')
    expect(pickedOption()).toBeNull()
    expect(
      quiz().queryByRole('button', { name: '이전 문항' }),
    ).not.toBeInTheDocument()
  })

  it('보기를 고르면 곧바로 다음 문항으로 넘어가고 다섯 번째에서 고르면 닮은 인물 결과가 나오며 결과 공유 주소는 성향 테스트 화면에 인물 키를 싣는다', async () => {
    const { user } = await openQuestions()

    await pick(user, ANSWERS.kurumi[0])
    expect(currentQuestion()).toHaveTextContent(
      '산 게 하루 만에 −10%. 지금 내 손가락은?',
    )
    expect(quiz().getByText('2 / 5')).toBeInTheDocument()
    expect(pickedOption()).toBeNull()
    await answerQuiz(user, ANSWERS.kurumi.slice(1))

    const result = within(quiz().getByRole('article', { name: '나의 결과' }))
    expect(
      result.getByRole('heading', { name: '당신은 쿠루미형 투자자' }),
    ).toHaveFocus()
    expect(
      result.getByRole('img', {
        name: '휴대폰을 꼭 쥐고 눈물이 그렁그렁한 쿠루미',
      }),
    ).toHaveAttribute('src', '/images/event/kurumi/quiz/kurumi.webp')
    expect(
      result.getByText('손절 버튼 고장 난 물타기 장인'),
    ).toBeInTheDocument()
    expect(
      within(result.getByRole('list', { name: '닮은 점' })).getAllByRole(
        'listitem',
      ),
    ).toHaveLength(3)
    expect(
      result.getByText('손절 버튼, 장식으로 달아 둔 거 아니죠?'),
    ).toBeInTheDocument()
    expect(result.getByText('잘 맞는').parentElement).toHaveTextContent(
      '잘 맞는야스코 · 폭주를 말려 줄 브레이크',
    )
    expect(result.getByText('안 맞는').parentElement).toHaveTextContent(
      '안 맞는모치코 · 부추겨 놓고 속으로 채점함',
    )
    expect(quiz().queryByRole('progressbar')).not.toBeInTheDocument()

    await user.click(result.getByRole('button', { name: '결과 공유' }))
    const dialog = await screen.findByRole('dialog', { name: '결과 공유하기' })
    expect(dialog).toHaveTextContent('어디로 보낼까요?')
    await user.click(within(dialog).getByRole('button', { name: '링크 복사' }))
    expect(await navigator.clipboard.readText()).toBe(
      'https://yris.moe/event/kurumi/quiz?t=kurumi',
    )
  })

  it('결과 뒤는 결과 카드(다시 하기·결과 공유 한 줄) → Yris 1화 가이드 안내 → 고지 → 훈수 댓글 순이다', async () => {
    const { user } = await openQuestions()
    await answerQuiz(user, ANSWERS.mochiko)

    const card = quiz().getByRole('article', { name: '나의 결과' })
    const retry = within(card).getByRole('button', { name: '다시 하기' })
    const share = within(card).getByRole('button', { name: '결과 공유' })
    // 두 버튼은 같은 줄의 두 칸이다 — 각자 한 칸씩 같은 부모(버튼 줄) 아래에 있다.
    expect(retry.parentElement).toBe(share.parentElement?.parentElement)
    const order = [
      card,
      quiz().getByRole('link', { name: /1화 가이드 보기/ }),
      quiz().getByText(DISCLAIMER),
      await screen.findByRole('region', { name: COMMENTS }),
    ]
    for (const [index, node] of order.slice(1).entries()) {
      expect(
        order[index].compareDocumentPosition(node) &
          Node.DOCUMENT_POSITION_FOLLOWING,
      ).toBeTruthy()
    }
  })

  it('내 결과 아래 훈수 쓰기 칸에는 닮은 인물 결과가 같이 남는다는 안내가 있고, 남긴 훈수는 그 결과와 함께 보내져 목록 맨 위에 「투자 성향 · 모치코 닮음」으로 보인다', async () => {
    const posts = recordCommentPostBodies()
    const { user } = await openQuestions()
    await answerQuiz(user, ANSWERS.mochiko)

    const comments = within(
      await screen.findByRole('region', { name: COMMENTS }),
    )
    const notice = comments.getByText('이 결과가 훈수에 같이 남아요.')
    const preview = within(notice.parentElement as HTMLElement)
    expect(preview.getByText('투자 성향')).toBeInTheDocument()
    expect(preview.getByText('모치코 닮음')).toBeInTheDocument()
    const list = await comments.findByRole('list', { name: '훈수 목록' })
    await user.type(comments.getByLabelText('이름'), '굿즈요정')
    await user.click(comments.getByLabelText('훈수 한마디'))
    await user.paste('귀여운 건 못 참지')
    await user.click(comments.getByRole('button', { name: '남기기' }))

    await waitFor(() =>
      expect(within(list).getAllByRole('listitem')[0]).toHaveTextContent(
        '귀여운 건 못 참지',
      ),
    )
    const newest = within(within(list).getAllByRole('listitem')[0])
    expect(newest.getByText('투자 성향')).toBeInTheDocument()
    expect(newest.getByText('모치코 닮음')).toBeInTheDocument()
    expect(posts).toStrictEqual([
      {
        content: '귀여운 건 못 참지',
        guestName: '굿즈요정',
        result: { game: 'QUIZ', code: 'mochiko' },
      },
    ])
  })

  it('결과 아래에는 『FX 전사 쿠루미』 1화 가이드로 가는 Yris 안내와 「실제 거래·투자 권유가 아닌 게임이에요」 고지가 있다', async () => {
    const { user } = await openQuestions()
    await answerQuiz(user, ANSWERS.yasuko)

    expect(
      quiz().getByRole('heading', { name: '당신은 야스코형 투자자' }),
    ).toBeInTheDocument()
    expect(
      quiz().getByText('실제 거래·투자 권유가 아닌 게임이에요'),
    ).toBeInTheDocument()
    const guide = quiz().getByRole('link', {
      name: /Yris에서 『FX 전사 쿠루미』 1화 가이드 보기/,
    })
    expect(guide).toHaveAttribute('href', '/anime/24/guide/1/1')
  })

  it('이전 문항으로 돌아가면 앞서 고른 답이 켜져 있고, 다시 고르면 답을 바꾼 뒤 다음 문항으로 넘어가며 뒤 문항의 답은 남아 있다', async () => {
    const { user } = await openQuestions()
    await answerQuiz(user, [ANSWERS.kurumi[0], ANSWERS.mebuki[1]])
    expect(quiz().getByText('3 / 5')).toBeInTheDocument()

    await user.click(quiz().getByRole('button', { name: '이전 문항' }))
    expect(quiz().getByText('2 / 5')).toBeInTheDocument()
    expect(pickedOption()).toBe(ANSWERS.mebuki[1])

    await user.click(quiz().getByRole('button', { name: '이전 문항' }))
    expect(pickedOption()).toBe(ANSWERS.kurumi[0])
    expect(
      quiz().queryByRole('button', { name: '이전 문항' }),
    ).not.toBeInTheDocument()

    await pick(user, ANSWERS.yasuko[0])
    expect(quiz().getByText('2 / 5')).toBeInTheDocument()
    expect(pickedOption()).toBe(ANSWERS.mebuki[1])
    await user.click(quiz().getByRole('button', { name: '이전 문항' }))
    expect(pickedOption()).toBe(ANSWERS.yasuko[0])
  })

  it('점수가 같으면 정해진 순서의 앞 인물이 결과이고 다시 하기는 답을 지우고 첫 문항으로 돌아간다', async () => {
    const { user } = await openQuestions()

    // 메부키 2 · 야스코 2 · 모치코 1 — 동점은 메부키(앞 순서)가 이긴다.
    await answerQuiz(user, [
      ANSWERS.mebuki[0],
      ANSWERS.yasuko[1],
      ANSWERS.mebuki[2],
      ANSWERS.yasuko[3],
      ANSWERS.mochiko[4],
    ])

    expect(
      quiz().getByRole('heading', { name: '당신은 메부키형 투자자' }),
    ).toBeInTheDocument()
    await user.click(quiz().getByRole('button', { name: '다시 하기' }))
    expect(currentQuestion()).toHaveTextContent(FIRST_QUESTION)
    expect(quiz().getByText('1 / 5')).toBeInTheDocument()
    expect(pickedOption()).toBeNull()
  })

  it('진행은 주소에 싣지 않아 문항을 넘겨도 주소가 그대로이고 화면을 다시 열면 오늘의 시장부터다', async () => {
    const { user, router } = await openQuestions()
    await answerQuiz(user, ANSWERS.mochiko.slice(0, 2))
    expect(quiz().getByText('3 / 5')).toBeInTheDocument()
    expect(router.state.location.href).toBe('/event/kurumi/quiz')

    await user.click(screen.getByRole('link', { name: '처음으로' }))
    await screenHeading(COVER)
    await user.click(screen.getByRole('link', { name: new RegExp(QUIZ) }))
    await screenHeading(QUIZ)

    expect(quiz().getByRole('button', { name: '시작하기' })).toBeEnabled()
    expect(quiz().queryByRole('progressbar')).not.toBeInTheDocument()
  })

  it('공유받은 주소(/event/kurumi/quiz?t=)로 바로 오면 친구의 결과와 Yris 안내를 보이고 나도 해 보기를 누르면 오늘의 시장 첫 화면이 열린다', async () => {
    const { user, router } = await openEvent(
      '/event/kurumi/quiz?t=mebuki',
      QUIZ,
    )

    const friend = within(quiz().getByRole('article', { name: '친구의 결과' }))
    expect(
      friend.getByRole('heading', { name: '친구는 메부키형 투자자' }),
    ).toBeInTheDocument()
    expect(
      friend.getByRole('img', { name: '눈을 반짝이며 활짝 웃는 메부키' }),
    ).toBeInTheDocument()
    expect(
      quiz().getByRole('link', { name: /1화 가이드 보기/ }),
    ).toHaveAttribute('href', '/anime/24/guide/1/1')
    expect(quiz().getByText(DISCLAIMER)).toBeInTheDocument()
    expect(
      await screen.findByRole('region', { name: COMMENTS }),
    ).toBeInTheDocument()

    await user.click(friend.getByRole('button', { name: '나도 해 보기' }))

    expect(
      await quiz().findByRole('button', { name: '시작하기' }),
    ).toBeEnabled()
    expect(router.state.location.pathname).toBe('/event/kurumi/quiz')
    expect(router.state.location.search).not.toHaveProperty('t')
  })

  it('알 수 없는 인물 값은 조용히 무시하고 오늘의 시장 첫 화면을 보인다', async () => {
    await openEvent('/event/kurumi/quiz?t=mother', QUIZ)

    expect(
      quiz().queryByRole('article', { name: '친구의 결과' }),
    ).not.toBeInTheDocument()
    expect(quiz().getByRole('button', { name: '시작하기' })).toBeEnabled()
  })
})

describe('EventKurumiPage 출처 줄의 「관계없음」 고지', () => {
  /** 고지는 출처 줄(바닥 `footer`) 안, TMDB 고지 다음 마지막 문단이다. */
  function expectDisclaimerLast(language: keyof typeof SOURCE_DISCLAIMER) {
    const disclaimer = screen.getByText(SOURCE_DISCLAIMER[language])
    const sourceNote = disclaimer.closest('footer')
    expect(sourceNote).not.toBeNull()
    expect(
      within(sourceNote as HTMLElement)
        .getByText(TMDB_NOTICE)
        .compareDocumentPosition(disclaimer) & Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy()
    expect(disclaimer.nextElementSibling).toBeNull()
  }

  it.each([
    { language: 'ko', cover: COVER },
    { language: 'en', cover: 'Kurumi Investment Showdown' },
  ] as const)(
    '표지 출처 줄 맨 끝에 Yris가 작품 권리사와 관계없다는 고지를 $language 문장으로 단다',
    async ({ language, cover }) => {
      await renderApp({ initialPath: '/event/kurumi', language })
      await screenHeading(cover)

      expectDisclaimerLast(language)
    },
  )

  it.each([
    {
      language: 'ko',
      title: QUIZ,
      start: '시작하기',
      mine: '나의 결과',
      answers: ANSWERS.kurumi,
    },
    {
      language: 'en',
      title: 'Who Do You Invest Like?',
      start: 'Start',
      mine: 'My result',
      answers: [
        'Trading app. Leverage to the max first',
        'On the buy-more button. Just lower the average',
        'Analyze it first… then hop on anyway',
        'Sneakily in class. In the bathroom too',
        'A fight you lose the moment you give up',
      ],
    },
  ] as const)(
    '게임 2 결과 화면 맨 아래 출처 줄에도 같은 고지가 $language 문장으로 보인다',
    async ({ language, title, start, mine, answers }) => {
      const user = userEvent.setup()
      await renderApp({ initialPath: '/event/kurumi/quiz', language })
      await screenHeading(title)
      await user.click(region(title).getByRole('button', { name: start }))
      for (const label of answers) {
        await user.click(region(title).getByText(label))
      }

      expect(
        region(title).getByRole('article', { name: mine }),
      ).toBeInTheDocument()
      expectDisclaimerLast(language)
    },
  )
})

describe('EventKurumiPage 설문 공지', () => {
  it('성향 테스트 문항 중에는 설문 공지를 숨기고, 결과가 나오자마자 띄운다', async () => {
    const rendered = await renderApp({ initialPath: '/event/kurumi/quiz' })
    await screenHeading(QUIZ)
    const user = userEvent.setup()
    const notice = () => screen.queryByRole('complementary', { name: '공지' })
    await waitFor(() =>
      expect(
        rendered.queryClient.getQueryState(['notice-snackbar'])?.status,
      ).toBe('success'),
    )
    await user.click(quiz().getByRole('button', { name: '시작하기' }))

    expect(currentQuestion()).toHaveTextContent(FIRST_QUESTION)
    expect(notice()).not.toBeInTheDocument()

    await answerQuiz(user, ANSWERS.kurumi)
    expect(
      await screen.findByRole('complementary', { name: '공지' }),
    ).toBeInTheDocument()
  })
})
