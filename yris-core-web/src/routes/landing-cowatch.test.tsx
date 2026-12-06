import { describe, expect, it } from 'vitest'
import { act, screen, within } from '@testing-library/react'
import { setIntersecting } from '@/test/intersection-observer'
import { renderApp } from '@/test/test-utils'
import {
  AUTO_REVEAL_EPISODE,
  FRIEREN_EPISODES,
  FRIEREN_SCENES,
} from './-landing/frieren-episodes'

/**
 * 랜딩(/landing) 같이보기 챕터(02) — `#cowatch` 한 덩어리다(챕터 전체가 어두운 면).
 * 플레이어+패널(`#cowatch-panel` · 제목 줄에 「02 같이보기」 표식 · 챕터 h2) → 로비 CTA 줄 → 고지 한 문단.
 * 재생 맞추기(방장 기준 · 「동기화」 · 멈춤·다음 화)는 따로 데모 없이 리드 두 문장이 말한다(R10 K2). 시작 단계·로비
 * 목업·FAQ는 없다. 문구는 「넷플릭스」 대신 「OTT」이고, 「넷플릭스」는 챕터 머리 아래 각주 한 줄에만 나온다.
 *
 * 데모는 화면 안에서만 돈다 — IntersectionObserver 스텁으로 화면 안에 들인다. 자동 진행은 실제 시계로
 * 첫 장면 하나만 기다린다.
 */

/** 가이드 챕터의 말 — 같이보기 챕터에는 나오면 안 된다. */
const GUIDE_WORDS = /스포일러|\d+화까지|본 회차|봤어요/

async function renderCowatchChapter() {
  await renderApp({ initialPath: '/landing' })
  const chapter = within(screen.getByRole('main'))
    .getAllByRole('region')
    .find((region) => region.id === 'cowatch')
  if (chapter === undefined) throw new Error('같이보기 챕터 영역이 없다')
  const part = (id: string) => {
    const element = chapter.querySelector(`#${id}`)
    if (!(element instanceof HTMLElement)) throw new Error(`${id}가 없다`)
    return within(element)
  }
  return {
    chapterRoot: chapter,
    chapter: within(chapter),
    player: part('cowatch-panel'),
  }
}

function enterViewport() {
  act(() => setIntersecting(true))
}

function stillPathsAfterAutoReveal(): string[] {
  return FRIEREN_EPISODES.filter(
    (item) => item.episode > AUTO_REVEAL_EPISODE && item.stillPath !== null,
  ).map((item) => item.stillPath ?? '')
}

describe('랜딩 같이보기 챕터', () => {
  it('챕터에는 따로 선 머리 띠가 없다 — 첫 섹션(플레이어) 제목 줄에 「02 같이보기」 표식이 붙고, 그 제목이 챕터 h2다', async () => {
    const { chapterRoot, chapter, player } = await renderCowatchChapter()

    expect(chapterRoot.textContent?.replace(/\s/g, '')).toMatch(
      /^02같이보기OTT\*화면옆에채팅패널이붙어요/,
    )
    const [first] = chapter.getAllByRole('heading')
    expect(first?.tagName).toBe('H2')
    expect(player.getByRole('heading', { level: 2 })).toBe(first)
    expect(first?.previousElementSibling?.textContent?.replace(/\s/g, '')).toBe(
      '02같이보기',
    )
    expect(chapterRoot).toHaveAccessibleName(
      '같이보기 OTT* 화면 옆에 채팅 패널이 붙어요',
    )
    // 머리 바로 아래가 플레이어 그림이고, 옛 챕터 머리의 이용 조건 칩은 없다.
    expect(
      player.getByRole('figure', { name: /같이보기 화면 예시/ }),
    ).toBeInTheDocument()
    expect(
      chapter.queryByRole('list', { name: '같이보기 이용 조건' }),
    ).not.toBeInTheDocument()
    expect(player.getByText(/^PC 크롬에서 방에 들어가면/)).toBeInTheDocument()
  })

  it('플레이어 데모가 화면에 들어오면 같이보기 패널이 열리고, 프리렌 방과 최근 대화부터 채팅이 차례로 보인다', async () => {
    const { player } = await renderCowatchChapter()

    // 화면 밖에서는 패널이 닫혀 있어 보조 기술에도 없다.
    expect(
      player.queryByRole('group', { name: '같이보기 패널' }),
    ).not.toBeInTheDocument()

    enterViewport()

    const panel = within(
      await player.findByRole('group', { name: '같이보기 패널' }),
    )
    expect(panel.getByText('프리렌 1~3화 같이 봐요')).toBeInTheDocument()
    const chat = within(panel.getByRole('list', { name: '채팅 메시지' }))
    expect(chat.getByText('오늘 세 편 달려요')).toBeInTheDocument()
    expect(chat.queryByText('오프닝 미쳤다')).not.toBeInTheDocument()
    expect(
      await chat.findByText('오프닝 미쳤다', {}, { timeout: 3000 }),
    ).toBeInTheDocument()
  })

  it('플레이어는 프리렌 2화 장면이고, 구석에 「예시 화면」 표식이 있다', async () => {
    const { player } = await renderCowatchChapter()
    enterViewport()

    const figure = player.getByRole('figure', { name: /같이보기 화면 예시/ })
    expect(within(figure).getByText('예시 화면')).toBeInTheDocument()
    expect(within(figure).getByText('장송의 프리렌 · 2화')).toBeInTheDocument()
    const sources = [...figure.querySelectorAll('img')].map((image) =>
      image.getAttribute('src'),
    )
    expect(
      sources.some((src) => src?.endsWith(FRIEREN_SCENES.playerStill)),
    ).toBe(true)
  })

  it('따로 선 싱크 데모·시작 단계·로비 목업 없이, 플레이어 리드 두 문장이 방장 재생 위치에 맞춤·3초 넘게 벌어지면 「동기화」·방장이 멈추거나 다음 화로 넘기면 모두 따라감(다음 화는 0:00부터)을 말한다', async () => {
    const { chapterRoot, player } = await renderCowatchChapter()

    for (const id of ['cowatch-sync', 'cowatch-start']) {
      expect(chapterRoot.querySelector(`#${id}`), id).toBeNull()
    }
    // 데모는 플레이어 하나뿐이다 — 그림도, 「멈추기」도 하나다.
    expect(within(chapterRoot).getAllByRole('figure')).toHaveLength(1)
    expect(
      within(chapterRoot).getAllByRole('button', { name: '멈추기' }),
    ).toHaveLength(1)
    expect(
      within(chapterRoot).queryByText('가이드 있음'),
    ).not.toBeInTheDocument()

    const lead = player.getByText(/^PC 크롬에서 방에 들어가면/)
    expect(lead.textContent?.match(/[.?!](?=\s|$)/g)).toHaveLength(2)
    expect(lead).toHaveTextContent('방장의 재생 위치에 맞춰 봐요')
    expect(lead).toHaveTextContent('3초 넘게 벌어지면 「동기화」로 돌아오고')
    expect(lead).toHaveTextContent(
      '방장이 멈추거나 다음 화로 넘기면 모두 따라가요',
    )
    expect(lead).toHaveTextContent('다음 화는 0:00부터')
  })

  it('같이보기 챕터는 4화 이후 스틸을 불러오지 않는다 — 플레이어는 2화 장면만 쓴다', async () => {
    const { chapterRoot } = await renderCowatchChapter()
    enterViewport()

    const sources = [...chapterRoot.querySelectorAll('img')].map(
      (image) => image.getAttribute('src') ?? '',
    )
    const lockedStills = stillPathsAfterAutoReveal()
    expect(
      sources.filter((src) => lockedStills.some((path) => src.endsWith(path))),
    ).toEqual([])
  })

  it('같이보기 챕터에는 가이드 말(스포일러·N화까지·본 회차)이 없고, 넷플릭스 로고 이미지도 없다', async () => {
    const { chapterRoot } = await renderCowatchChapter()
    enterViewport()

    expect(chapterRoot.textContent).not.toMatch(GUIDE_WORDS)
    const sources = [...chapterRoot.querySelectorAll('img')].map(
      (image) => `${image.getAttribute('src')} ${image.getAttribute('alt')}`,
    )
    expect(
      sources.filter((source) => /netflix|넷플릭스/i.test(source)),
    ).toEqual([])
  })

  it('같이보기 챕터는 「넷플릭스」 대신 「OTT」라고 쓰고, 챕터 머리 리드 바로 아래 작은 각주 「* 넷플릭스·TVING·쿠팡플레이를 지원해요.」 한 줄에만 넷플릭스가 나온다', async () => {
    const { chapterRoot, player } = await renderCowatchChapter()
    enterViewport()

    const footnote = player.getByText('* 넷플릭스·TVING·쿠팡플레이를 지원해요.')
    expect(footnote.tagName).toBe('P')
    // 리드 바로 아래 — 머리 묶음 다음 형제다.
    expect(footnote.previousElementSibling).toHaveTextContent(
      /PC 크롬에서 방에 들어가면 패널이 열리고/,
    )
    const text = chapterRoot.textContent ?? ''
    expect(text.match(/넷플릭스/g)).toHaveLength(1)
    expect(text).toContain('OTT')
  })

  it('같이보기 챕터에는 FAQ가 없다', async () => {
    const { chapter } = await renderCowatchChapter()

    expect(
      chapter.queryByRole('group', { name: /자주 묻는 질문/ }),
    ).not.toBeInTheDocument()
    expect(chapter.queryByText(/자주 묻는 질문/)).not.toBeInTheDocument()
  })

  it('영어 화면은 OTT 대신 streaming이라고 쓰고, Netflix는 각주 「* Works with Netflix, TVING, and Coupang Play.」에만 나온다', async () => {
    await renderApp({ initialPath: '/landing', language: 'en' })
    const chapter = within(screen.getByRole('main'))
      .getAllByRole('region')
      .find((region) => region.id === 'cowatch')

    expect(chapter).toHaveTextContent(
      'A chat panel docks beside your streaming player*',
    )
    expect(
      within(chapter as HTMLElement).getByText(
        '* Works with Netflix, TVING, and Coupang Play.',
      ),
    ).toBeInTheDocument()
    // 확장 프로그램 고지는 페이지 맨 끝 고지 모음(마무리)에 있어 챕터에는 각주 한 번뿐이다.
    expect(chapter?.textContent?.match(/Netflix/g)).toHaveLength(1)
    expect(chapter?.textContent).not.toContain('OTT')
  })

  it('같이보기 CTA 「같이 볼 방 찾기」는 같이보기 로비(/cowatch)로 가고, 같은 줄 안내는 「열린 방에 들어가거나 직접 방을 만들어요.」다', async () => {
    const { chapter } = await renderCowatchChapter()

    const links = chapter
      .getAllByRole('link')
      .filter((link) => link.getAttribute('href') === '/cowatch')
    expect(links).toHaveLength(1)
    expect(links[0]).toHaveTextContent('같이 볼 방 찾기')
    expect(links[0]?.parentElement).toContainElement(
      chapter.getByText('열린 방에 들어가거나 직접 방을 만들어요.'),
    )
  })
})
