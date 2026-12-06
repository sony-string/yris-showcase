import { describe, expect, it } from 'vitest'
import {
  countCrossings,
  pickCircleSlots,
  settledPositions,
  type GraphLink,
} from '@/blocks/character-graph-layout'

function crossingsAfterSettle(
  ids: string[],
  links: GraphLink[],
  slots: number[],
) {
  const index = new Map(ids.map((id, i) => [id, i]))
  const pairs = links.map(
    (link) =>
      [index.get(link.source), index.get(link.target)] as [number, number],
  )
  return countCrossings(settledPositions(ids, links, slots), pairs)
}

function link(source: string, target: string): GraphLink {
  return { source, target }
}

// 사이버펑크 엣지러너 1기 5화 관계도 — 원 위 입력 순서 그대로면 선이 교차하던 실제 사례.
const EDGERUNNERS_EP5 = {
  ids: [
    '글로리아',
    '메인',
    '패러데이',
    '지미',
    '데이비드',
    '도리오',
    '타나카',
    '레베카',
    '필라',
    '루시',
  ],
  links: [
    link('메인', '글로리아'),
    link('메인', '패러데이'),
    link('메인', '데이비드'),
    link('메인', '도리오'),
    link('메인', '필라'),
    link('글로리아', '데이비드'),
    link('데이비드', '지미'),
    link('데이비드', '타나카'),
    link('데이비드', '레베카'),
    link('데이비드', '루시'),
    link('레베카', '필라'),
    link('지미', '루시'),
  ],
}

describe('인물 관계도 배치 (SPEC-FDH-7-character-graph §4 케이스 17)', () => {
  it('케이스 17 — 교차 없이 그릴 수 있는 관계도(엣지러너 5화 — 인물 10·관계 12)는 선 교차 없이 정착한다', () => {
    const { ids, links } = EDGERUNNERS_EP5
    expect(crossingsAfterSettle(ids, links, pickCircleSlots(ids, links))).toBe(
      0,
    )
  })

  it('케이스 17 — 입력 순서로 이미 교차가 없으면 원 위 순서를 바꾸지 않는다', () => {
    const ids = ['a', 'b', 'c', 'd']
    const links = [link('a', 'b'), link('b', 'c'), link('c', 'd')]
    expect(pickCircleSlots(ids, links)).toEqual([0, 1, 2, 3])
  })

  it('케이스 17 — 교차를 피할 수 없는 관계도(K3,3)도 배치가 끝나고 같은 입력이면 같은 배치다', () => {
    const ids = ['a1', 'a2', 'a3', 'b1', 'b2', 'b3']
    const links = ['a1', 'a2', 'a3'].flatMap((a) =>
      ['b1', 'b2', 'b3'].map((b) => link(a, b)),
    )
    const slots = pickCircleSlots(ids, links)
    expect(crossingsAfterSettle(ids, links, slots)).toBeGreaterThanOrEqual(1)
    expect(pickCircleSlots(ids, links)).toEqual(slots)
  })
})
