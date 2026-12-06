/**
 * 인물 관계도의 힘-기반 배치 — 화면 없이 도는 순수 조각.
 *
 * 사용자 화면과 같은 힘을 쓴다: 가운데로 당기는 힘 · 노드끼리 미는 힘(가까울수록 세고, 아주
 * 가까우면 충돌로 한 번 더 민다) · 관계선이 걸린 쌍을 목표 거리로 당기는 용수철 · 매 스텝
 * 속도를 깎는 감쇠. 한 스텝은 새 노드 배열과 그때의 운동량을 돌려주고, 호출부(rAF)는 운동량이
 * 잦아들면 스텝을 멈춘다.
 */

/** 배치 좌표계 — SVG viewBox와 같은 값이라 화면 크기가 변해도 좌표는 그대로다. */
export const GRAPH_WIDTH = 944
export const GRAPH_HEIGHT = 520
export const NODE_RADIUS = 32

/** 벽에서 이만큼은 떨어뜨린다 — 아래는 이름·별명 두 줄이 더 붙어 여유를 더 준다. */
const EDGE_MARGIN = 64
const BOTTOM_MARGIN = 74

const CENTER_PULL = 0.0008
const REPULSION = 7200
const REPULSION_CAP = 0.42
const COLLISION_DISTANCE = 118
const COLLISION_STRENGTH = 0.018
const SPRING_LENGTH = 280
const SPRING_STRENGTH = 0.0045
const DAMPING = 0.86

/** 스텝 상한 · 운동량 문턱 — 이 둘이 「수렴하면 멈춘다」의 정의다. */
const MAX_STEPS = 320
const WARMUP_STEPS = 60
const SETTLED_ENERGY = 0.035

export interface ForceNode {
  name: string
  x: number
  y: number
  vx: number
  vy: number
  /** 드래그가 잡고 있는 노드 — 힘을 받지도, 스스로 움직이지도 않는다. */
  isFixed: boolean
}

/** 관계선이 걸린 쌍. 방향은 배치에 영향을 주지 않아 한 쌍당 한 번만 센다. */
export interface ForcePair {
  from: string
  to: string
}

export interface ForceStep {
  nodes: ForceNode[]
  /** 이 스텝에서 노드들이 움직인 총량 — 작을수록 배치가 잡혔다는 뜻이다. */
  energy: number
}

/** 두 이름을 방향과 무관한 한 쌍의 키로 만든다. */
export function relationPairKey(from: string, to: string) {
  return [from, to].sort().join('::')
}

const clamp = (value: number, min: number, max: number) =>
  Math.min(max, Math.max(min, value))

/** 화면 안쪽으로 좌표를 가둔다 — 힘이 세게 걸려도 노드가 캔버스를 벗어나지 않는다. */
export function clampToCanvas(point: { x: number; y: number }) {
  return {
    x: clamp(point.x, EDGE_MARGIN, GRAPH_WIDTH - EDGE_MARGIN),
    y: clamp(point.y, EDGE_MARGIN, GRAPH_HEIGHT - BOTTOM_MARGIN),
  }
}

/**
 * 시작 배치 — 계약이 좌표를 실어 주면 그 자리에서, 아니면 원형으로 흩어 놓고 시작한다.
 * 좌표는 0~1 비율이다.
 */
export function initialForceNodes(
  people: { name: string; x?: number; y?: number }[],
): ForceNode[] {
  return people.map((person, index) => {
    const angle =
      (Math.PI * 2 * index) / Math.max(people.length, 1) - Math.PI / 2
    const ratioX = person.x ?? 0.5 + Math.cos(angle) * 0.31
    const ratioY = person.y ?? 0.5 + Math.sin(angle) * 0.31
    return {
      name: person.name,
      x: ratioX * GRAPH_WIDTH,
      y: ratioY * GRAPH_HEIGHT,
      vx: 0,
      vy: 0,
      isFixed: false,
    }
  })
}

/** 한 스텝. 받은 배열은 건드리지 않고 새 배열을 돌려준다. */
export function stepForceGraph(
  nodes: readonly ForceNode[],
  pairs: readonly ForcePair[],
): ForceStep {
  const next = nodes.map((node) => ({ ...node }))

  for (const node of next) {
    if (node.isFixed) continue
    node.vx += (GRAPH_WIDTH / 2 - node.x) * CENTER_PULL
    node.vy += (GRAPH_HEIGHT / 2 - node.y) * CENTER_PULL
  }

  for (let i = 0; i < next.length; i += 1) {
    for (let j = i + 1; j < next.length; j += 1) {
      const a = next[i]
      const b = next[j]
      const dx = b.x - a.x
      const dy = b.y - a.y
      const distance = Math.max(Math.hypot(dx, dy), 1)
      const strength = Math.min(
        REPULSION / (distance * distance),
        REPULSION_CAP,
      )
      const fx = (dx / distance) * strength
      const fy = (dy / distance) * strength
      if (!a.isFixed) {
        a.vx -= fx
        a.vy -= fy
      }
      if (!b.isFixed) {
        b.vx += fx
        b.vy += fy
      }
      if (distance < COLLISION_DISTANCE) {
        const push = (COLLISION_DISTANCE - distance) * COLLISION_STRENGTH
        if (!a.isFixed) {
          a.vx -= (dx / distance) * push
          a.vy -= (dy / distance) * push
        }
        if (!b.isFixed) {
          b.vx += (dx / distance) * push
          b.vy += (dy / distance) * push
        }
      }
    }
  }

  const seen = new Set<string>()
  for (const pair of pairs) {
    const key = relationPairKey(pair.from, pair.to)
    if (seen.has(key)) continue
    seen.add(key)
    const from = next.find((node) => node.name === pair.from)
    const to = next.find((node) => node.name === pair.to)
    if (!from || !to) continue
    const dx = to.x - from.x
    const dy = to.y - from.y
    const distance = Math.max(Math.hypot(dx, dy), 1)
    const spring = (distance - SPRING_LENGTH) * SPRING_STRENGTH
    const fx = (dx / distance) * spring
    const fy = (dy / distance) * spring
    if (!from.isFixed) {
      from.vx += fx
      from.vy += fy
    }
    if (!to.isFixed) {
      to.vx -= fx
      to.vy -= fy
    }
  }

  let energy = 0
  for (const node of next) {
    if (!node.isFixed) {
      node.vx *= DAMPING
      node.vy *= DAMPING
      const point = clampToCanvas({ x: node.x + node.vx, y: node.y + node.vy })
      node.x = point.x
      node.y = point.y
    }
    energy += Math.abs(node.vx) + Math.abs(node.vy)
  }

  return { nodes: next, energy }
}

/**
 * 스텝을 더 돌릴지 — 처음 얼마간은 무조건 돌리고, 그 뒤에는 운동량이 문턱 아래로 잦아들면
 * 멈춘다. 어느 쪽도 아니면 상한에서 끊는다(느리게 도는 배치가 영원히 돌지 않게).
 */
export function shouldKeepStepping(stepCount: number, energy: number) {
  if (stepCount >= MAX_STEPS) return false
  return stepCount < WARMUP_STEPS || energy > SETTLED_ENERGY
}

export type RelationLine = 'solid' | 'zigzag' | 'dashed' | 'dotted'

export interface EdgeGeometry {
  from: string
  to: string
  line: RelationLine
}

/**
 * 관계선의 경로. 곧게 잇지 않고 한쪽으로 휘어 두 방향 선이 겹치지 않게 하고, 적대(zigzag)는
 * 톱니로 꺾는다. `lane`은 같은 쌍의 선이 여럿일 때 나란히 벌리는 간격이다.
 */
export function edgePath(
  edge: EdgeGeometry,
  positions: Record<string, { x: number; y: number }>,
  lane = 0,
) {
  const from = positions[edge.from]
  const to = positions[edge.to]
  if (!from || !to) return ''
  const dx = to.x - from.x
  const dy = to.y - from.y
  const length = Math.max(Math.hypot(dx, dy), 1)
  const ux = dx / length
  const uy = dy / length
  const px = -uy
  const py = ux
  const direction = edge.from < edge.to ? 1 : -1
  const laneX = px * direction * lane
  const laneY = py * direction * lane
  const x1 = from.x + ux * (NODE_RADIUS + 4) + laneX
  const y1 = from.y + uy * (NODE_RADIUS + 4) + laneY
  const x2 = to.x - ux * (NODE_RADIUS + 8) + laneX
  const y2 = to.y - uy * (NODE_RADIUS + 8) + laneY
  if (edge.line === 'zigzag') {
    const points = Array.from({ length: 9 }, (_, index) => {
      const t = index / 8
      const amplitude = index === 0 || index === 8 ? 0 : index % 2 ? 8 : -8
      return `${x1 + (x2 - x1) * t + px * amplitude} ${y1 + (y2 - y1) * t + py * amplitude}`
    })
    return `M${points.join(' L')}`
  }
  const offset = edge.from < edge.to ? 24 : -24
  const cx = (x1 + x2) / 2 + px * offset
  const cy = (y1 + y2) / 2 + py * offset
  return `M${x1} ${y1} Q${cx} ${cy} ${x2} ${y2}`
}

/** 선 종류에 맞는 dash 패턴 — 실선·톱니는 패턴이 없다(톱니는 경로 자체가 꺾인다). */
export function dashPatternOf(line: RelationLine) {
  if (line === 'dashed') return '12 8'
  if (line === 'dotted') return '2 8'
  return undefined
}
