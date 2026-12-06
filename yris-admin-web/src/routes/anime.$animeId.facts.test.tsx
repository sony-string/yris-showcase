import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { resetFactMocks } from '@/mocks/fact-handlers'
import { resetOverviewMocks } from '@/mocks/handlers'
import { server } from '@/mocks/server'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 원천 사실 목록 화면 — 진입·정렬·이어 보기·대상 주소·필드 목록·쓰인 뷰·근거·대기 표시·화면 상태
 * (SPEC 케이스 1~16).
 */

const FACTS = '/anime/12/facts'
const EREN = 'character-graph-characters-1'

/** 목록 요청 주소를 모은다 — 대상 반복 파라미터와 버린 필터를 본다. */
function recordFactRequests() {
  const urls: URL[] = []
  const listener = ({ request }: { request: Request }) => {
    const url = new URL(request.url)
    if (url.pathname.endsWith('/facts')) urls.push(url)
  }
  server.events.on('request:start', listener)
  return {
    urls,
    stop: () => server.events.removeListener('request:start', listener),
  }
}

async function openFacts(path = FACTS) {
  const app = await renderAppWithSession({ initialPath: path })
  await screen.findByRole('region', { name: '사실 목록' })
  return app
}

async function expandSubject(name: string, count: number) {
  await userEvent.click(
    screen.getByRole('button', { name: `${name} 사실 ${count}건 펼치기` }),
  )
}

const factCard = (name: string) => screen.getByRole('article', { name })

beforeEach(() => {
  resetFactMocks()
  resetOverviewMocks()
})

afterEach(() => {
  server.events.removeAllListeners()
})

describe('사실 목록 — 진입·정렬·대상 주소', () => {
  it('진입하면 사실 목록 탭만 활성이고 검수 작업대는 서지 않는다', async () => {
    await openFacts()

    expect(screen.getByRole('link', { name: '사실 목록' })).toHaveAttribute(
      'aria-current',
      'page',
    )
    expect(screen.getByRole('link', { name: '블록 뷰' })).not.toHaveAttribute(
      'aria-current',
    )
    expect(
      screen.queryByRole('group', { name: '검수 축' }),
    ).not.toBeInTheDocument()
    expect(
      screen.getByRole('heading', { level: 1, name: '원천 사실 목록' }),
    ).toBeInTheDocument()
  })

  it('위험 대상이 맨 위에 서고 채점 전·채점 정보 없음 사실은 그 뒤에 배지만 붙는다', async () => {
    await openFacts(`${FACTS}?block=world-memo`)

    const subjects = screen
      .getAllByRole('region', { name: / 대상$/ })
      .map((region) => region.getAttribute('aria-label'))
    expect(subjects).toStrictEqual([
      'The three walls 대상',
      'The Survey Corps 대상',
      'Titan shifters 대상',
    ])
    expect(
      within(
        screen.getByRole('region', { name: 'The three walls 대상' }),
      ).getByText('위험'),
    ).toBeInTheDocument()
    expect(
      within(
        screen.getByRole('region', { name: 'The Survey Corps 대상' }),
      ).queryByText('위험'),
    ).not.toBeInTheDocument()

    await expandSubject('The three walls', 1)
    await expandSubject('The Survey Corps', 2)
    await expandSubject('Titan shifters', 1)

    expect(
      within(factCard('4화 · 세계관 메모 · The three walls 사실')).getByRole(
        'group',
        {
          name: '위험 표시',
        },
      ),
    ).toHaveTextContent('환각 의심')
    expect(
      within(factCard('10화 · 세계관 메모 · The Survey Corps 사실')).getByRole(
        'group',
        {
          name: '위험 표시',
        },
      ),
    ).toHaveTextContent('채점 전')
    expect(
      within(factCard('11화 · 세계관 메모 · Titan shifters 사실')).getByRole(
        'group',
        {
          name: '위험 표시',
        },
      ),
    ).toHaveTextContent('채점 정보 없음')
    expect(
      within(
        factCard('11화 · 세계관 메모 · The Survey Corps 사실'),
      ).queryByRole('group', {
        name: '위험 표시',
      }),
    ).not.toBeInTheDocument()
  })

  it('기본 목록은 누출·환각·채점 미완 대상을 먼저 세운다', async () => {
    await openFacts()

    const first = screen
      .getAllByRole('region', { name: / 대상$/ })
      .slice(0, 4)
      .map((region) => region.getAttribute('aria-label'))
    expect(first).toStrictEqual([
      'The three walls 대상',
      'The basement key 대상',
      'Battle of Trost 대상',
      expect.any(String),
    ])
    expect(
      within(
        screen.getByRole('region', { name: 'The basement key 대상' }),
      ).getByText('위험'),
    ).toBeInTheDocument()
  })

  it('대상을 펼치면 회차 순으로 한국어 이름표·영어 값·등록 이름과 관계 한 줄씩을 그린다', async () => {
    await openFacts()

    await expandSubject('Eren Yeager', 3)

    const articles = within(
      screen.getByRole('region', { name: 'Eren Yeager 대상' }),
    ).getAllByRole('article')
    expect(
      articles.map((article) => article.getAttribute('aria-label')),
    ).toStrictEqual([
      '3화 · 인물 관계도 · Eren Yeager 사실',
      '7화 · 인물 관계도 · Eren Yeager 사실',
      '12화 · 인물 관계도 · Eren Yeager 사실',
    ])
    expect(
      screen.getByText('3화 새 정보 → 7화 강화 → 12화 강화'),
    ).toBeInTheDocument()
    const relations = within(articles[1]).getByRole('list', {
      name: '관계 3개',
    })
    const lines = within(relations).getAllByRole('listitem')
    expect(lines).toHaveLength(3)
    expect(lines[1]).toHaveTextContent(
      'Reiner Braun (라이너 브라운) · 상대 인물: Reiner Braun (라이너 브라운) · 관계 설명: Trains in the same squad. · 관계 종류: colleague (동료) · 감정: Neutral (중립)',
    )
    expect(lines[2]).toHaveTextContent('이름 없음 · entity-unregistered-9')
    expect(
      within(articles[1]).getByRole('list', { name: '인물 1개' }),
    ).toHaveTextContent(
      'Eren Yeager (엘런 예거) · entityId: Eren Yeager (엘런 예거) · 별칭: Attack Titan · 소속: Survey Corps',
    )
  })

  it('주소의 대상만 펼친 채로 열고 요청에 대상을 반복해 싣는다', async () => {
    const recorder = recordFactRequests()
    await openFacts(
      `${FACTS}?block=character-graph&subject=${encodeURIComponent(JSON.stringify([EREN, 'character-graph-characters-2']))}`,
    )
    recorder.stop()

    expect(screen.getAllByRole('region', { name: / 대상$/ })).toHaveLength(2)
    expect(factCard('7화 · 인물 관계도 · Eren Yeager 사실')).toBeInTheDocument()
    expect(recorder.urls[0].searchParams.getAll('subject')).toStrictEqual([
      EREN,
      'character-graph-characters-2',
    ])
    expect(recorder.urls[0].searchParams.get('block')).toBe('character-graph')
  })

  it('손으로 친 글자 하나짜리 대상 주소도 그 대상만 연다', async () => {
    await openFacts(`${FACTS}?subject=${EREN}`)

    expect(screen.getAllByRole('region', { name: / 대상$/ })).toHaveLength(1)
    expect(factCard('3화 · 인물 관계도 · Eren Yeager 사실')).toBeInTheDocument()
  })

  it('형식이 틀린 회차·위험은 버리고 전체로 연다', async () => {
    const recorder = recordFactRequests()
    await openFacts(`${FACTS}?episode=0&risk=x`)
    recorder.stop()

    expect(
      screen.getAllByRole('region', { name: / 대상$/ }).length,
    ).toBeGreaterThan(0)
    expect(recorder.urls[0].search).toBe('')
  })

  it('곡 목록에서 수집된 삽입곡 사실은 숨기고 그 수와 삽입곡 링크 탭을 알린다', async () => {
    await openFacts()

    expect(
      screen.getByText(
        /곡 목록에서 수집된 삽입곡 사실 2건은 여기 보이지 않습니다/,
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('link', { name: '삽입곡 링크 탭' }),
    ).toHaveAttribute('href', expect.stringContaining('/anime/12/song-links'))
  })
})

describe('사실 목록 — 필터 바', () => {
  it('위험·회차를 고르면 주소가 바뀌고 그 조건으로 1쪽부터 다시 받는다', async () => {
    const { router } = await openFacts()

    await userEvent.selectOptions(
      screen.getByRole('combobox', { name: '위험' }),
      'flagged',
    )
    await waitFor(() => {
      expect(router.state.location.searchStr).toBe('?risk=flagged')
    })
    await waitFor(() => {
      expect(screen.getAllByRole('region', { name: / 대상$/ })).toHaveLength(3)
    })

    await userEvent.type(screen.getByRole('spinbutton', { name: /회차/ }), '5')
    await userEvent.tab()

    await waitFor(() => {
      expect(router.state.location.searchStr).toBe('?risk=flagged&episode=5')
    })
    expect(
      await screen.findByRole('region', { name: 'The basement key 대상' }),
    ).toBeInTheDocument()
  })

  it('대상 칩을 누르면 그 대상 필터만 푼다', async () => {
    const { router } = await openFacts(
      `${FACTS}?subject=${EREN}&block=character-graph`,
    )

    await userEvent.click(
      screen.getByRole('button', { name: '대상 Eren Yeager 필터 풀기' }),
    )

    await waitFor(() => {
      expect(router.state.location.searchStr).toBe('?block=character-graph')
    })
  })
})

describe('사실 목록 — 쓰인 뷰·근거', () => {
  it('쓰인 뷰를 펼치면 경계·언어·블록이 실린 블록 뷰 링크를 그린다', async () => {
    await openFacts(`${FACTS}?subject=${EREN}`)
    const card = factCard('7화 · 인물 관계도 · Eren Yeager 사실')

    await userEvent.click(
      within(card).getByRole('button', {
        name: '7화 Eren Yeager 쓰인 뷰 보기',
      }),
    )

    const link = await within(card).findByRole('link', {
      name: '11화 EN 인물 관계도 뷰 열기',
    })
    const href = link.getAttribute('href') ?? ''
    expect(href).toContain('/anime/12/blocks/views?')
    expect(href).toContain('boundary=11')
    expect(href).toContain('lang=en')
    expect(href).toContain('block=character-graph')
  })

  it('쓰인 뷰가 없으면 미노출, 출처 기록 없는 뷰만 있으면 알 수 없음이라 말한다', async () => {
    await openFacts(
      `${FACTS}?subject=${encodeURIComponent(JSON.stringify(['deduction-board-suspect-0', 'character-graph-characters-0']))}`,
    )

    expect(
      within(factCard('1화 · 증거/추론 보드 · The traitor 사실')).getByText(
        '현재 뷰 미노출 — 챗봇은 읽음',
      ),
    ).toBeInTheDocument()
    const armin = factCard('2화 · 인물 관계도 · Armin Arlert 사실')
    expect(
      within(armin).getByText('쓰인 뷰 알 수 없음 — 출처 기록 없는 뷰 2개'),
    ).toBeInTheDocument()
    expect(
      within(armin).queryByText('현재 뷰 미노출 — 챗봇은 읽음'),
    ).not.toBeInTheDocument()
  })

  it('좌표를 풀 수 없는 출처 미기록 뷰는 링크 없이 글자만 그린다', async () => {
    await openFacts(`${FACTS}?subject=${EREN}`)
    const card = factCard('12화 · 인물 관계도 · Eren Yeager 사실')

    await userEvent.click(
      within(card).getByRole('button', {
        name: '12화 Eren Yeager 쓰인 뷰 보기',
      }),
    )

    expect(await within(card).findByText('legacy-view#12')).not.toHaveAttribute(
      'href',
    )
    expect(
      within(card).getByRole('link', { name: '12:12:ko:season-summary' }),
    ).toHaveAttribute('href', expect.stringContaining('block=season-summary'))
  })

  async function openEvidence(subjectKey: string, card: string, name: string) {
    await openFacts(`${FACTS}?subject=${subjectKey}`)
    const article = factCard(card)
    await userEvent.click(
      within(article).getByRole('button', { name: `${name} 근거 보기` }),
    )
    return within(article).findByRole('region', { name: `${name} 근거` })
  }

  it('위키 근거는 문장과 위키 문서 링크를 보인다', async () => {
    const panel = await openEvidence(
      EREN,
      '3화 · 인물 관계도 · Eren Yeager 사실',
      '3화 Eren Yeager',
    )

    expect(
      await within(panel).findByText(
        'Eren swears to kill every Titan after his mother dies.',
      ),
    ).toBeInTheDocument()
    expect(within(panel).getByText('위키 살균 문장')).toBeInTheDocument()
    expect(
      within(panel).getByRole('link', { name: '위키 문서' }),
    ).toHaveAttribute('target', '_blank')
  })

  it('원천이 바뀐 근거는 서버가 문장을 실어도 그리지 않고 추출 당시 개정본으로 잇는다', async () => {
    const panel = await openEvidence(
      EREN,
      '12화 · 인물 관계도 · Eren Yeager 사실',
      '12화 Eren Yeager',
    )

    expect(
      await within(panel).findByText(
        '원천이 바뀌어 근거 문장이 어긋났을 수 있음',
      ),
    ).toBeInTheDocument()
    expect(
      within(panel).queryByText('Eren carries the boulder.'),
    ).not.toBeInTheDocument()
    expect(
      within(panel).getByRole('link', { name: '추출 당시 위키 개정본' }),
    ).toHaveAttribute('href', expect.stringContaining('oldid=4021'))
  })

  it('줄거리 판이 바뀐 근거는 그 표시와 추출 당시 판의 문장을 보인다', async () => {
    const panel = await openEvidence(
      'character-graph-characters-2',
      '3화 · 인물 관계도 · Mikasa Ackerman 사실',
      '3화 Mikasa Ackerman',
    )

    expect(
      await within(panel).findByText('줄거리 판이 바뀜 — 추출 당시 판의 문장'),
    ).toBeInTheDocument()
    expect(
      within(panel).getByText('Mikasa pulls Eren away from the gate.'),
    ).toBeInTheDocument()
  })

  it('추출 판 기록이 없어 믿을 수 없는 근거는 문장 없이 지금 위키 문서로 잇는다', async () => {
    const panel = await openEvidence(
      'character-graph-characters-0',
      '2화 · 인물 관계도 · Armin Arlert 사실',
      '2화 Armin Arlert',
    )

    expect(
      await within(panel).findByText(
        '추출 판 기록이 없어 근거 문장을 확인할 수 없음',
      ),
    ).toBeInTheDocument()
    expect(
      within(panel).queryByText('Stale sentence the screen must not draw.'),
    ).not.toBeInTheDocument()
    expect(
      within(panel).getByRole('link', { name: '지금 위키 문서' }),
    ).toBeInTheDocument()
  })

  it('자막 파생 사실 근거는 후보 문장과 이어진 사실을, 원천이 바뀌었으면 보조 글을 함께 보인다', async () => {
    const auto = await openEvidence(
      'ability-table-rows-0',
      '1화 · 능력 정리 · Titan transformation 사실',
      '1화 Titan transformation',
    )

    expect(
      await within(auto).findByText('Eren transforms after biting his hand.'),
    ).toBeInTheDocument()
    expect(within(auto).getByText('Eren bites his hand.')).toBeInTheDocument()
    expect(
      within(auto).getByText('{"anchor":"ep1-line-40"}'),
    ).toBeInTheDocument()
    expect(
      within(auto).queryByText('원천 판이 바뀌었을 수 있음'),
    ).not.toBeInTheDocument()
  })

  it('원천이 바뀐 자막 파생 사실 근거는 문장에 보조 글을 붙인다', async () => {
    const panel = await openEvidence(
      'ability-table-rows-1',
      '2화 · 능력 정리 · Hardening 사실',
      '2화 Hardening',
    )

    expect(
      await within(panel).findByText('The armored Titan’s skin hardens.'),
    ).toBeInTheDocument()
    expect(
      within(panel).getByText('원천 판이 바뀌었을 수 있음'),
    ).toBeInTheDocument()
  })

  it('위키 없는 자막 줄거리 근거가 바뀌었으면 경고만 보이고 링크가 없다', async () => {
    const panel = await openEvidence(
      'timeline-timeline-0',
      '9화 · 최근 타임라인 · The fall of Wall Maria 사실',
      '9화 The fall of Wall Maria',
    )

    expect(
      await within(panel).findByText(
        '원천이 바뀌어 근거 문장이 어긋났을 수 있음',
      ),
    ).toBeInTheDocument()
    expect(within(panel).queryByRole('link')).not.toBeInTheDocument()
  })

  it('교정된 사실의 근거는 고치기 전 값의 근거라고 먼저 밝힌다', async () => {
    const panel = await openEvidence(
      EREN,
      '7화 · 인물 관계도 · Eren Yeager 사실',
      '7화 Eren Yeager',
    )

    expect(
      await within(panel).findByText('고치기 전 값의 근거'),
    ).toBeInTheDocument()
    expect(
      within(factCard('7화 · 인물 관계도 · Eren Yeager 사실')).getByText(
        '교정됨',
      ),
    ).toBeInTheDocument()
  })
})

describe('사실 목록 — 대기 표시', () => {
  it('사실마다 대기 명령을 행위자·시각과 함께, 대상 전체 명령은 대상 머리에 한 번만 보인다', async () => {
    await openFacts(
      `${FACTS}?subject=${encodeURIComponent(JSON.stringify([EREN, 'character-graph-characters-2', 'world-memo-worldMemo-1']))}`,
    )

    const eren = factCard('7화 · 인물 관계도 · Eren Yeager 사실')
    const markers = within(eren).getByRole('list', { name: '대기 명령' })
    expect(within(markers).getAllByRole('listitem')).toHaveLength(2)
    expect(within(markers).getByText('admin-example2')).toBeInTheDocument()
    expect(within(markers).getByText('내 명령')).toBeInTheDocument()
    expect(
      within(markers).getByText('소화 실패 — 취소 필요'),
    ).toBeInTheDocument()
    expect(
      within(markers).getByText(/사실이 그사이 바뀌어 대상을 찾지 못함/),
    ).toBeInTheDocument()
    expect(
      within(eren).getByText('→ 대기 값: 감정 Hostility (적대)'),
    ).toBeInTheDocument()

    expect(
      within(factCard('3화 · 인물 관계도 · Mikasa Ackerman 사실')).getByText(
        '회차 사실 삭제 대기',
      ),
    ).toBeInTheDocument()
    const corps = screen.getByRole('region', { name: 'The Survey Corps 대상' })
    expect(within(corps).getAllByText('대상 전체 삭제 대기')).toHaveLength(1)
  })

  it('대기 표시의 취소는 사유를 받아 거두고 그 대상을 다시 읽는다', async () => {
    let body: unknown = null
    server.events.on('request:start', async ({ request }) => {
      if (request.url.endsWith('/v1/commands/fact-cmd-1/cancel')) {
        body = await request.clone().json()
      }
    })
    await openFacts(`${FACTS}?subject=${EREN}`)
    const eren = factCard('7화 · 인물 관계도 · Eren Yeager 사실')

    await userEvent.click(
      within(eren).getByRole('button', {
        name: '고치기 대기 7화 Eren Yeager · Reiner Braun (라이너 브라운) 명령 취소',
      }),
    )
    await userEvent.type(
      await screen.findByRole('textbox', { name: /취소 사유/ }),
      '잘못 적재',
    )
    await userEvent.click(screen.getByRole('button', { name: '취소 요청' }))

    expect(await screen.findByText('명령을 취소했습니다')).toBeInTheDocument()
    await waitFor(() => {
      expect(
        within(factCard('7화 · 인물 관계도 · Eren Yeager 사실')).queryByText(
          'admin-example2',
        ),
      ).not.toBeInTheDocument()
    })
    expect(body).toStrictEqual({ reason: '잘못 적재' })
  })
})

describe('사실 목록 — 이어 보기·화면 상태', () => {
  it('대상 더 불러오기로 다음 쪽을 이어 붙이고 끝이면 마지막 대상이라 알린다', async () => {
    await openFacts()
    expect(screen.getAllByRole('region', { name: / 대상$/ })).toHaveLength(30)

    await userEvent.click(
      screen.getByRole('button', { name: '대상 더 불러오기' }),
    )

    expect(await screen.findByText('마지막 대상입니다')).toBeInTheDocument()
    expect(
      screen.getAllByRole('region', { name: / 대상$/ }).length,
    ).toBeGreaterThan(30)
  })

  it('새로 읽기는 받아 둔 쪽을 전부 다시 받지 않고 첫 쪽만 새로 받는다', async () => {
    await openFacts()
    await userEvent.click(
      screen.getByRole('button', { name: '대상 더 불러오기' }),
    )
    expect(await screen.findByText('마지막 대상입니다')).toBeInTheDocument()

    const recorder = recordFactRequests()
    await userEvent.click(screen.getByRole('button', { name: '새로 읽기' }))
    await waitFor(() =>
      expect(screen.getAllByRole('region', { name: / 대상$/ })).toHaveLength(
        30,
      ),
    )
    recorder.stop()

    expect(recorder.urls).toHaveLength(1)
    expect(recorder.urls[0].searchParams.has('cursor')).toBe(false)
  })

  it('다음 쪽이 실패하면 받은 대상을 두고 그 자리에서 다시 시도로 회복한다', async () => {
    let shouldFail = true
    server.use(
      http.get('*/v1/anime/:animeId/facts', ({ request }) => {
        if (shouldFail && new URL(request.url).searchParams.has('cursor')) {
          shouldFail = false
          return new HttpResponse(null, { status: 500 })
        }
        return undefined
      }),
    )
    await openFacts()

    await userEvent.click(
      screen.getByRole('button', { name: '대상 더 불러오기' }),
    )
    const retry = await screen.findByRole('button', {
      name: '사실 목록 이어 불러오기 다시 시도',
    })
    expect(screen.getAllByRole('region', { name: / 대상$/ })).toHaveLength(30)

    await userEvent.click(retry)

    expect(await screen.findByText('마지막 대상입니다')).toBeInTheDocument()
  })

  it('첫 쪽이 실패하면 목록 자리에만 오류와 다시 시도를 보이고 필터 바는 남는다', async () => {
    server.use(
      http.get(
        '*/v1/anime/:animeId/facts',
        () => new HttpResponse(null, { status: 500 }),
      ),
    )
    await renderAppWithSession({ initialPath: FACTS })

    expect(
      await screen.findByRole('button', { name: '사실 목록 다시 시도' }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('region', { name: '사실 필터' }),
    ).toBeInTheDocument()
  })

  it('조건을 읽을 수 없다는 거절이면 다시 시도 없이 필터 지우기를 보인다', async () => {
    server.use(
      http.get('*/v1/anime/:animeId/facts', () =>
        HttpResponse.json(
          { type: 'invalid-query', title: 'invalid-query', status: 400 },
          { status: 400 },
        ),
      ),
    )
    await renderAppWithSession({ initialPath: FACTS })

    expect(
      await screen.findByText('주소의 조건을 읽을 수 없습니다'),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('button', { name: '사실 목록 다시 시도' }),
    ).not.toBeInTheDocument()
    expect(
      screen.getAllByRole('link', { name: '필터 지우기' }).length,
    ).toBeGreaterThan(1)
  })

  it('필드 규칙을 못 읽으면 원래 필드 이름으로 그리고 배너를 띄우며 고치기를 끈다', async () => {
    server.use(
      http.get(
        '*/v1/fact-field-rules',
        () => new HttpResponse(null, { status: 500 }),
      ),
    )
    await openFacts(`${FACTS}?subject=${EREN}`)

    expect(
      await screen.findAllByText(
        '필드 이름표를 불러오지 못했습니다 — 원래 필드 이름으로 보입니다',
      ),
    ).not.toHaveLength(0)
    const card = factCard('7화 · 인물 관계도 · Eren Yeager 사실')
    expect(within(card).getByText('characters')).toBeInTheDocument()
    expect(
      within(card).getByRole('button', { name: '7화 Eren Yeager 고치기' }),
    ).toBeDisabled()
  })

  it('사실이 없는 작품·조건에 맞는 사실 없음·주소의 대상 없음을 각각 알린다', async () => {
    const { unmount } = await renderAppWithSession({
      initialPath: '/anime/999/facts',
    })
    expect(
      await screen.findByText('이 작품에는 아직 원천 사실이 없습니다'),
    ).toBeInTheDocument()
    unmount()

    const filtered = await renderAppWithSession({
      initialPath: `${FACTS}?episode=99`,
    })
    expect(
      await screen.findByText('조건에 맞는 사실이 없습니다'),
    ).toBeInTheDocument()
    filtered.unmount()

    await renderAppWithSession({ initialPath: `${FACTS}?subject=nope` })
    expect(
      await screen.findByText(
        '주소의 대상을 찾지 못했습니다 — 지워졌거나 다른 대상으로 합쳐졌을 수 있습니다',
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('link', { name: '대상 필터 풀기' }),
    ).toBeInTheDocument()
  })
})

describe('사실 목록 — 사실만 반영', () => {
  const applyBar = () => screen.getByRole('region', { name: '사실만 반영' })

  it('대기·소화 실패 수를 보이고 확인을 거쳐 본문 정확히 사실만 반영으로 발주한다', async () => {
    const bodies: unknown[] = []
    const requested: string[] = []
    server.events.on('request:start', async ({ request }) => {
      const path = new URL(request.url).pathname
      if (request.method === 'GET') requested.push(path)
      if (request.method === 'POST' && path.endsWith('/jobs')) {
        bodies.push(await request.clone().json())
      }
    })
    await openFacts()

    expect(applyBar()).toHaveTextContent(
      '대기 중인 원천 사실 명령 4건 · 소화 실패 1건 — 다시 고치거나 취소하세요',
    )
    await userEvent.click(
      within(applyBar()).getByRole('button', { name: '사실만 반영 (4건)' }),
    )
    const confirmDialog = await screen.findByRole('dialog')
    expect(confirmDialog).toHaveTextContent(
      '대기 중인 원천 사실 명령 4건만 소화합니다.',
    )
    requested.length = 0
    await userEvent.click(
      within(confirmDialog).getByRole('button', { name: '사실만 반영' }),
    )

    expect(
      await within(applyBar()).findByText(/사실만 반영을 접수했습니다/),
    ).toBeInTheDocument()
    expect(bodies).toStrictEqual([{ jobType: 'fact_apply' }])
    await waitFor(() => {
      expect(requested).toContain('/v1/anime/12/jobs')
      expect(requested).toContain('/v1/anime/12/pending-commands')
    })
    expect(requested).not.toContain('/v1/anime/12/facts')
    expect(
      within(applyBar()).getByRole('link', { name: '작품 개요로' }),
    ).toBeInTheDocument()
  })

  it('대기 명령이 없으면 단추를 끄고 사유를 보인다', async () => {
    await renderAppWithSession({ initialPath: '/anime/41/facts' })
    await screen.findByText('이 작품에는 아직 원천 사실이 없습니다')

    expect(
      within(applyBar()).getByRole('button', { name: '사실만 반영 (0건)' }),
    ).toBeDisabled()
    expect(applyBar()).toHaveTextContent(
      '고치거나 지운 사실이 없습니다 — 사실 목록에서 고치거나 지운 뒤 반영합니다',
    )
  })

  it('진행 중 잡이 있으면 단추를 끄고 사유를 보인다', async () => {
    server.use(
      http.get('*/v1/anime/:animeId/pending-commands', () =>
        HttpResponse.json({ items: [], hasActiveJob: true }),
      ),
    )
    await openFacts()

    await waitFor(() => {
      expect(
        within(applyBar()).getByRole('button', { name: '사실만 반영 (4건)' }),
      ).toBeDisabled()
    })
    expect(applyBar()).toHaveTextContent(
      '실행 중인 잡이 있어 발주할 수 없습니다',
    )
  })

  it('반영할 명령이 없다는 거절이면 그 문구를 보이고 대기 수를 다시 읽는다', async () => {
    const requested: string[] = []
    server.use(
      http.post('*/v1/anime/:animeId/jobs', () =>
        HttpResponse.json(
          { type: 'no-pending-fact-commands', title: 'x', status: 409 },
          { status: 409 },
        ),
      ),
    )
    server.events.on('request:start', ({ request }) => {
      const url = new URL(request.url)
      if (url.pathname.endsWith('/facts')) requested.push(url.search)
    })
    await openFacts()
    requested.length = 0

    await userEvent.click(
      within(applyBar()).getByRole('button', { name: '사실만 반영 (4건)' }),
    )
    await userEvent.click(
      within(await screen.findByRole('dialog')).getByRole('button', {
        name: '사실만 반영',
      }),
    )

    expect(
      await within(applyBar()).findByText(
        '반영할 원천 사실 명령이 없습니다 — 이미 소화·취소됐거나 성공한 실행이 아직 없습니다',
      ),
    ).toBeInTheDocument()
    await waitFor(() => {
      expect(requested).toStrictEqual([''])
    })
  })

  it('최근 사실만 반영이 실패했으면 그 원인을 알린다', async () => {
    server.use(
      http.get('*/v1/anime/:animeId/jobs', () =>
        HttpResponse.json({
          items: [
            {
              jobId: 'job-f',
              jobType: 'fact_apply',
              status: 'failed',
              stageStates: {},
              failureReason: '원천 사실 명령 소화 실패 1건',
              requestedRange: null,
              requestedIsEmpty: true,
              effectiveRange: null,
              effectiveIsEmpty: null,
              traceUrl: null,
              queuedAt: '2026-10-19T00:00:00Z',
              cancelRequestedAt: null,
              cancelRequestedBy: null,
            },
          ],
        }),
      ),
    )
    await openFacts()

    expect(
      await within(applyBar()).findByText(
        '최근 사실만 반영 실패 — 원천 사실 명령 소화 실패 1건',
      ),
    ).toBeInTheDocument()
  })
})

describe('사실 목록 — 모두 펼치기·접기', () => {
  const toggles = () =>
    screen.getAllByRole('button', { name: / 사실 \d+건 (펼치기|접기)$/ })

  it('모두 펼치기는 받은 묶음을 전부 열고 모두 접기는 전부 닫으며, 그 뒤에도 묶음마다 다시 열 수 있다', async () => {
    await openFacts(`${FACTS}?block=world-memo`)
    const bulk = screen.getByRole('group', {
      name: '대상 묶음 한꺼번에 펼치기·접기',
    })
    expect(toggles().length).toBeGreaterThan(1)
    expect(
      toggles().every((b) => b.getAttribute('aria-expanded') === 'false'),
    ).toBe(true)

    await userEvent.click(
      within(bulk).getByRole('button', { name: '모두 펼치기' }),
    )
    expect(
      toggles().every((b) => b.getAttribute('aria-expanded') === 'true'),
    ).toBe(true)

    await userEvent.click(
      within(bulk).getByRole('button', { name: '모두 접기' }),
    )
    expect(
      toggles().every((b) => b.getAttribute('aria-expanded') === 'false'),
    ).toBe(true)

    await userEvent.click(toggles()[0])
    expect(toggles()[0]).toHaveAttribute('aria-expanded', 'true')
    expect(toggles()[1]).toHaveAttribute('aria-expanded', 'false')
  })
})
