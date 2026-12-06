import { describe, expect, it } from 'vitest'
import type { ForceNode, ForcePair } from './force-graph'
import {
  GRAPH_HEIGHT,
  GRAPH_WIDTH,
  dashPatternOf,
  edgePath,
  initialForceNodes,
  relationPairKey,
  shouldKeepStepping,
  stepForceGraph,
} from './force-graph'

function node(name: string, x: number, y: number): ForceNode {
  return { name, x, y, vx: 0, vy: 0, isFixed: false }
}

/** 힘이 잦아들 때까지 돌린다 — 화면이 rAF로 하는 일과 같은 순서다. */
function settle(nodes: ForceNode[], pairs: ForcePair[] = []) {
  let current = nodes
  let energy = Number.POSITIVE_INFINITY
  let stepCount = 0
  while (shouldKeepStepping(stepCount, energy)) {
    const step = stepForceGraph(current, pairs)
    current = step.nodes
    energy = step.energy
    stepCount += 1
  }
  return { nodes: current, energy, stepCount }
}

const distanceOf = (nodes: ForceNode[], from: string, to: string) => {
  const a = nodes.find((entry) => entry.name === from)
  const b = nodes.find((entry) => entry.name === to)
  if (!a || !b) throw new Error('노드를 찾지 못했다')
  return Math.hypot(b.x - a.x, b.y - a.y)
}

describe('initialForceNodes', () => {
  it('계약이 실어 준 비율 좌표를 캔버스 좌표로 편다', () => {
    const [placed] = initialForceNodes([{ name: '리안', x: 0.5, y: 0.25 }])

    expect(placed.x).toBeCloseTo(GRAPH_WIDTH / 2)
    expect(placed.y).toBeCloseTo(GRAPH_HEIGHT / 4)
  })

  it('좌표가 없는 인물은 겹치지 않게 원형으로 흩어 놓는다', () => {
    const nodes = initialForceNodes([
      { name: '리안' },
      { name: '세라' },
      { name: '카일' },
    ])

    expect(new Set(nodes.map((entry) => `${entry.x}:${entry.y}`)).size).toBe(3)
  })
})

describe('stepForceGraph', () => {
  it('받은 노드를 건드리지 않고 새 배치를 돌려준다', () => {
    const nodes = [node('리안', 300, 260), node('세라', 340, 260)]

    const step = stepForceGraph(nodes, [])

    expect(nodes[0]).toStrictEqual(node('리안', 300, 260))
    expect(step.nodes[0]).not.toBe(nodes[0])
  })

  it('바싹 붙은 두 인물은 스텝을 거치며 서로 밀려난다', () => {
    const { nodes } = settle([node('리안', 450, 260), node('세라', 480, 260)])

    expect(distanceOf(nodes, '리안', '세라')).toBeGreaterThan(100)
  })

  it('관계선으로 묶인 쌍은 용수철 길이 근처로 당겨진다', () => {
    const { nodes } = settle(
      [node('리안', 100, 260), node('세라', 700, 260)],
      [{ from: '리안', to: '세라' }],
    )

    expect(distanceOf(nodes, '리안', '세라')).toBeGreaterThan(250)
    expect(distanceOf(nodes, '리안', '세라')).toBeLessThan(350)
  })

  it('손이 잡고 있는 노드는 스텝이 지나도 그 자리를 지킨다', () => {
    const held = { ...node('리안', 120, 120), isFixed: true }

    const { nodes } = settle([held, node('세라', 150, 140)])

    const stayed = nodes.find((entry) => entry.name === '리안')
    expect(stayed?.x).toBe(120)
    expect(stayed?.y).toBe(120)
  })

  it('힘이 세게 걸려도 노드는 캔버스 안에 머문다', () => {
    const { nodes } = settle([
      node('리안', -400, -400),
      node('세라', GRAPH_WIDTH + 400, GRAPH_HEIGHT + 400),
    ])

    for (const entry of nodes) {
      expect(entry.x).toBeGreaterThanOrEqual(0)
      expect(entry.x).toBeLessThanOrEqual(GRAPH_WIDTH)
      expect(entry.y).toBeGreaterThanOrEqual(0)
      expect(entry.y).toBeLessThanOrEqual(GRAPH_HEIGHT)
    }
  })

  it('스텝을 거듭할수록 운동량이 줄고 배치는 반드시 멈춘다', () => {
    const people = [
      { name: '리안' },
      { name: '세라' },
      { name: '카일' },
      { name: '루오' },
    ]
    const pairs: ForcePair[] = [
      { from: '리안', to: '세라' },
      { from: '세라', to: '카일' },
    ]

    let nodes = initialForceNodes(people)
    let early = 0
    let late = 0
    let stepCount = 0
    let energy = Number.POSITIVE_INFINITY
    while (shouldKeepStepping(stepCount, energy)) {
      const step = stepForceGraph(nodes, pairs)
      nodes = step.nodes
      energy = step.energy
      stepCount += 1
      if (stepCount === 40) early = energy
      late = energy
    }

    expect(late).toBeLessThan(early)
    expect(stepCount).toBeLessThanOrEqual(320)
  })

  it('이미 잠잠한 배치는 상한을 다 쓰지 않고 멈춘다', () => {
    const settled = settle([node('리안', GRAPH_WIDTH / 2, GRAPH_HEIGHT / 2)])

    expect(settled.stepCount).toBe(60)
    expect(settled.energy).toBeLessThanOrEqual(0.035)
  })

  it('한 쌍에 방향이 둘이어도 용수철은 한 번만 건다', () => {
    const nodes = [node('리안', 200, 260), node('세라', 700, 260)]

    const single = stepForceGraph(nodes, [{ from: '리안', to: '세라' }])
    const both = stepForceGraph(nodes, [
      { from: '리안', to: '세라' },
      { from: '세라', to: '리안' },
    ])

    expect(both.nodes[0].x).toBeCloseTo(single.nodes[0].x)
  })
})

describe('edgePath', () => {
  const positions = { 리안: { x: 200, y: 200 }, 세라: { x: 600, y: 200 } }

  it('아직 자리를 잡지 못한 노드로 가는 선은 그리지 않는다', () => {
    expect(
      edgePath({ from: '리안', to: '없는사람', line: 'solid' }, positions),
    ).toBe('')
  })

  it('기본 관계선은 한쪽으로 휘어 두 방향이 겹치지 않게 한다', () => {
    expect(
      edgePath({ from: '리안', to: '세라', line: 'solid' }, positions),
    ).toMatch(/^M[\d. -]+Q/)
  })

  it('적대 관계선은 톱니로 꺾인다', () => {
    const path = edgePath(
      { from: '리안', to: '세라', line: 'zigzag' },
      positions,
    )

    expect(path.match(/L/g)).toHaveLength(8)
  })

  it('같은 쌍의 선이 여럿이면 나란히 벌린다', () => {
    const lane = edgePath(
      { from: '리안', to: '세라', line: 'solid' },
      positions,
      18,
    )

    expect(lane).not.toBe(
      edgePath({ from: '리안', to: '세라', line: 'solid' }, positions),
    )
  })
})

describe('relationPairKey · dashPatternOf', () => {
  it('방향이 반대여도 같은 쌍은 같은 키다', () => {
    expect(relationPairKey('리안', '세라')).toBe(
      relationPairKey('세라', '리안'),
    )
  })

  it('실선·톱니는 dash 패턴이 없다', () => {
    expect(dashPatternOf('solid')).toBeUndefined()
    expect(dashPatternOf('zigzag')).toBeUndefined()
    expect(dashPatternOf('dashed')).toBe('12 8')
    expect(dashPatternOf('dotted')).toBe('2 8')
  })
})
