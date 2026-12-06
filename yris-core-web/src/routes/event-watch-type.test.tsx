import { afterEach, describe, expect, it, vi } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { renderApp } from '@/test/test-utils'
import { STORAGE_KEYS } from '@/lib/storage'
import ko from '@/locales/ko.json'
import {
  ANIME,
  QUESTIONS,
  WATCH_TYPES,
  encodeAnswers,
  goodMatchOf,
  revealedAnswers,
  scoreAnswers,
  typeByCode,
  typeBySlug,
} from './-event-watch-type/watch-type-data'

/**
 * 「내 애니 시청 유형」 테스트(/test/watch-type) — 시작 → 12문항 → 결과, 공유로 들어온 결과 화면, 궁합.
 *
 * 서버가 없는 화면이라 MSW 핸들러를 쓰지 않는다. 방문 분석은 데이터 영역(`window.dataLayer`)에 들어간
 * 이벤트만 본다.
 */

function eventsNamed(name: string): Record<string, unknown>[] {
  return (window.dataLayer ?? []).flatMap((entry) =>
    typeof entry === 'object' &&
    entry !== null &&
    'event' in entry &&
    entry.event === name &&
    'event_params' in entry
      ? [entry.event_params as Record<string, unknown>]
      : [],
  )
}

const afterglow = typeBySlug('afterglow-keeper')
if (afterglow === null) throw new Error('afterglow-keeper 유형이 없다')

describe('이벤트 「내 애니 시청 유형」(/event/watch-type)', () => {
  afterEach(() => {
    vi.useRealTimers()
  })

  it('시작 화면은 사이트 셸 없이 제목(h1)과 시작 버튼을 보여 준다', async () => {
    await renderApp({ initialPath: '/event/watch-type' })

    const main = screen.getByRole('main')
    // 제목은 줄바꿈이 든 문구라 공백 하나로 접어 비교한다.
    expect(within(main).getByRole('heading', { level: 1 })).toHaveTextContent(
      ko['event.watchType.intro.title'].replace('\n', ' '),
    )
    // 이벤트 화면은 사이트 셸(머리줄·바닥줄) 없이 선다 — 본문 밖의 banner·contentinfo가 없다. 본문 안
    // 이벤트 틀의 <header>는 브라우저에서 banner가 아니지만 테스트 라이브러리는 세므로 본문 밖 것만 본다.
    const outsideMain = (element: HTMLElement) => !main.contains(element)
    expect(screen.queryAllByRole('banner').filter(outsideMain)).toHaveLength(0)
    expect(
      screen.queryAllByRole('contentinfo').filter(outsideMain),
    ).toHaveLength(0)
    expect(
      within(main).getByRole('button', {
        name: ko['event.watchType.intro.start'],
      }),
    ).toBeInTheDocument()
  })

  it('시작을 누르면 첫 문항이 선택지 넷과 함께 뜨고, 선택지를 고르면 다음 문항으로 넘어간다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/event/watch-type' })

    await user.click(
      screen.getByRole('button', { name: ko['event.watchType.intro.start'] }),
    )
    expect(eventsNamed('event_start')).toHaveLength(1)
    expect(screen.getByText('1 / 12')).toBeInTheDocument()
    expect(
      screen.getByRole('heading', { level: 2, name: QUESTIONS[0].text }),
    ).toBeInTheDocument()
    const first = screen.getByRole('list')
    expect(within(first).getAllByRole('button')).toHaveLength(4)

    await user.click(
      screen.getByRole('button', { name: QUESTIONS[0].options[0].text }),
    )
    expect(screen.getByText('2 / 12')).toBeInTheDocument()
    expect(screen.getByRole('progressbar')).toHaveAttribute(
      'aria-valuenow',
      '2',
    )

    // 이전 질문으로 돌아가면 그 답이 지워진다.
    await user.click(
      screen.getByRole('button', { name: ko['event.watchType.quiz.back'] }),
    )
    expect(screen.getByText('1 / 12')).toBeInTheDocument()
  })

  it('12문항을 다 고르면 유형을 찾는 중 화면을 거쳐 결과 주소로 넘어가고, 결과가 저장되며 완료 이벤트가 나간다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/event/watch-type' })

    await user.click(
      screen.getByRole('button', { name: ko['event.watchType.intro.start'] }),
    )
    for (const question of QUESTIONS) {
      await user.click(
        screen.getByRole('button', { name: question.options[0].text }),
      )
    }
    expect(
      screen.getByText(ko['event.watchType.analyzing']),
    ).toBeInTheDocument()
    expect(eventsNamed('event_complete')).toEqual([
      { event_id: 'watch_type', result_type: 'ending-first' },
    ])

    await waitFor(
      () =>
        expect(router.state.location.pathname).toBe(
          '/event/watch-type/ending-first',
        ),
      { timeout: 4000 },
    )
    // 답은 결과 주소에 실려 「내 답에서 보였어요」가 읽는다.
    expect(router.state.location.search).toMatchObject({
      a: 'aaaaaaaaaaaa',
    })
    expect(window.localStorage.getItem(STORAGE_KEYS.eventWatchType)).toBe(
      'ending-first',
    )
    await waitFor(() =>
      expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent(
        '결말 선취득자',
      ),
    )
    // 내 결과라 「당신은」과 공유 묶음이 선다.
    expect(
      screen.getByText(ko['event.watchType.result.youAre']),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: ko['event.watchType.share.copy'] }),
    ).toBeInTheDocument()
  })

  it('결과 화면은 유형 이름·태그·이런 사람이에요·궁합 두 카드·추천 애니 셋을 보여 주고, 추천은 1화 가이드로 이어진다', async () => {
    window.localStorage.setItem(STORAGE_KEYS.eventWatchType, 'afterglow-keeper')
    await renderApp({ initialPath: '/event/watch-type/afterglow-keeper' })

    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent(
      afterglow.name,
    )
    const tags = screen.getByRole('list', {
      name: ko['event.watchType.result.tagsLabel'],
    })
    expect(tags).toHaveTextContent('#음미파')
    expect(tags).toHaveTextContent('#감정파')
    const traits = screen.getByRole('region', {
      name: ko['event.watchType.result.traits'],
    })
    for (const trait of afterglow.traits)
      expect(within(traits).getByText(trait)).toBeInTheDocument()
    expect(within(traits).getByText(afterglow.happy)).toBeInTheDocument()
    expect(screen.getByText(goodMatchOf(afterglow).name)).toBeInTheDocument()

    const recs = screen.getByRole('region', {
      name: ko['event.watchType.recs.title'],
    })
    const links = within(recs).getAllByRole('link')
    // 추천 셋 + 전체 둘러보기
    expect(links).toHaveLength(4)
    expect(links[0]).toHaveAttribute('href', '/anime/17/guide/1/1')
    expect(links[3]).toHaveAttribute('href', '/anime')
    expect(eventsNamed('event_result_view')).toEqual([
      {
        event_id: 'watch_type',
        result_type: 'afterglow-keeper',
        is_mine: true,
      },
    ])
  })

  it('나와 닮은 애니 캐릭터는 결과 머리가 아닌 별도 절에 닮은 이유와 함께 서고, 그 캐릭터의 1화 가이드로 이어진다', async () => {
    const user = userEvent.setup()
    window.localStorage.setItem(STORAGE_KEYS.eventWatchType, 'afterglow-keeper')
    await renderApp({ initialPath: '/event/watch-type/afterglow-keeper' })

    const hero = screen.getByRole('region', { name: afterglow.name })
    expect(
      within(hero).queryByRole('img', { name: afterglow.character.name }),
    ).not.toBeInTheDocument()
    const section = screen.getByRole('region', {
      name: ko['event.watchType.character.title'],
    })
    expect(
      within(section).getByRole('img', { name: afterglow.character.name }),
    ).toBeInTheDocument()
    expect(
      within(section).getByText(afterglow.character.why),
    ).toBeInTheDocument()
    const guide = within(section).getByRole('link')
    expect(guide).toHaveAttribute('href', afterglow.character.guidePath)

    await user.click(guide)
    expect(eventsNamed('event_rec_click')).toEqual([
      {
        event_id: 'watch_type',
        result_type: 'afterglow-keeper',
        anime_id: afterglow.character.animeId,
        click_from: 'character',
      },
    ])
  })

  it('테스트를 막 마친 결과 주소에 답이 실려 있으면 내 답에서 보였어요가 고른 답과 해석을 보여 준다', async () => {
    // 첫 선택지만 고르면 결말 선취득자(BATO)다.
    const answers = QUESTIONS.map(() => 0)
    const endingFirst = typeByCode(scoreAnswers(answers))
    window.localStorage.setItem(STORAGE_KEYS.eventWatchType, endingFirst.slug)
    await renderApp({
      initialPath: `/event/watch-type/${endingFirst.slug}?a=${encodeAnswers(answers)}`,
    })

    const revealed = screen.getByRole('region', {
      name: ko['event.watchType.revealed.title'],
    })
    const expected = revealedAnswers(endingFirst, answers)
    expect(expected.length).toBeGreaterThan(0)
    expect(within(revealed).getAllByRole('listitem')).toHaveLength(
      expected.length,
    )
    for (const { option } of expected)
      expect(within(revealed).getByText(option.reading)).toBeInTheDocument()
  })

  it('답이 없거나 유형과 어긋난 답이 실린 결과에는 내 답에서 보였어요가 없다', async () => {
    window.localStorage.setItem(STORAGE_KEYS.eventWatchType, 'afterglow-keeper')
    // 첫 선택지만 고른 답은 결말 선취득자 답이라 여운 과금러와 어긋난다.
    await renderApp({
      initialPath: `/event/watch-type/afterglow-keeper?a=${encodeAnswers(QUESTIONS.map(() => 0))}`,
    })

    expect(
      screen.queryByRole('region', {
        name: ko['event.watchType.revealed.title'],
      }),
    ).not.toBeInTheDocument()
    // 성향 막대는 유형 쪽으로 기운 기본값(68%)으로 선다.
    const axes = screen.getByRole('region', {
      name: ko['event.watchType.axes.title'],
    })
    expect(within(axes).getByText('음미파 68%')).toBeInTheDocument()
  })

  it('테스트를 안 한 사람이 친구가 공유한 결과로 들어오면 「친구의」로 보이고, 궁합 가림 카드(??%)가 그 친구와의 궁합을 걸고 테스트로 잇는다', async () => {
    await renderApp({ initialPath: '/event/watch-type/afterglow-keeper' })

    expect(
      screen.getByText(ko['event.watchType.result.friendIs']),
    ).toBeInTheDocument()
    const teaser = screen.getByRole('region', {
      name: ko['event.watchType.teaser.title'],
    })
    expect(within(teaser).getByText('??%')).toBeInTheDocument()
    expect(within(teaser).getByText(afterglow.name)).toBeInTheDocument()
    expect(
      within(teaser).getByRole('link', {
        name: ko['event.watchType.teaser.cta'],
      }),
    ).toHaveAttribute('href', '/event/watch-type?with=afterglow-keeper')
    expect(
      screen.queryByRole('region', {
        name: ko['event.watchType.compat.title'],
      }),
    ).not.toBeInTheDocument()
    expect(
      screen.queryByRole('button', { name: ko['event.watchType.share.copy'] }),
    ).not.toBeInTheDocument()
    expect(eventsNamed('event_result_view')[0]).toMatchObject({
      is_mine: false,
    })
  })

  it('전에 테스트를 해 본 사람이 친구가 공유한 결과로 들어오면 다시 풀지 않고 바로 실제 궁합 카드가 뜬다', async () => {
    window.localStorage.setItem(STORAGE_KEYS.eventWatchType, 'lore-researcher')
    await renderApp({ initialPath: '/event/watch-type/afterglow-keeper' })

    const compat = screen.getByRole('region', {
      name: ko['event.watchType.compat.title'],
    })
    // 설정 연구원(SATO)과 여운 과금러(SETO)는 끌리는 것만 다른 잘 맞는 짝이다.
    expect(within(compat).getByText('100%')).toBeInTheDocument()
    expect(
      screen.queryByRole('region', {
        name: ko['event.watchType.teaser.title'],
      }),
    ).not.toBeInTheDocument()
  })

  it('친구 유형을 달고 내 결과를 열면 궁합(%)과 둘이 같이 볼 애니, 같이보기 링크가 선다', async () => {
    window.localStorage.setItem(STORAGE_KEYS.eventWatchType, 'afterglow-keeper')
    await renderApp({
      initialPath: '/event/watch-type/afterglow-keeper?with=lore-researcher',
    })

    const compat = screen.getByRole('region', {
      name: ko['event.watchType.compat.title'],
    })
    expect(within(compat).getByText('100%')).toBeInTheDocument()
    expect(
      within(compat).getByRole('link', {
        name: ko['event.watchType.compat.cowatch'],
      }),
    ).toHaveAttribute('href', '/cowatch')
    expect(
      within(compat)
        .getAllByRole('link')
        .filter((link) =>
          (link.getAttribute('href') ?? '').startsWith('/anime/'),
        ),
    ).toHaveLength(3)
  })

  it('친구와 같은 유형이 나와도 궁합 카드가 같은 유형 문구와 함께 뜬다', async () => {
    window.localStorage.setItem(STORAGE_KEYS.eventWatchType, 'afterglow-keeper')
    await renderApp({
      initialPath: '/event/watch-type/afterglow-keeper?with=afterglow-keeper',
    })

    const compat = screen.getByRole('region', {
      name: ko['event.watchType.compat.title'],
    })
    expect(within(compat).getByText('93%')).toBeInTheDocument()
    expect(
      within(compat).getByText(ko['event.watchType.compat.same']),
    ).toBeInTheDocument()
  })

  it('링크 복사를 누르면 결과별 공유 주소가 복사되고 복사 알림과 공유 이벤트가 나온다', async () => {
    const user = userEvent.setup()
    window.localStorage.setItem(STORAGE_KEYS.eventWatchType, 'afterglow-keeper')
    await renderApp({ initialPath: '/event/watch-type/afterglow-keeper' })

    await user.click(
      screen.getByRole('button', { name: ko['event.watchType.share.copy'] }),
    )
    await waitFor(() =>
      expect(
        screen.getByText(ko['event.watchType.share.copied']),
      ).toBeInTheDocument(),
    )
    expect(await navigator.clipboard.readText()).toBe(
      'https://yris.moe/event/watch-type/afterglow-keeper?utm_source=share',
    )
    expect(eventsNamed('event_share')).toEqual([
      {
        event_id: 'watch_type',
        result_type: 'afterglow-keeper',
        share_method: 'copy',
      },
    ])
  })

  it('추천 애니 줄마다 작품 표지가 붙는다', async () => {
    window.localStorage.setItem(STORAGE_KEYS.eventWatchType, 'afterglow-keeper')
    await renderApp({ initialPath: '/event/watch-type/afterglow-keeper' })

    const recs = screen.getByRole('region', {
      name: ko['event.watchType.recs.title'],
    })
    // 표지는 장식(대체 글 없음)이라 역할로 잡히지 않는다 — 줄 안의 img를 직접 본다.
    const covers = [...recs.querySelectorAll('img')].map((img) =>
      img.getAttribute('src'),
    )
    expect(covers).toEqual(
      afterglow.recommendations.map((key) => ANIME[key].cover),
    )
  })

  it('내 결과의 공유 묶음 맨 위에 결과 이미지 저장 버튼이 선다', async () => {
    window.localStorage.setItem(STORAGE_KEYS.eventWatchType, 'afterglow-keeper')
    await renderApp({ initialPath: '/event/watch-type/afterglow-keeper' })

    const share = screen.getByRole('region', {
      name: ko['event.watchType.share.title'],
    })
    expect(within(share).getAllByRole('button')[0]).toHaveAccessibleName(
      ko['event.watchType.share.saveImage'],
    )
  })

  it('카카오 키가 없는 빌드(목 dev·테스트)에서는 카카오톡 공유 버튼을 그리지 않는다', async () => {
    window.localStorage.setItem(STORAGE_KEYS.eventWatchType, 'afterglow-keeper')
    await renderApp({ initialPath: '/event/watch-type/afterglow-keeper' })

    const share = screen.getByRole('region', {
      name: ko['event.watchType.share.title'],
    })
    expect(
      within(share).queryByRole('button', {
        name: ko['event.watchType.share.kakao'],
      }),
    ).not.toBeInTheDocument()
  })

  it('16유형 도감은 유형 16칸을 그 결과 화면으로 잇고, 이 브라우저에서 받은 유형에 내 유형 표시를 단다', async () => {
    window.localStorage.setItem(STORAGE_KEYS.eventWatchType, 'afterglow-keeper')
    await renderApp({ initialPath: '/event/watch-type/all' })

    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent(
      ko['event.watchType.gallery.title'],
    )
    const grid = screen.getAllByRole('list')[0]
    const links = within(grid).getAllByRole('link')
    expect(links).toHaveLength(16)
    expect(links.map((link) => link.getAttribute('href'))).toEqual(
      WATCH_TYPES.map((type) => `/event/watch-type/${type.slug}`),
    )
    const mine = links.find((link) =>
      link.textContent?.includes(ko['event.watchType.gallery.mine']),
    )
    expect(mine).toHaveAttribute('href', '/event/watch-type/afterglow-keeper')
  })

  it('시작 화면과 결과 화면에서 16유형 도감으로 갈 수 있다', async () => {
    await renderApp({ initialPath: '/event/watch-type' })
    expect(
      screen.getByRole('link', { name: ko['event.watchType.gallery.link'] }),
    ).toHaveAttribute('href', '/event/watch-type/all')
  })

  it('띠 왼쪽의 테스트 이름은 첫 화면으로 잇고, 오른쪽은 화면마다 행동 하나 — 시작 화면은 도감, 문항 중에는 비운다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/event/watch-type' })

    expect(
      screen.getByRole('link', { name: ko['event.watchType.frame.title'] }),
    ).toHaveAttribute('href', '/event/watch-type')
    expect(
      screen.getByRole('link', { name: ko['event.watchType.frame.gallery'] }),
    ).toHaveAttribute('href', '/event/watch-type/all')

    await user.click(
      screen.getByRole('button', { name: ko['event.watchType.intro.start'] }),
    )
    expect(
      screen.queryByRole('link', { name: ko['event.watchType.frame.gallery'] }),
    ).not.toBeInTheDocument()
  })

  it('테스트 안 한 사람이 친구 결과를 보면 띠 오른쪽이 「나도 해 보기」(그 친구와의 궁합)다', async () => {
    await renderApp({ initialPath: '/event/watch-type/afterglow-keeper' })

    const tryMine = screen.getAllByRole('link', {
      name: ko['event.watchType.result.tryMine'],
    })
    // 띠의 것과 맨 아래 것, 둘 다 그 친구와의 궁합으로 잇는다.
    expect(tryMine).toHaveLength(2)
    for (const link of tryMine)
      expect(link).toHaveAttribute(
        'href',
        '/event/watch-type?with=afterglow-keeper',
      )
  })

  it('도감의 띠 오른쪽은 결과가 있으면 「내 결과 보기」, 없으면 「테스트 하기」다', async () => {
    window.localStorage.setItem(STORAGE_KEYS.eventWatchType, 'afterglow-keeper')
    await renderApp({ initialPath: '/event/watch-type/all' })

    expect(
      screen.getByRole('link', { name: ko['event.watchType.frame.myResult'] }),
    ).toHaveAttribute('href', '/event/watch-type/afterglow-keeper')
    expect(
      screen.queryByRole('link', { name: ko['event.watchType.frame.start'] }),
    ).not.toBeInTheDocument()
  })

  it('화면 맨 아래 바닥줄에는 Yris 로고·설명과 「Yris 둘러보기」가 있고, 둘러보기는 사이트 메인으로 이어진다', async () => {
    const user = userEvent.setup()
    window.localStorage.setItem(STORAGE_KEYS.eventWatchType, 'afterglow-keeper')
    await renderApp({ initialPath: '/event/watch-type/afterglow-keeper' })

    const footer = screen.getByRole('contentinfo')
    expect(footer).toHaveTextContent('YRIS')
    expect(footer).toHaveTextContent(ko['event.watchType.frame.madeBy'])
    const visit = within(footer).getByRole('link', {
      name: ko['event.watchType.frame.visit'],
    })
    expect(visit).toHaveAttribute(
      'href',
      '/?utm_source=event&utm_medium=credit&utm_campaign=event_watch_type',
    )

    visit.addEventListener('click', (event) => event.preventDefault())
    await user.click(visit)
    expect(eventsNamed('event_site_click')).toEqual([
      { event_id: 'watch_type', click_from: 'credit' },
    ])
  })

  it('시작 화면에도 같은 바닥줄이 있다', async () => {
    await renderApp({ initialPath: '/event/watch-type' })

    expect(
      within(screen.getByRole('contentinfo')).getByRole('link', {
        name: ko['event.watchType.frame.visit'],
      }),
    ).toBeInTheDocument()
  })

  it('문항을 푸는 동안에는 바닥줄을 걷는다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/event/watch-type' })

    await user.click(
      screen.getByRole('button', { name: ko['event.watchType.intro.start'] }),
    )

    expect(screen.queryByRole('contentinfo')).not.toBeInTheDocument()
  })

  it('모르는 유형 주소는 찾을 수 없음 화면이다', async () => {
    await renderApp({ initialPath: '/event/watch-type/dragon' })

    expect(screen.getByRole('main')).toHaveTextContent(
      ko['error.notFound.title'],
    )
  })
})
