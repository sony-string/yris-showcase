import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { setIntersecting } from '@/test/intersection-observer'
import { renderApp } from '@/test/test-utils'
import type { Language } from '@/lib/i18n'
import { frierenStillUrl } from './-landing/frieren-episodes'
import { LANDING_NARROW_QUERY } from '@/lib/landing-layout'

/**
 * 랜딩(/landing) 가이드 챕터(01) — 스포일러 경계 데모(위키 질문 제목 · 제목 줄에 「01 가이드」 표식 · 챕터 h2)
 * → 챗봇 데모(h3 — 동작은 `-landing/landing-chat-demo.test.tsx`)가 챕터 끝이다. 따로 선 챕터 머리 띠도, 위키
 * 비교 그림도, 블록 쇼케이스도 없다.
 *
 * 데모 인물·회차는 장송의 프리렌 운영 가이드 데이터 원문이다(`-landing/guide-demo-data.ts`). 어느 회차든
 * 인물·얼굴·요약은 경계가 그 회차에 닿은 뒤에만 DOM에 들어온다.
 * 경계 데모는 1화에서 시작해 화면에 닿으면 스크롤을 잠깐 무시하고 2·3화를 저절로 연 뒤, 방문자가 띠(첫 잠긴 칸
 * 「N화도 봤어요?」)로 한 화씩 연다 — 자동 공개 일정(IntersectionObserver 스텁으로 화면 안에 들이고 가짜 시계로
 * 넘긴다)과 직접 조작 경로를 지킨다. 직접 앞으로 열면 띠가 먼저 옮기고 결과(안내 줄·관계도·요약)는 조금 뒤에
 * 바뀌므로 `waitForReveal`로 기다린다.
 */

/** 4화 이후에 처음 나오는 인물 — 이름(ko)과 공식 이미지 주소의 id 조각. */
const LATER_NAMES = ['아이젠', '플람메', '슈타르크', '아우라']
const LATER_IMAGE_IDS = ['eisen', 'flamme', 'stark', 'aura']
/** 4~7화 회차 요약 줄(ko 원문). */
const LATER_SUMMARIES = [
  '플람메의 진짜 마도서',
  '겁쟁이 제자 슈타르크',
  '슈타르크의 결의와 용의 토벌',
  '여정의 기억과 해방 축제',
]
/** 같이보기 챕터의 말 — 가이드 챕터 안에는 나오면 안 된다. */
const COWATCH_WORDS: Record<Language, RegExp> = {
  ko: /넷플릭스|같이보기|같이 보|친구/,
  en: /netflix|watch together|friend/i,
}

async function renderLanding(language: Language = 'ko') {
  await renderApp({ initialPath: '/landing', language })
  const regions = within(screen.getByRole('main')).getAllByRole('region')
  return function region(id: string): HTMLElement {
    const found = regions.find((item) => item.id === id)
    if (found === undefined) throw new Error(`${id} 영역이 없다`)
    return found
  }
}

function getGate(region: HTMLElement, name = '스포일러 경계 데모') {
  return within(region).getByRole('group', { name })
}

/** 보조 기술이 읽는 글자 — `aria-hidden` 조각(첫 등장 꼬리표·얼굴 칩 글자)을 뺀 내용. */
function spokenText(element: Element): string {
  const copy = element.cloneNode(true) as Element
  copy.querySelectorAll('[aria-hidden="true"]').forEach((node) => node.remove())
  return copy.textContent ?? ''
}

function characterItems(gate: HTMLElement, label = '지금까지 나온 인물') {
  return within(within(gate).getByRole('list', { name: label })).getAllByRole(
    'listitem',
  )
}

function characterNames(gate: HTMLElement, label = '지금까지 나온 인물') {
  return characterItems(gate, label).map(spokenText)
}

/** 「NEW」 꼬리표(장식)가 붙은 인물 이름. */
function newcomerNames(gate: HTMLElement) {
  return characterItems(gate)
    .filter((item) => item.textContent?.includes('NEW'))
    .map(spokenText)
}

/** 회차 요약의 「스포 방지」 줄 — 잠긴 회차 번호. */
function lockedEpisodes(gate: HTMLElement) {
  return [...gate.querySelectorAll('li')]
    .filter((item) => item.textContent?.endsWith('스포 방지'))
    .map((item) => item.textContent?.replace('스포 방지', ''))
}

/** 띠 아래 안내 한 줄. */
function statusLine(gate: HTMLElement) {
  return gate.querySelector('[aria-live="polite"]')?.textContent
}

function sliderValue(gate: HTMLElement) {
  return within(gate)
    .getByRole('slider', { name: '여기까지 봤어요' })
    .getAttribute('aria-valuenow')
}

function imageSources(element: HTMLElement): string[] {
  return [...element.querySelectorAll('img')].map(
    (image) => image.getAttribute('src') ?? '',
  )
}

/** `before`가 문서 순서상 `after`보다 앞에 있는가. */
function isBefore(before: Element, after: Element): boolean {
  return Boolean(
    before.compareDocumentPosition(after) & Node.DOCUMENT_POSITION_FOLLOWING,
  )
}

function expectNoLaterCharacters(element: HTMLElement) {
  for (const name of LATER_NAMES) {
    expect(element.textContent, name).not.toContain(name)
  }
  for (const source of imageSources(element)) {
    for (const id of LATER_IMAGE_IDS) {
      expect(source, id).not.toContain(`character:${id}.`)
    }
  }
}

/** 직접 앞으로 연 회차의 결과가 바뀔 때까지 기다린다 — 띠가 먼저 옮기고 0.38초 뒤 결과가 따라온다. */
async function waitForReveal() {
  await act(() => new Promise((resolve) => setTimeout(resolve, 400)))
}

/**
 * 가짜 시계를 잘게 나눠 넘긴다 — 루프는 단계마다 다음 타이머를 렌더 뒤에 새로 걸어서, 한 번에 크게
 * 넘기면 한 단계만 간다. 칸마다 `onTick`으로 그 순간 화면을 확인할 수 있다.
 */
function advance(ms: number, onTick?: () => void) {
  for (let elapsed = 0; elapsed < ms; elapsed += 100) {
    act(() => vi.advanceTimersByTime(100))
    onTick?.()
  }
}

function useFakeClock() {
  vi.useFakeTimers({
    shouldAdvanceTime: true,
    toFake: ['setTimeout', 'clearTimeout'],
  })
}

/** setup.ts 스텁은 전 쿼리 미매치(=PC) — 모바일 구성만 좁은 화면 쿼리를 맞춘다. */
function overrideMatchMedia(matcher: (query: string) => boolean) {
  window.matchMedia = (query: string): MediaQueryList =>
    ({
      matches: matcher(query),
      media: query,
      onchange: null,
      addEventListener: () => {},
      removeEventListener: () => {},
      addListener: () => {},
      removeListener: () => {},
      dispatchEvent: () => false,
    }) as MediaQueryList
}

function asNarrowScreen() {
  overrideMatchMedia((query) => query === LANDING_NARROW_QUERY)
}

afterEach(() => {
  vi.useRealTimers()
  vi.restoreAllMocks()
  overrideMatchMedia(() => false)
})

describe('랜딩 가이드 챕터 — 한 덩어리', () => {
  it('가이드 챕터에는 따로 선 머리 띠가 없다 — 첫 섹션(경계 데모) 제목 줄에 「01 가이드」 표식이 붙고, 「본 화까지만 보여요」가 챕터 h2다', async () => {
    const region = await renderLanding()
    const guide = region('guide')
    const title = within(guide).getByRole('heading', { level: 2 })

    expect(region('guide-try').contains(title)).toBe(true)
    expect(title).toHaveTextContent('본 화까지만 보여요')
    expect(within(guide).getAllByRole('heading')[0]).toBe(title)
    // 표식은 제목 바로 위, 같은 머리 묶음에 붙는다(챕터의 첫 글자가 곧 표식과 제목이다).
    expect(title.previousElementSibling?.textContent?.replace(/\s/g, '')).toBe(
      '01가이드',
    )
    expect(guide.textContent?.replace(/\s/g, '')).toMatch(
      /^01가이드본화까지만보여요/,
    )
    expect(guide).toHaveAccessibleName(/^가이드 본 화까지만 보여요$/)
    // 옛 챕터 머리의 정의 문단·이용 조건 칩은 없다(표지 문이 말한다).
    expect(
      within(guide).queryByRole('list', { name: '가이드 이용 조건' }),
    ).not.toBeInTheDocument()
    expect(guide.textContent).not.toContain('정리해 주는 애니 가이드')
  })

  it.each(['데스크톱', '모바일'] as const)(
    '케이스 1 — 챕터는 경계 데모(#guide-try) → 챗봇 데모(#guide-ai, h3 제목) 순서이고 챗봇 데모가 챕터 끝이다 (%s)',
    async (layout) => {
      if (layout === '모바일') asNarrowScreen()
      const region = await renderLanding()
      const guide = region('guide')
      const tryPart = region('guide-try')
      const chatPart = region('guide-ai')

      expect(guide.firstElementChild).toBe(tryPart)
      expect(guide.lastElementChild).toBe(chatPart)
      expect(isBefore(tryPart, chatPart)).toBe(true)
      expect(within(guide).queryByRole('link')).not.toBeInTheDocument()
      expect(
        within(guide)
          .getAllByRole('heading', { level: 3 })
          .map((heading) => heading.id),
      ).toStrictEqual(['guide-ai-title'])
      expect(
        within(chatPart).getByRole('heading', { level: 3 }),
      ).toHaveTextContent(
        '「쟤 누구였더라?」 물어보면 내가 본 화까지만 답변해요',
      )
    },
  )

  it('따로 선 위키 비교(꽃밭 장면·먹줄 위키 문서)도, 블록 쇼케이스도, FAQ 섹션도 없다', async () => {
    const region = await renderLanding()
    const guide = region('guide')

    for (const id of ['guide-contrast', 'guide-blocks']) {
      expect(guide.querySelector(`#${id}`), id).toBeNull()
    }
    expect(
      within(guide).queryByRole('heading', { name: '위키' }),
    ).not.toBeInTheDocument()
    expect(guide.textContent).not.toMatch(/\d+화 내용/)
    expect(guide.textContent).not.toContain('필요한 블록만')
    expect(
      within(guide).queryByRole('list', { name: '블록 종류' }),
    ).not.toBeInTheDocument()
    expect(guide.textContent).not.toMatch(/자주 묻는 질문/)
    expect(guide.textContent).not.toContain('어디까지 봤더라')
  })

  it.each(['ko', 'en'] as const)(
    '가이드 챕터 안에는 같이보기 이야기(넷플릭스·같이보기)가 없다 (%s)',
    async (language) => {
      const region = await renderLanding(language)

      expect(region('guide').textContent).not.toMatch(COWATCH_WORDS[language])
    },
  )

  it('리드 없이 제목 한 줄과 데모만 둔다 — 위키 비교나 「스크롤하면」 안내 문장이 없다', async () => {
    const region = await renderLanding()

    expect(region('guide-try').textContent).not.toMatch(/위키는|스크롤하면/)
  })

  it('영어 화면은 같은 제목을 영어로 쓴다', async () => {
    const region = await renderLanding('en')

    expect(
      within(region('guide')).getByRole('heading', { level: 2 }),
    ).toHaveTextContent("Only what you've watched")
    expect(region('guide-try').textContent).not.toMatch(/Scroll/)
  })
})

describe('랜딩 가이드 챕터 — 스포일러 경계 데모', () => {
  it('처음에는 1화에 나온 인물 넷만 보이고, 뒤 회차 인물의 이름·얼굴은 가이드 챕터 어디에도 없다', async () => {
    const region = await renderLanding()

    expect(characterNames(getGate(region('guide-try')))).toEqual([
      '프리렌',
      '힘멜',
      '하이터',
      '페른',
    ])
    expect(region('guide').textContent).not.toContain('크발')
    for (const summary of LATER_SUMMARIES) {
      expect(region('guide').textContent).not.toContain(summary)
    }
    expectNoLaterCharacters(region('guide'))
  })

  it('데모가 화면에 닿으면 스크롤을 잠깐 무시하고 2화·3화를 차례로 저절로 연 뒤 3화에 서서 풀고, 그 뒤로는 시간이 흘러도 넘어가지 않는다', async () => {
    const region = await renderLanding()
    const gate = getGate(region('guide-try'))
    useFakeClock()
    const wheel = () => {
      const event = new WheelEvent('wheel', { cancelable: true })
      window.dispatchEvent(event)
      return event.defaultPrevented
    }

    expect(sliderValue(gate)).toBe('1')
    act(() => setIntersecting(true))
    expect(wheel()).toBe(true)
    advance(600)
    expect(sliderValue(gate)).toBe('2')
    advance(800)
    expect(sliderValue(gate)).toBe('3')
    expect(gate.textContent).toContain('3화 열림')
    expect(wheel()).toBe(true)
    advance(500)

    expect(wheel()).toBe(false)
    expect(document.documentElement.style.overflow).toBe('')
    advance(20_000)
    expect(sliderValue(gate)).toBe('3')
    expectNoLaterCharacters(region('guide'))
  })

  it('그늘과 버튼이 보이는 상태에서 회차 띠 데모가 스크롤을 잠그고 회차를 저절로 여는 동안 둘 다 사라졌다가 잠금이 풀리면 다시 보인다', async () => {
    asNarrowScreen()
    // jsdom은 레이아웃이 없어 문서 높이가 0이다 — 아래에 더 볼 내용이 남은 페이지로 둔다.
    vi.spyOn(document.documentElement, 'scrollHeight', 'get').mockReturnValue(
      5000,
    )
    await renderApp({ initialPath: '/landing' })
    const gate = screen.getByRole('group', { name: '스포일러 경계 데모' })
    const button = screen.getByRole('button', { name: '아래로 더 보기' })
    const shade = button.previousElementSibling
    useFakeClock()

    expect(button).not.toHaveAttribute('inert')
    expect(button).not.toHaveClass('opacity-0')
    expect(shade).not.toHaveClass('opacity-0')
    act(() => setIntersecting(true))
    expect(button).toHaveAttribute('inert')
    expect(button).toHaveClass('opacity-0')
    expect(shade).toHaveClass('opacity-0')
    advance(1900)

    expect(sliderValue(gate)).toBe('3')
    expect(button).not.toHaveAttribute('inert')
    expect(button).not.toHaveClass('opacity-0')
    expect(shade).not.toHaveClass('opacity-0')
  })

  it('저절로 여는 동안 손을 뗀 뒤 이어지는 관성 스크롤도 끊기게 페이지 스크롤 영역을 닫고, 풀리면 되돌린다', async () => {
    const region = await renderLanding()
    const gate = getGate(region('guide-try'))
    const root = document.documentElement
    useFakeClock()

    expect(root.style.overflow).toBe('')
    act(() => setIntersecting(true))
    expect(root.style.overflow).toBe('hidden')
    expect(root.style.scrollbarGutter).toBe('stable')
    advance(1900)

    expect(sliderValue(gate)).toBe('3')
    expect(root.style.overflow).toBe('')
    expect(root.style.scrollbarGutter).toBe('')
  })

  it('저절로 여는 동안 띠 칸을 눌러도 옮겨지지 않는다', async () => {
    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
    const region = await renderLanding()
    const gate = getGate(region('guide-try'))
    useFakeClock()

    act(() => setIntersecting(true))
    await user.click(
      within(gate).getByRole('button', { name: '6화까지 봤어요' }),
    )

    expect(sliderValue(gate)).not.toBe('6')
  })

  it('움직임 줄이기면 멈추지도 저절로 열지도 않고 처음부터 3화에 선다', async () => {
    overrideMatchMedia((query) => query === '(prefers-reduced-motion: reduce)')
    const region = await renderLanding()
    const gate = getGate(region('guide-try'))

    expect(sliderValue(gate)).toBe('3')
    act(() => setIntersecting(true))
    const event = new WheelEvent('wheel', { cancelable: true })
    window.dispatchEvent(event)
    expect(event.defaultPrevented).toBe(false)
    expect(
      within(gate).getByRole('button', { name: '4화까지 봤어요' }),
    ).toHaveTextContent('4화부터는 직접 눌러 보세요')
  })

  it('앞으로 건너뛰면 그 사이 처음 나온 인물 모두에 「NEW」가 붙는다 — 1→3화는 크발, 3→7화는 아이젠·플람메·슈타르크·아우라, 7→6화로 되돌리면 6화에 처음 나온 인물이 없어 꼬리표도 없다', async () => {
    const user = userEvent.setup()
    const region = await renderLanding()
    const gate = getGate(region('guide-try'))

    expect(newcomerNames(gate)).toEqual([])

    await user.click(
      within(gate).getByRole('button', { name: '3화까지 봤어요' }),
    )
    await waitForReveal()
    expect(newcomerNames(gate)).toEqual(['크발'])

    await user.click(
      within(gate).getByRole('button', { name: '7화까지 봤어요' }),
    )
    await waitForReveal()
    expect(characterNames(gate)).toHaveLength(9)
    expect(newcomerNames(gate)).toEqual(LATER_NAMES)

    await user.click(
      within(gate).getByRole('button', { name: '6화까지 봤어요' }),
    )
    expect(newcomerNames(gate)).toEqual([])
    expect(characterNames(gate)).not.toContain('아우라')
  })

  it('한 번에 여럿이 들어오면 새 인물은 목록 순서대로 조금씩 늦게 떠오르고, 이미 있던 인물은 늦추지 않는다', async () => {
    const user = userEvent.setup()
    const region = await renderLanding()
    const gate = getGate(region('guide-try'))

    await user.click(
      within(gate).getByRole('button', { name: '3화까지 봤어요' }),
    )
    await user.click(
      within(gate).getByRole('button', { name: '7화까지 봤어요' }),
    )

    const delays = characterItems(gate).map((item) =>
      Number.parseInt(item.style.animationDelay || '0', 10),
    )
    // 프리렌·힘멜·하이터·페른·크발은 이미 있던 인물이다.
    expect(delays.slice(0, 5)).toEqual([0, 0, 0, 0, 0])
    const arrivals = delays.slice(5)
    for (let index = 1; index < arrivals.length; index += 1) {
      expect(arrivals[index]).toBeGreaterThan(arrivals[index - 1] ?? 0)
    }
  })

  it('띠를 직접 5화로 옮기면 4·5화 인물이 공식 얼굴과 함께 나타나고, 「이전 화」를 누르면 5화 인물이 다시 숨는다', async () => {
    const user = userEvent.setup()
    const region = await renderLanding()
    const gate = getGate(region('guide-try'))

    await user.click(
      within(gate).getByRole('button', { name: '5화까지 봤어요' }),
    )
    await waitForReveal()

    expect(sliderValue(gate)).toBe('5')
    expect(characterNames(gate)).toEqual([
      '프리렌',
      '힘멜',
      '하이터',
      '페른',
      '크발',
      '아이젠',
      '플람메',
      '슈타르크',
    ])
    const sources = imageSources(gate)
    expect(sources.some((src) => src.includes('character:stark.'))).toBe(true)
    expect(sources.some((src) => src.includes('character:aura.'))).toBe(false)

    await user.click(within(gate).getByRole('button', { name: '이전 화' }))

    expect(sliderValue(gate)).toBe('4')
    expect(characterNames(gate)).not.toContain('슈타르크')
    expect(statusLine(gate)).toBe('5화부터 숨김')
  })

  it('키보드로 손잡이를 옮겨도 4화 뒤가 열린다', async () => {
    const user = userEvent.setup()
    const region = await renderLanding()
    const gate = getGate(region('guide-try'))

    within(gate).getByRole('slider', { name: '여기까지 봤어요' }).focus()
    await user.keyboard('{ArrowRight}{ArrowRight}{ArrowRight}')
    await waitForReveal()

    expect(sliderValue(gate)).toBe('4')
    expect(characterNames(gate)).toContain('아이젠')
    expect(lockedEpisodes(gate)).toEqual(['5화', '6화', '7화'])
  })

  it('3화까지 봤으면 3화 요약은 보이고 4~7화는 「스포 방지」 줄만 보인다', async () => {
    const user = userEvent.setup()
    const region = await renderLanding()
    const gate = getGate(region('guide-try'))

    await user.click(
      within(gate).getByRole('button', { name: '3화까지 봤어요' }),
    )
    await waitForReveal()

    expect(within(gate).getByText('부패의 현로 크발 토벌')).toBeInTheDocument()
    expect(lockedEpisodes(gate)).toEqual(['4화', '5화', '6화', '7화'])
    expect(gate.textContent).not.toContain('플람메의 진짜 마도서')
    expect(imageSources(gate)).toContain(frierenStillUrl(3))
  })

  it('영어로 보면 인물 이름이 운영 가이드의 영어 표기로 나온다', async () => {
    const user = userEvent.setup()
    const region = await renderLanding('en')
    const gate = getGate(region('guide-try'), 'Spoiler boundary demo')

    await user.click(
      within(gate).getByRole('button', { name: 'Watched up to episode 6' }),
    )
    await waitForReveal()

    expect(characterNames(gate, 'Characters so far')).toEqual([
      'Frieren',
      'Himmel',
      'Heiter',
      'Fern',
      'Qual',
      'Eisen',
      'Flamme',
      'Stark',
    ])
  })

  it('작품 목록 응답이 실패해도 데모는 작품 이름과 함께 그대로 돈다', async () => {
    server.use(
      http.get('*/v1/anime', () => new HttpResponse(null, { status: 500 })),
    )
    const user = userEvent.setup()
    const region = await renderLanding()
    const gate = getGate(region('guide-try'))

    // 작품 이름표는 섹션 머리의 제목 줄 오른쪽에 붙는다(번역 이름으로 선다).
    expect(
      within(region('guide-try')).getByText('장송의 프리렌'),
    ).toBeInTheDocument()
    await user.click(
      within(gate).getByRole('button', { name: '4화까지 봤어요' }),
    )
    await waitForReveal()
    expect(lockedEpisodes(gate)).toEqual(['5화', '6화', '7화'])
  })

  it('첫 잠긴 칸 「N화도 봤어요?」를 누르면 한 화씩 열리고 안내 한 줄이 새로 나온 인물을 말한다 — 「이전 화」로 되돌리면 「N화부터 숨김」', async () => {
    const user = userEvent.setup()
    const region = await renderLanding()
    const gate = getGate(region('guide-try'))

    expect(statusLine(gate)).toBe('1화까지만 보여요')
    expect(
      within(gate).queryByRole('button', { name: '이전 화' }),
    ).not.toBeInTheDocument()

    expect(gate).toHaveTextContent('2화도 봤어요?')
    await user.click(
      within(gate).getByRole('button', { name: '2화까지 봤어요' }),
    )
    await waitForReveal()
    expect(sliderValue(gate)).toBe('2')
    expect(statusLine(gate)).toBe('2화 열림')

    await user.click(
      within(gate).getByRole('button', { name: '3화까지 봤어요' }),
    )
    await waitForReveal()
    expect(statusLine(gate)).toBe('3화 열림: 크발 등장')
    expect(characterNames(gate)).toContain('크발')

    await user.click(within(gate).getByRole('button', { name: '이전 화' }))
    expect(sliderValue(gate)).toBe('2')
    expect(statusLine(gate)).toBe('3화부터 숨김')
    expect(characterNames(gate)).not.toContain('크발')
  })

  it('아직 안 나온 인물 자리는 이름·얼굴 없이 「N화부터」 자물쇠 실루엣으로만 보이고, 인물 목록에는 세지 않는다', async () => {
    const region = await renderLanding()
    const gate = getGate(region('guide-try'))

    for (const label of ['3화부터', '4화부터', '5화부터', '7화부터']) {
      expect(gate.textContent, label).toContain(label)
    }
    expect(characterNames(gate)).toHaveLength(4)
    expectNoLaterCharacters(region('guide'))
  })

  it('첫 잠긴 칸은 「N화도 봤어요?」 단추이고, 그 회차에 처음 나오는 인물이 있으면 「눌러서 열기 · 새 인물 N명」, 없으면 「눌러서 열기」라고 쓴다', async () => {
    const user = userEvent.setup()
    const region = await renderLanding()
    const gate = getGate(region('guide-try'))
    const button = (n: number) =>
      within(gate).getByRole('button', { name: `${n}화까지 봤어요` })

    expect(button(2)).toHaveTextContent('2화도 봤어요?눌러서 열기')
    expect(button(2)).toHaveAttribute('tabindex', '0')
    expect(button(3)).toHaveAttribute('tabindex', '-1')

    await user.click(button(3))

    expect(button(4)).toHaveTextContent(
      '4화도 봤어요?눌러서 열기 · 새 인물 2명',
    )
  })

  it('저절로 3화까지 연 뒤 4화 칸 단추 위에 「4화부터는 직접 눌러 보세요」 말풍선이 붙고, 회차를 한 번 옮기면 사라진다', async () => {
    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
    const region = await renderLanding()
    const gate = getGate(region('guide-try'))
    useFakeClock()

    expect(gate.textContent).not.toContain('직접 눌러 보세요')
    act(() => setIntersecting(true))
    advance(3000)
    expect(
      within(gate).getByRole('button', { name: '4화까지 봤어요' }),
    ).toHaveTextContent('4화부터는 직접 눌러 보세요')

    await user.click(
      within(gate).getByRole('button', { name: '4화까지 봤어요' }),
    )

    expect(gate.textContent).not.toContain('직접 눌러 보세요')
  })

  it('마지막 7화까지 열면 「N화도 봤어요?」 칸이 없다', async () => {
    const user = userEvent.setup()
    const region = await renderLanding()
    const gate = getGate(region('guide-try'))

    await user.click(
      within(gate).getByRole('button', { name: '7화까지 봤어요' }),
    )
    await waitForReveal()

    expect(gate.textContent).not.toMatch(/화도 봤어요\?/)
    expect(lockedEpisodes(gate)).toEqual([])
  })
})

describe('랜딩 가이드 챕터 — 표지 가이드 그림에서 내려오기', () => {
  /** 표지 가이드 문 그림의 회차 칸 단추. */
  function heroFrame(name: string) {
    const hero = document.getElementById('hero')
    if (hero === null) throw new Error('표지가 없다')
    const door = within(hero).getByRole('article', { name: '가이드' })
    return within(door).getByRole('button', { name })
  }

  function wheel() {
    const event = new WheelEvent('wheel', { cancelable: true })
    window.dispatchEvent(event)
    return event.defaultPrevented
  }

  /** 데이터 영역에 들어간 그 이름의 이벤트 매개변수 — 들어간 순서대로. */
  function eventsNamed(name: string): unknown[] {
    return (window.dataLayer ?? []).flatMap((entry) =>
      typeof entry === 'object' &&
      entry !== null &&
      'event' in entry &&
      entry.event === name &&
      'event_params' in entry
        ? [entry.event_params]
        : [],
    )
  }

  it('표지 그림의 2화 칸을 누르면 데모가 1화에서 시작해 2화까지 저절로 열고 선다 — 데모에 닿아도 3화로 더 가지 않는다', async () => {
    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
    const region = await renderLanding()
    const gate = getGate(region('guide-try'))
    useFakeClock()

    await user.click(heroFrame('2화까지 본 가이드 보기'))
    expect(sliderValue(gate)).toBe('1')
    act(() => setIntersecting(true))
    advance(900)
    expect(sliderValue(gate)).toBe('2')
    expect(gate.textContent).toContain('2화 열림')
    advance(20_000)

    expect(sliderValue(gate)).toBe('2')
    expect(characterNames(gate)).not.toContain('크발')
  })

  it('저절로 연 뒤 3화에 서 있어도 표지 그림의 1화 칸을 누르면 1화로 되돌아가 그대로 선다', async () => {
    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
    const region = await renderLanding()
    const gate = getGate(region('guide-try'))
    useFakeClock()
    act(() => setIntersecting(true))
    advance(3000)
    expect(sliderValue(gate)).toBe('3')

    await user.click(heroFrame('1화까지 본 가이드 보기'))
    advance(3000)

    expect(sliderValue(gate)).toBe('1')
    expect(statusLine(gate)).toContain('1화까지만 보여요')
    expect(characterNames(gate)).not.toContain('크발')
  })

  it('표지 그림의 3화 칸을 누르면 1화로 되돌려 놓고, 스크롤을 잠깐 무시하며 처음 닿을 때보다 빠르게 2화·3화를 차례로 연 뒤 푼다', async () => {
    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
    const region = await renderLanding()
    const gate = getGate(region('guide-try'))
    useFakeClock()
    act(() => setIntersecting(true))
    advance(3000)

    await user.click(heroFrame('3화까지 본 가이드 보기'))
    expect(sliderValue(gate)).toBe('1')
    advance(100)
    expect(wheel()).toBe(true)
    advance(300)
    expect(sliderValue(gate)).toBe('2')
    advance(700)
    expect(sliderValue(gate)).toBe('3')
    expect(newcomerNames(gate)).toEqual(['크발'])
    advance(600)

    expect(wheel()).toBe(false)
  })

  it('잠긴 4화 칸을 누르면 저절로 보여 줘도 되는 3화까지만 열고, 4화는 「4화도 봤어요?」 단추와 말풍선이 맡는다', async () => {
    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
    const region = await renderLanding()
    const gate = getGate(region('guide-try'))
    useFakeClock()
    act(() => setIntersecting(true))
    advance(3000)
    // 직접 한 번 옮겨 말풍선을 걷어 둔다.
    await user.click(within(gate).getByRole('button', { name: '이전 화' }))
    expect(
      within(gate).getByRole('button', { name: '3화까지 봤어요' }),
    ).not.toHaveTextContent('직접 눌러 보세요')

    await user.click(heroFrame('4화는 가이드에서 직접 열기'))
    advance(5000)

    expect(sliderValue(gate)).toBe('3')
    expect(
      within(gate).getByRole('button', { name: '4화까지 봤어요' }),
    ).toHaveTextContent('4화부터는 직접 눌러 보세요')
    expectNoLaterCharacters(region('guide'))
  })

  it('내려가서 여는 동안 띠 칸을 눌러도 옮겨지지 않고, 다 연 뒤에는 원래대로 띠로 연다', async () => {
    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
    const region = await renderLanding()
    const gate = getGate(region('guide-try'))
    useFakeClock()

    await user.click(heroFrame('3화까지 본 가이드 보기'))
    await user.click(
      within(gate).getByRole('button', { name: '6화까지 봤어요' }),
    )
    expect(sliderValue(gate)).not.toBe('6')
    advance(3000)
    expect(sliderValue(gate)).toBe('3')

    await user.click(
      within(gate).getByRole('button', { name: '4화까지 봤어요' }),
    )
    expect(sliderValue(gate)).toBe('4')
  })

  it('칸을 누를 때마다 landing_cta_click(hero_guide_episode)을 보내고, 저절로 연 회차는 auto로 센다', async () => {
    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
    await renderLanding()
    useFakeClock()
    const before = eventsNamed('landing_cta_click').length

    await user.click(heroFrame('2화까지 본 가이드 보기'))
    advance(2000)
    await user.click(heroFrame('1화까지 본 가이드 보기'))

    expect(eventsNamed('landing_cta_click').slice(before)).toEqual([
      { cta_id: 'hero_guide_episode', layout: 'pc' },
      { cta_id: 'hero_guide_episode', layout: 'pc' },
    ])
    expect(eventsNamed('landing_demo_step')).toContainEqual({
      episode: 2,
      select_method: 'auto',
      anime_id: 6,
      layout: 'pc',
    })
  })

  it('움직임 줄이기면 표지 그림 칸을 눌렀을 때 차례로 열지 않고 그 회차에 바로 선다', async () => {
    const user = userEvent.setup()
    overrideMatchMedia((query) => query === '(prefers-reduced-motion: reduce)')
    const region = await renderLanding()
    const gate = getGate(region('guide-try'))
    expect(sliderValue(gate)).toBe('3')

    await user.click(heroFrame('2화까지 본 가이드 보기'))

    expect(sliderValue(gate)).toBe('2')
    expect(wheel()).toBe(false)
  })
})
