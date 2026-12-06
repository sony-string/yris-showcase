import {
  forceCenter,
  forceCollide,
  forceLink,
  forceManyBody,
  forceSimulation,
  type Simulation,
  type SimulationNodeDatum,
} from 'd3-force'

/**
 * 인물 관계도 배치(SPEC-FDH-7-character-graph §3.1) — 원 위 초기 배치 + d3-force 물리 배치.
 *
 * 물리 배치는 처음 생긴 선 교차를 스스로 풀지 못한다(노드가 서로 밀어낼 뿐 선을 넘어가지 않는다).
 * 그래서 원 위에 놓는 **순서**를 여러 후보로 미리 정착시켜 보고, 교차가 가장 적은 순서로 화면
 * 시뮬레이션을 시작한다. 시작 좌표가 같으면 d3-force v3의 수렴 좌표도 같으므로(내부 난수가
 * 시뮬레이션마다 같은 시드의 LCG) 미리 본 결과가 화면 결과다 — 결정성 유지.
 */

export const LAYOUT = { width: 800, height: 520, radius: 190 }

export type Point = { x: number; y: number }
export type SimNode = SimulationNodeDatum & { id: string }
export type GraphLink = { source: string; target: string }

/** `slots[i]` = i번째 노드가 앉을 원 위 자리(0부터, 12시에서 시계 방향). */
export function circlePositions(slots: number[]): Point[] {
  const cx = LAYOUT.width / 2
  const cy = LAYOUT.height / 2
  if (slots.length <= 1) return slots.map(() => ({ x: cx, y: cy }))
  return slots.map((slot) => {
    const angle = (slot / slots.length) * 2 * Math.PI - Math.PI / 2
    return {
      x: cx + LAYOUT.radius * Math.cos(angle),
      y: cy + LAYOUT.radius * Math.sin(angle),
    }
  })
}

/** forceLink가 간선 객체를 고쳐 쓰므로 시뮬레이션마다 새 사본을 넘긴다. */
export function createGraphSimulation(
  nodes: SimNode[],
  links: GraphLink[],
): Simulation<SimNode, undefined> {
  return forceSimulation(nodes)
    .force(
      'link',
      forceLink<SimNode, GraphLink>(links.map((link) => ({ ...link })))
        .id((node) => node.id)
        .distance(150)
        .strength(0.6),
    )
    .force('charge', forceManyBody().strength(-550))
    .force('center', forceCenter(LAYOUT.width / 2, LAYOUT.height / 2))
    .force('collide', forceCollide(70))
    .alphaDecay(0.05)
    .stop()
}

/** 한 틱 + 경계 클램프(라벨 ~40px까지 캔버스 안) — 화면 루프와 사전 계산이 같은 걸음을 밟는다. */
export function tickClamped(
  simulation: Simulation<SimNode, undefined>,
  nodes: SimNode[],
): void {
  simulation.tick()
  for (const node of nodes) {
    node.x = Math.min(LAYOUT.width - 70, Math.max(70, node.x ?? 0))
    node.y = Math.min(LAYOUT.height - 100, Math.max(50, node.y ?? 0))
  }
}

export function settledPositions(
  ids: string[],
  links: GraphLink[],
  slots: number[],
): Point[] {
  const initial = circlePositions(slots)
  const nodes: SimNode[] = ids.map((id, index) => ({ id, ...initial[index] }))
  const simulation = createGraphSimulation(nodes, links)
  do tickClamped(simulation, nodes)
  while (simulation.alpha() > simulation.alphaMin())
  return nodes.map((node) => ({ x: node.x ?? 0, y: node.y ?? 0 }))
}

function cross(o: Point, a: Point, b: Point): number {
  return (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)
}

/** 끝점을 공유하지 않는 두 선분이 서로 넘어가는 쌍의 수. */
export function countCrossings(
  points: Point[],
  pairs: [number, number][],
): number {
  let crossings = 0
  for (let i = 0; i < pairs.length; i++) {
    for (let j = i + 1; j < pairs.length; j++) {
      const [a, b] = pairs[i]
      const [c, d] = pairs[j]
      if (a === c || a === d || b === c || b === d) continue
      const [pa, pb, pc, pd] = [points[a], points[b], points[c], points[d]]
      if (
        cross(pa, pb, pc) * cross(pa, pb, pd) < 0 &&
        cross(pc, pd, pa) * cross(pc, pd, pb) < 0
      ) {
        crossings++
      }
    }
  }
  return crossings
}

function slotsOf(order: number[]): number[] {
  const slots: number[] = []
  order.forEach((node, slot) => (slots[node] = slot))
  return slots
}

/** 너비 우선 순서 — 이웃이 원 위에서 붙어 앉아 처음부터 교차가 적다. 허브(차수 최대)부터. */
function bfsOrder(count: number, pairs: [number, number][]): number[] {
  const neighbors = Array.from({ length: count }, () => [] as number[])
  for (const [a, b] of pairs) {
    neighbors[a].push(b)
    neighbors[b].push(a)
  }
  const byDegree = [...neighbors.keys()].sort(
    (a, b) => neighbors[b].length - neighbors[a].length || a - b,
  )
  const seen = new Set<number>()
  const order: number[] = []
  for (const root of byDegree) {
    if (seen.has(root)) continue
    seen.add(root)
    for (let k = order.push(root) - 1; k < order.length; k++) {
      for (const next of neighbors[order[k]]) {
        if (!seen.has(next)) {
          seen.add(next)
          order.push(next)
        }
      }
    }
  }
  return order
}

/** 시드 고정 셔플(mulberry32) — 후보가 매번 같아야 배치가 결정적이다. */
function seededOrder(count: number, seed: number): number[] {
  let state = seed
  const random = () => {
    state = (state + 0x6d2b79f5) | 0
    let t = Math.imul(state ^ (state >>> 15), 1 | state)
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296
  }
  const order = [...Array(count).keys()]
  for (let i = count - 1; i > 0; i--) {
    const j = Math.floor(random() * (i + 1))
    ;[order[i], order[j]] = [order[j], order[i]]
  }
  return order
}

// ponytail: 후보 수 고정 탐색 — 평면 그래프라도 교차 0을 보장하지 않는다. 실작품에서 교차가
// 남으면 평면 판정 + 임베딩(Boyer–Myrvold) 기반 초기 좌표가 다음 단계다.
const SHUFFLE_CANDIDATES = 30

/**
 * 원 위 자리 배정 — 후보(입력 순서 → 너비 우선 → 시드 셔플)를 차례로 정착시켜 교차가 가장 적은
 * 것을 고른다. 입력 순서가 이미 교차 0이면 거기서 멈추므로 기존 배치는 그대로다.
 */
export function pickCircleSlots(ids: string[], links: GraphLink[]): number[] {
  const indexOf = new Map(ids.map((id, index) => [id, index]))
  const pairs = links.map(
    (link) =>
      [indexOf.get(link.source), indexOf.get(link.target)] as [number, number],
  )
  const orders = [
    () => [...ids.keys()],
    () => bfsOrder(ids.length, pairs),
    ...Array.from(
      { length: SHUFFLE_CANDIDATES },
      (_, seed) => () => seededOrder(ids.length, seed + 1),
    ),
  ]
  let best = { slots: slotsOf([...ids.keys()]), crossings: Infinity }
  for (const order of orders) {
    const slots = slotsOf(order())
    const crossings = countCrossings(settledPositions(ids, links, slots), pairs)
    if (crossings < best.crossings) best = { slots, crossings }
    if (crossings === 0) break
  }
  return best.slots
}
