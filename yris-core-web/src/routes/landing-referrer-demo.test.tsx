import { afterEach, describe, expect, it } from 'vitest'
import { screen, within } from '@testing-library/react'
import { renderApp } from '@/test/test-utils'
import type { Language } from '@/lib/i18n'

/**
 * 랜딩 가이드 데모 작품 고르기 — 디시 엣지러너·주술회전·체인소맨 갤러리에서 온 사람에게는 가이드 데모(표지
 * 가이드 그림 · 경계 데모)를 그 작품으로 보이고 챗봇 데모 작품 캐러셀의 첫 카드로 둔다. 나머지는 프리렌이다.
 * 같이보기 쪽은 늘 프리렌이다. 리퍼러 해석 자체는 `-landing/pick-landing-demo.test.ts`가 순수 함수로 지킨다.
 */

const CHAINSAW_GALLERY =
  'https://gall.dcinside.com/mgallery/board/view/?id=chainsaw&no=1'

function givenReferrer(referrer: string) {
  Object.defineProperty(document, 'referrer', {
    value: referrer,
    configurable: true,
  })
}

afterEach(() => {
  givenReferrer('')
  window.sessionStorage.clear()
})

async function renderLanding(path = '/landing', language: Language = 'ko') {
  await renderApp({ initialPath: path, language })
  const regions = within(screen.getByRole('main')).getAllByRole('region')
  return function region(id: string): HTMLElement {
    const found = regions.find((item) => item.id === id)
    if (found === undefined) throw new Error(`${id} 영역이 없다`)
    return found
  }
}

/** 챗봇 데모 작품 캐러셀의 첫 카드 — 랜딩이 고른 작품이다. */
function firstDemoCard(guide: HTMLElement, label = '작품 고르기') {
  const [first] = within(
    within(guide).getByRole('region', { name: label }),
  ).getAllByRole('button')
  if (first === undefined) throw new Error('작품 카드가 없다')
  return first
}

function characterNames(guide: HTMLElement) {
  const gate = within(guide).getByRole('group', { name: '스포일러 경계 데모' })
  return within(within(gate).getByRole('list', { name: '지금까지 나온 인물' }))
    .getAllByRole('listitem')
    .map((item) => item.textContent ?? '')
}

describe('출발 갤러리별 가이드 데모', () => {
  it('체인소맨 갤러리에서 오면 가이드 데모가 체인소 맨으로 보인다', async () => {
    givenReferrer(CHAINSAW_GALLERY)
    const region = await renderLanding()
    const guide = region('guide')

    expect(firstDemoCard(guide)).toHaveAccessibleName('체인소 맨')
    expect(characterNames(guide).some((name) => name.includes('덴지'))).toBe(
      true,
    )
    expect(region('guide-try')).not.toHaveTextContent('프리렌')
  })

  it('다른 갤러리에서 오면 프리렌 데모를 보인다', async () => {
    givenReferrer('https://gall.dcinside.com/mgallery/board/lists/?id=bleach')
    const region = await renderLanding()

    expect(firstDemoCard(region('guide'))).toHaveAccessibleName('장송의 프리렌')
  })

  it('?demo=edgerunners로 열면 엣지러너 데모를 보인다', async () => {
    const region = await renderLanding('/landing?demo=edgerunners')

    expect(firstDemoCard(region('guide'))).toHaveAccessibleName(
      '사이버펑크: 엣지러너',
    )
  })

  it('데모 작품이 바뀌어도 같이보기 챕터는 프리렌 그대로다', async () => {
    givenReferrer(CHAINSAW_GALLERY)
    const region = await renderLanding()

    expect(region('cowatch')).toHaveTextContent('장송의 프리렌 · 2화')
  })

  it('영어로 바꾸면 데모 문면도 영어로 바뀐다', async () => {
    givenReferrer(CHAINSAW_GALLERY)
    const region = await renderLanding('/landing', 'en')
    const guide = region('guide')

    expect(firstDemoCard(guide, 'Pick a show')).toHaveAccessibleName(
      'Chainsaw Man',
    )
    expect(guide).toHaveTextContent('Seen any of these?')
  })
})
