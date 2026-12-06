import { useEffect, useMemo, useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'
import type { Simulation } from 'd3-force'
import { Button } from '@astryxdesign/core/Button'
import { useMediaQuery } from '@astryxdesign/core/hooks'
import type { z } from 'zod'
import { Markdown } from '@/blocks/Markdown'
import {
  LAYOUT,
  circlePositions,
  createGraphSimulation,
  pickCircleSlots,
  tickClamped,
  type Point,
  type SimNode,
} from '@/blocks/character-graph-layout'
import { RELATION_EMOTIONS } from '@/schemas/blocks'
import type { characterGraphSchema } from '@/schemas/blocks'

/**
 * 인물 관계도 (FDH-119 · 블록 02) — 자체 SVG+HTML 하이브리드(스파이크 선정 — SPEC §3.1).
 *
 * 엣지는 SVG 레이어, 노드는 HTML `<button>`이다 — 노드가 DOM 요소라 키보드 초점·스크린리더가
 * 네이티브로 성립한다(LD-12 하드 요건. canvas 기반 라이브러리는 이 지점에서 탈락했다).
 * payload의 노드·엣지 **전량**을 그린다 — reveal·회차 필터 코드 경로 자체가 없다(C-1은
 * payload 생산 시점에 끝났다 — ai-pipeline §6.11).
 *
 * 입력은 계약 view(`contracts/fe-view/02-character-graph`) 그대로다 — 인물 배열과 인물마다 실린
 * 방향 간선. 그래프가 쓰는 모양(인물 = 노드, 한 쌍 = 선 하나)은 `buildGraph`가 한 번 만든다.
 *
 * 선택 인터랙션(SPEC §2 — 시안 852:436·852:504·852:572): 노드/엣지 배타 1개 선택 →
 * 비관련 35% 디밍 + 상세(데스크톱 우측 패널 · 비-데스크톱 그래프 아래 · 전체화면 하단 시트).
 * 선택 참조는 매 렌더 view 조회로 해소한다 — 조회 실패 = 해제(§8).
 *
 * 좌표는 원 위 결정적 초기 배치에서 출발한 d3-force 물리 배치다 — 원 위 순서는 선 교차가 가장
 * 적게 정착하는 후보로 고른다(`character-graph-layout.ts`).
 */

type CharacterGraphView = z.infer<typeof characterGraphSchema>
type GraphNode = CharacterGraphView['characters'][number]
type GraphRelation = GraphNode['relations'][number]
type RelationLine = CharacterGraphView['relationLine'][number]['type']

/** 선 하나의 겉모습 — 방향 간선 하나의 태그에서 정한다. */
type EdgeStyle = {
  /** 관계 종류 태그(동료·스승·적 등 — 작품마다 열리는 자유 어휘). */
  label: string
  /** `relationType` 범례가 준 색 — 범례에 없는 종류면 기본 선색이다. */
  color: string | undefined
  line: RelationLine
}

type GraphDirection = EdgeStyle & {
  from: string
  to: string
  relation: GraphRelation
}

/**
 * 두 인물 사이의 선 하나. 계약은 방향 간선을 인물마다 싣는다(`A → B`와 `B → A`가 따로 온다) —
 * 화면은 한 쌍을 선 하나로 묶고, 선을 누르면 방향마다 화살표 곡선으로 펼쳐 보여 준다.
 * 묶인 선의 라벨·색·모양은 먼저 나온 방향의 태그가 정한다.
 */
type GraphEdge = EdgeStyle & {
  source: string
  target: string
  directions: GraphDirection[]
}

/** 그래프가 쓰는 모양 — 인물 이름이 노드의 식별자다(간선이 이름으로 상대를 가리킨다). */
type Graph = {
  nodes: GraphNode[]
  edges: GraphEdge[]
  relationType: CharacterGraphView['relationType']
  relationLine: CharacterGraphView['relationLine']
}

const EMOTION_KEYS: ReadonlySet<string> = new Set(RELATION_EMOTIONS)

function buildGraph(view: CharacterGraphView): Graph {
  const names = new Set(view.characters.map((character) => character.name))
  const colorByType = new Map(
    view.relationType.map((type) => [type.name, type.color]),
  )
  const lineByEmotion = new Map<string, RelationLine>(
    view.relationLine.map((line) => [line.name, line.type]),
  )
  const edgeByPair = new Map<string, GraphEdge>()
  for (const character of view.characters) {
    for (const relation of character.relations) {
      const to = relation.characterName
      // 노출되지 않은 인물로 향하는 간선은 파이프라인이 걷어 낸다 — 남아 있어도 그을 끝점이 없다.
      if (!names.has(to) || to === character.name) continue
      // 태그에는 두 축이 함께 실린다 — 감정 키 하나(선 모양)와 관계 종류(색·라벨).
      const types = relation.tag.filter((tag) => !EMOTION_KEYS.has(tag))
      const emotion = relation.tag.find((tag) => EMOTION_KEYS.has(tag))
      const coloredType = types.find((type) => colorByType.has(type))
      const direction: GraphDirection = {
        from: character.name,
        to,
        relation,
        label: types.join(' · ') || relation.tag.join(' · '),
        color:
          coloredType === undefined ? undefined : colorByType.get(coloredType),
        line: (emotion && lineByEmotion.get(emotion)) || 'solid',
      }
      const pair = [character.name, to].sort().join('\u0000')
      const existing = edgeByPair.get(pair)
      if (existing) {
        existing.directions.push(direction)
        continue
      }
      edgeByPair.set(pair, {
        source: character.name,
        target: to,
        label: direction.label,
        color: direction.color,
        line: direction.line,
        directions: [direction],
      })
    }
  }
  return {
    nodes: view.characters,
    edges: [...edgeByPair.values()],
    relationType: view.relationType,
    relationLine: view.relationLine,
  }
}

type GraphSelection =
  { kind: 'node'; id: string } | { kind: 'edge'; index: number } | null
type ResolvedSelection =
  { kind: 'node'; node: GraphNode } | { kind: 'edge'; edge: GraphEdge }

/**
 * 이름칩 배경 hue — payload가 색을 주지 않은 인물에만 쓴다(시안의 인물별 파스텔 원 + 흰 이니셜
 * 정합). 의미 없는 구분색이고 **이름에서 정한다** — 같은 인물이 회차·재조회마다 다른 색이 되면
 * 안 되므로 렌더 순서로 배정하지 않는다(계약 `color` 설명).
 */
const NODE_HUE_CLASSES = [
  'bg-blue-ring',
  'bg-pink-ring',
  'bg-teal-ring',
  'bg-orange-ring',
  'bg-purple-ring',
  'bg-green-ring',
  'bg-red-ring',
  'bg-cyan-ring',
]

function nodeHueClass(name: string): string {
  let hash = 0
  for (const char of name) {
    hash = (hash * 31 + (char.codePointAt(0) ?? 0)) % 9973
  }
  return NODE_HUE_CLASSES[hash % NODE_HUE_CLASSES.length]
}

/**
 * 그릴 수 있는 이미지 주소 — 절대 URL만 그대로 쓴다(SD-8 — prepend·변환 없음). 계약의 저장값은
 * 객체 키이고 URL로 바꾸는 주체는 서빙 계층이라, 키가 변환 없이 오면 없는 것으로 보고 이름칩으로
 * 내린다.
 */
function imageUrlOf(node: GraphNode): string | null {
  return node.image !== undefined && /^https?:\/\//.test(node.image)
    ? node.image
    : null
}

/** 감정 선 모양 — 점선·파선은 대시 패턴으로, 지그재그는 꺾은선 경로로 긋는다. */
const LINE_DASH: Record<RelationLine, string | undefined> = {
  solid: undefined,
  zigzag: undefined,
  dashed: '8 6',
  dotted: '2 6',
}

function edgePath(from: Point, to: Point, line: RelationLine): string {
  const start = `M${from.x.toFixed(1)} ${from.y.toFixed(1)}`
  const end = `L${to.x.toFixed(1)} ${to.y.toFixed(1)}`
  if (line !== 'zigzag') return `${start} ${end}`
  const dx = to.x - from.x
  const dy = to.y - from.y
  const length = Math.hypot(dx, dy) || 1
  const steps = Math.max(2, Math.round(length / 12))
  const turns = Array.from({ length: steps - 1 }, (_, index) => {
    const ratio = (index + 1) / steps
    const offset = index % 2 === 0 ? 4 : -4
    const x = from.x + dx * ratio + (-dy / length) * offset
    const y = from.y + dy * ratio + (dx / length) * offset
    return `L${x.toFixed(1)} ${y.toFixed(1)}`
  })
  return [start, ...turns, end].join(' ')
}

/** 펼친 방향 곡선이 노드 중심에서 떨어져 서는 거리 — 화살촉이 아바타(지름 64)에 묻히지 않게. */
const ARROW_GAP = 40
/** 양방향 쌍을 펼칠 때 두 곡선이 가운데 직선에서 벌어지는 폭. */
const CURVE_BEND = 28

/**
 * 노드 좌표는 버튼(아바타 64 + 이름 20 + 부제 16, 간격 4) 한가운데라 아바타 중심은 그보다 위에
 * 있다 — 화살촉이 아바타 테두리를 가리키도록 곡선은 아바타 중심을 잇는다.
 */
function avatarCenter(node: GraphNode, point: Point): Point {
  return { x: point.x, y: point.y - (aliasOf(node) ? 22 : 12) }
}

/**
 * 펼친 방향 하나의 곡선 — 진행 방향 왼쪽으로 휜다. 반대 방향은 왼쪽이 반대편이라 같은 `bend`로
 * 두 곡선이 저절로 갈라선다. 양끝은 노드 중심에서 `ARROW_GAP`만큼 당긴다.
 */
function directionCurve(from: Point, to: Point, bend: number) {
  const dx = to.x - from.x
  const dy = to.y - from.y
  const length = Math.hypot(dx, dy) || 1
  const normal = { x: dy / length, y: -dx / length }
  const control = {
    x: (from.x + to.x) / 2 + normal.x * bend * 2,
    y: (from.y + to.y) / 2 + normal.y * bend * 2,
  }
  const pull = (point: Point, toward: Point) => {
    const ax = toward.x - point.x
    const ay = toward.y - point.y
    const distance = Math.hypot(ax, ay) || 1
    const gap = Math.min(ARROW_GAP, distance / 3)
    return {
      x: point.x + (ax / distance) * gap,
      y: point.y + (ay / distance) * gap,
    }
  }
  const start = pull(from, control)
  const end = pull(to, control)
  // 2차 베지어의 t=0.5 — 라벨 칩 자리.
  const middle = {
    x: 0.25 * start.x + 0.5 * control.x + 0.25 * end.x,
    y: 0.25 * start.y + 0.5 * control.y + 0.25 * end.y,
  }
  return { start, control, end, middle }
}

function curvePath(
  { start, control, end }: ReturnType<typeof directionCurve>,
  line: RelationLine,
): string {
  const at = (t: number) => ({
    x: (1 - t) ** 2 * start.x + 2 * (1 - t) * t * control.x + t ** 2 * end.x,
    y: (1 - t) ** 2 * start.y + 2 * (1 - t) * t * control.y + t ** 2 * end.y,
  })
  if (line !== 'zigzag') {
    return `M${start.x.toFixed(1)} ${start.y.toFixed(1)} Q${control.x.toFixed(1)} ${control.y.toFixed(1)} ${end.x.toFixed(1)} ${end.y.toFixed(1)}`
  }
  const length = Math.hypot(end.x - start.x, end.y - start.y) || 1
  const steps = Math.max(2, Math.round(length / 12))
  const points = Array.from({ length: steps + 1 }, (_, index) => {
    const t = index / steps
    const point = at(t)
    if (index === 0 || index === steps) return point
    // 접선에 수직으로 번갈아 민다 — 직선 지그재그와 같은 진폭.
    const tangent = {
      x: 2 * (1 - t) * (control.x - start.x) + 2 * t * (end.x - control.x),
      y: 2 * (1 - t) * (control.y - start.y) + 2 * t * (end.y - control.y),
    }
    const size = Math.hypot(tangent.x, tangent.y) || 1
    const offset = index % 2 === 1 ? 4 : -4
    return {
      x: point.x + (-tangent.y / size) * offset,
      y: point.y + (tangent.x / size) * offset,
    }
  })
  return points
    .map(
      (point, index) =>
        `${index === 0 ? 'M' : 'L'}${point.x.toFixed(1)} ${point.y.toFixed(1)}`,
    )
    .join(' ')
}

/** 곡선 끝의 화살촉 — 마지막 접선(제어점 → 끝점) 방향으로 선다. */
function arrowHeadPath({
  control,
  end,
}: ReturnType<typeof directionCurve>): string {
  const dx = end.x - control.x
  const dy = end.y - control.y
  const length = Math.hypot(dx, dy) || 1
  const ux = dx / length
  const uy = dy / length
  const back = { x: end.x - ux * 9, y: end.y - uy * 9 }
  const left = { x: back.x - uy * 4.5, y: back.y + ux * 4.5 }
  const right = { x: back.x + uy * 4.5, y: back.y - ux * 4.5 }
  return `M${end.x.toFixed(1)} ${end.y.toFixed(1)} L${left.x.toFixed(1)} ${left.y.toFixed(1)} L${right.x.toFixed(1)} ${right.y.toFixed(1)} Z`
}

const ZOOM_RANGE = { min: 0.5, max: 2.5 }

/**
 * 터치패드의 두 손가락 스크롤인가 — 브라우저가 장치를 알려 주지 않아 값의 모양으로 추정한다.
 * Chrome·Safari는 터치패드에서 `wheelDeltaY === -3 × deltaY`이고 마우스 휠은 120의 배수를 준다.
 * Firefox의 마우스 휠은 줄 단위(`deltaMode 1`)로 온다.
 * ponytail: 추정이라 일부 마우스가 터치패드로 잡히면 휠 확대가 안 된다(확대·축소 버튼은 그대로
 * 동작한다). 어긋나는 장치가 보고되면 Ctrl+휠만 확대로 받는 쪽으로 좁히는 것이 다음 단계다.
 */
function isTrackpadScroll(event: WheelEvent): boolean {
  if (event.deltaMode !== 0) return false
  const wheelDeltaY = (event as WheelEvent & { wheelDeltaY?: number })
    .wheelDeltaY
  return !wheelDeltaY || wheelDeltaY === -3 * event.deltaY
}

/** 초점 노드의 관계를 보조기술이 읽을 문장으로 — 라벨·이름은 view 원문 그대로(재해석 없음). */
function relationSentences(graph: Graph, node: GraphNode): string[] {
  return graph.edges
    .filter((edge) => edge.source === node.name || edge.target === node.name)
    .map((edge) => {
      const other = edge.source === node.name ? edge.target : edge.source
      return `${edge.label}: ${other}`
    })
}

function sameSelection(a: GraphSelection, b: GraphSelection): boolean {
  if (!a || !b) return false
  if (a.kind === 'node' && b.kind === 'node') return a.id === b.id
  if (a.kind === 'edge' && b.kind === 'edge') return a.index === b.index
  return false
}

/** §8 — 선택 참조는 매 렌더 view 조회로 해소한다. 조회 실패(회차 전환 등) = 무선택. */
function resolveSelection(
  graph: Graph,
  selection: GraphSelection,
): ResolvedSelection | null {
  if (!selection) return null
  if (selection.kind === 'node') {
    const node = graph.nodes.find((item) => item.name === selection.id)
    return node ? { kind: 'node', node } : null
  }
  const edge = graph.edges[selection.index]
  return edge ? { kind: 'edge', edge } : null
}

/** 노드 선택 = 인접만 정상, 엣지 선택 = 양끝만 정상 — 나머지 35% 디밍(SPEC §2). */
function isNodeDimmed(
  graph: Graph,
  selection: GraphSelection,
  nodeId: string,
): boolean {
  if (!selection) return false
  if (selection.kind === 'node') {
    if (selection.id === nodeId) return false
    return !graph.edges.some(
      (edge) =>
        (edge.source === selection.id && edge.target === nodeId) ||
        (edge.target === selection.id && edge.source === nodeId),
    )
  }
  const edge = graph.edges[selection.index]
  if (!edge) return false
  return edge.source !== nodeId && edge.target !== nodeId
}

function isEdgeDimmed(
  graph: Graph,
  selection: GraphSelection,
  index: number,
): boolean {
  if (!selection) return false
  if (selection.kind === 'edge') return selection.index !== index
  const edge = graph.edges[index]
  return edge.source !== selection.id && edge.target !== selection.id
}

export function CharacterGraphBlock({ view }: { view: CharacterGraphView }) {
  const { t } = useTranslation()
  // 데스크톱(1024+)은 인라인 뷰가 정본이라 전체화면 트리거를 두지 않는다(2026-07-30 확정).
  // 768 실측 결과 인라인 가용폭(~720px)로 충분하되 확대 여지가 유효해 태블릿은 유지한다(§3.1).
  const isDesktop = useMediaQuery('(min-width: 1024px)')
  const [isFullscreen, setIsFullscreen] = useState(false)
  const [selection, setSelection] = useState<GraphSelection>(null)
  const graph = useMemo(() => buildGraph(view), [view])

  // 잠금·리스너를 열림 상태에 종속시켜 전체화면 중 라우트 이동에도 잔존이 없다(SPEC §8 cleanup).
  useEffect(() => {
    if (!isFullscreen) return
    const previousOverflow = document.body.style.overflow
    document.body.style.overflow = 'hidden'
    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') setIsFullscreen(false)
    }
    document.addEventListener('keydown', handleKeyDown)
    return () => {
      document.body.style.overflow = previousOverflow
      document.removeEventListener('keydown', handleKeyDown)
    }
  }, [isFullscreen])

  // 노드 1개(관계 0)는 그래프 대신 단일 카드 — 팬/줌·전체화면이 풀 문제가 없다(SPEC §8).
  if (graph.nodes.length === 1) {
    return (
      <div className="border-border bg-surface flex justify-center rounded-md border p-6">
        <NodeFigure node={graph.nodes[0]} ariaLabel={graph.nodes[0].name} />
      </div>
    )
  }

  const resolved = resolveSelection(graph, selection)

  function handleSelect(next: GraphSelection) {
    setSelection((prev) => (sameSelection(prev, next) ? null : next))
  }

  return (
    <div className="flex flex-col gap-4">
      <p className="text-secondary -mt-2 text-[15px]">
        {t('guide.graph.caption')}
      </p>
      {isDesktop ? null : (
        <div className="self-end">
          <Button
            label={t('guide.graph.fullscreenOpen')}
            variant="secondary"
            onClick={() => setIsFullscreen(true)}
          />
        </div>
      )}
      <div
        className={
          isDesktop ? 'flex items-stretch gap-4' : 'flex flex-col gap-4'
        }
      >
        <GraphCanvas
          graph={graph}
          selection={selection}
          onSelect={handleSelect}
          className={isDesktop ? 'h-[520px] min-w-0 flex-1' : 'h-96'}
        />
        {resolved ? (
          <DetailPanel
            graph={graph}
            resolved={resolved}
            className={isDesktop ? 'w-80 shrink-0' : ''}
          />
        ) : null}
      </div>
      <Legend graph={graph} />
      {isFullscreen ? (
        <div
          role="dialog"
          aria-modal="true"
          aria-label={t('guide.block.character-graph')}
          className="bg-surface fixed inset-0 z-50 flex flex-col gap-2 p-4"
        >
          <div className="self-end">
            <Button
              label={t('common.close')}
              variant="secondary"
              onClick={() => setIsFullscreen(false)}
            />
          </div>
          <GraphCanvas
            graph={graph}
            selection={selection}
            onSelect={handleSelect}
            className="min-h-40 flex-1"
          />
          <Legend graph={graph} />
          {/* 설명이 길어도 그래프가 남도록 높이를 묶고 안에서 스크롤한다. key는 다른 선택으로 바뀔 때 스크롤·접힘을 처음으로 되돌린다. */}
          {resolved ? (
            <DetailPanel
              key={JSON.stringify(selection)}
              graph={graph}
              resolved={resolved}
              className="max-h-[40%] overflow-y-auto"
              collapsible
            />
          ) : null}
        </div>
      ) : null}
    </div>
  )
}

function GraphCanvas({
  graph,
  selection,
  onSelect,
  className,
}: {
  graph: Graph
  selection: GraphSelection
  onSelect: (next: GraphSelection) => void
  className?: string
}) {
  const { t } = useTranslation()
  const [transform, setTransform] = useState({ x: 0, y: 0, scale: 1 })
  const [focusIndex, setFocusIndex] = useState(0)
  const nodeRefs = useRef<(HTMLButtonElement | null)[]>([])
  const canvasRef = useRef<HTMLDivElement>(null)
  const dragRef = useRef<{
    startX: number
    startY: number
    originX: number
    originY: number
  } | null>(null)
  // 팬 드래그 직후의 click은 배경 클릭 해제(SPEC §2)로 오인하지 않는다.
  const movedRef = useRef(false)

  // 물리 배치(§3.1 승격) — 결정적 원형에서 출발해 d3-force가 수렴한다(입력 동일 → 좌표 동일).
  // 원 위 순서는 선 교차가 가장 적게 정착하는 후보로 고른다(character-graph-layout).
  // ponytail: 계약의 배치 힌트(`x`·`y`)는 쓰지 않는다 — 선택 필드이고 물리 배치가 겹침 없이
  // 푼다. 파이프라인이 좌표를 늘 싣고 그 배치를 지켜야 하면 초기 좌표로 주입한다.
  const links = useMemo(
    () =>
      graph.edges.map((edge) => ({ source: edge.source, target: edge.target })),
    [graph],
  )
  const slots = useMemo(
    () =>
      pickCircleSlots(
        graph.nodes.map((node) => node.name),
        links,
      ),
    [graph, links],
  )
  const [positions, setPositions] = useState(() => circlePositions(slots))
  const simRef = useRef<Simulation<SimNode, undefined> | null>(null)
  const simNodesRef = useRef<SimNode[]>([])
  const frameRef = useRef(0)
  const loopActiveRef = useRef(false)
  const nodeDragRef = useRef<{
    index: number
    startX: number
    startY: number
    originX: number
    originY: number
    moved: boolean
  } | null>(null)
  // 노드 드래그 직후의 click은 선택 토글로 오인하지 않는다.
  const suppressClickRef = useRef(false)
  const runLoopRef = useRef<() => void>(() => {})

  useEffect(() => {
    const initial = circlePositions(slots)
    const simNodes: SimNode[] = graph.nodes.map((node, index) => ({
      id: node.name,
      x: initial[index].x,
      y: initial[index].y,
    }))
    const simulation = createGraphSimulation(simNodes, links)
    simRef.current = simulation
    simNodesRef.current = simNodes

    // rAF 틱 루프 — 정착 과정이 곧 애니메이션이다. 드래그 재가열도 같은 루프를 쓴다.
    const runLoop = () => {
      if (loopActiveRef.current) return
      loopActiveRef.current = true
      const step = () => {
        const current = simRef.current
        if (!current) {
          loopActiveRef.current = false
          return
        }
        tickClamped(current, simNodesRef.current)
        setPositions(
          simNodesRef.current.map((node) => ({
            x: node.x ?? 0,
            y: node.y ?? 0,
          })),
        )
        if (current.alpha() > current.alphaMin()) {
          frameRef.current = requestAnimationFrame(step)
        } else {
          loopActiveRef.current = false
        }
      }
      frameRef.current = requestAnimationFrame(step)
    }
    runLoopRef.current = runLoop
    runLoop()

    return () => {
      cancelAnimationFrame(frameRef.current)
      loopActiveRef.current = false
      simRef.current = null
    }
  }, [graph, links, slots])

  // 휠 확대·축소 — 리스너가 캔버스에 달려 있어 포인터가 관계도 위에 있을 때만 받는다.
  // React `onWheel`은 passive라 페이지 스크롤을 막지 못한다 — 확대하는 동안 페이지가 같이 밀리지
  // 않도록 네이티브로 단다. 터치패드는 두 손가락 스크롤을 페이지에 넘기고 핀치만 확대로 받는다.
  useEffect(() => {
    const canvas = canvasRef.current
    if (!canvas) return
    const zoomAt = (factor: number, clientX: number, clientY: number) => {
      const rect = canvas.getBoundingClientRect()
      const px = clientX - rect.left
      const py = clientY - rect.top
      setTransform((current) => {
        const scale = Math.min(
          ZOOM_RANGE.max,
          Math.max(ZOOM_RANGE.min, current.scale * factor),
        )
        // 포인터 아래 지점이 제자리에 남도록 원점을 같이 옮긴다.
        const ratio = scale / current.scale
        return {
          scale,
          x: px - (px - current.x) * ratio,
          y: py - (py - current.y) * ratio,
        }
      })
    }
    const handleWheel = (event: WheelEvent) => {
      // 터치패드 핀치는 Ctrl이 눌린 휠로 온다.
      const isPinch = event.ctrlKey
      if (!isPinch && isTrackpadScroll(event)) return
      event.preventDefault()
      const delta = event.deltaMode === 1 ? event.deltaY * 33 : event.deltaY
      zoomAt(
        Math.exp(-delta * (isPinch ? 0.01 : 0.002)),
        event.clientX,
        event.clientY,
      )
    }
    // Safari는 핀치를 휠이 아니라 gesture 이벤트로 준다(표준 밖이라 타입이 없다).
    type GestureEvent = Event & {
      scale: number
      clientX: number
      clientY: number
    }
    let lastGestureScale = 1
    const handleGestureStart = (event: Event) => {
      event.preventDefault()
      lastGestureScale = 1
    }
    const handleGestureChange = (event: Event) => {
      event.preventDefault()
      const gesture = event as GestureEvent
      zoomAt(gesture.scale / lastGestureScale, gesture.clientX, gesture.clientY)
      lastGestureScale = gesture.scale
    }
    canvas.addEventListener('wheel', handleWheel, { passive: false })
    canvas.addEventListener('gesturestart', handleGestureStart)
    canvas.addEventListener('gesturechange', handleGestureChange)
    return () => {
      canvas.removeEventListener('wheel', handleWheel)
      canvas.removeEventListener('gesturestart', handleGestureStart)
      canvas.removeEventListener('gesturechange', handleGestureChange)
    }
  }, [])

  const indexById = new Map(
    graph.nodes.map((node, index) => [node.name, index]),
  )

  function zoomBy(delta: number) {
    setTransform((current) => ({
      ...current,
      scale: Math.min(
        ZOOM_RANGE.max,
        Math.max(ZOOM_RANGE.min, current.scale + delta),
      ),
    }))
  }

  function handlePointerDown(event: React.PointerEvent) {
    movedRef.current = false
    dragRef.current = {
      startX: event.clientX,
      startY: event.clientY,
      originX: transform.x,
      originY: transform.y,
    }
  }

  function handlePointerMove(event: React.PointerEvent) {
    const drag = dragRef.current
    if (!drag) return
    const dx = event.clientX - drag.startX
    const dy = event.clientY - drag.startY
    if (Math.abs(dx) + Math.abs(dy) > 4) movedRef.current = true
    setTransform((current) => ({
      ...current,
      x: drag.originX + dx,
      y: drag.originY + dy,
    }))
  }

  function handleBackgroundClick() {
    if (movedRef.current) {
      movedRef.current = false
      return
    }
    onSelect(null)
  }

  // view 교체 직후 한 렌더는 positions가 이전 길이일 수 있다 — 중앙 폴백으로 방어.
  function positionAt(index: number) {
    return positions[index] ?? { x: LAYOUT.width / 2, y: LAYOUT.height / 2 }
  }

  function directionCurveOf(direction: GraphDirection, edge: GraphEdge) {
    const endpoint = (name: string) => {
      const index = indexById.get(name) ?? 0
      return avatarCenter(graph.nodes[index], positionAt(index))
    }
    return directionCurve(
      endpoint(direction.from),
      endpoint(direction.to),
      edge.directions.length > 1 ? CURVE_BEND : 0,
    )
  }

  // 노드 드래그 = 시뮬레이션 재가열(force 효과) — 이동량 임계 미만이면 클릭(선택)이다.
  function handleNodePointerDown(
    event: React.PointerEvent<HTMLButtonElement>,
    index: number,
  ) {
    event.stopPropagation()
    const simNode = simNodesRef.current[index]
    if (!simNode) return
    event.currentTarget.setPointerCapture?.(event.pointerId)
    nodeDragRef.current = {
      index,
      startX: event.clientX,
      startY: event.clientY,
      originX: simNode.x ?? 0,
      originY: simNode.y ?? 0,
      moved: false,
    }
  }

  function handleNodePointerMove(event: React.PointerEvent<HTMLButtonElement>) {
    const drag = nodeDragRef.current
    const simulation = simRef.current
    if (!drag || !simulation) return
    const dx = (event.clientX - drag.startX) / transform.scale
    const dy = (event.clientY - drag.startY) / transform.scale
    if (!drag.moved && Math.abs(dx) + Math.abs(dy) > 4) {
      drag.moved = true
      simulation.alphaTarget(0.3)
      if (simulation.alpha() < 0.3) simulation.alpha(0.3)
    }
    if (!drag.moved) return
    const simNode = simNodesRef.current[drag.index]
    if (!simNode) return
    simNode.fx = drag.originX + dx
    simNode.fy = drag.originY + dy
    runLoopRef.current()
  }

  function handleNodePointerUp() {
    const drag = nodeDragRef.current
    if (!drag) return
    const simNode = simNodesRef.current[drag.index]
    if (simNode) {
      simNode.fx = null
      simNode.fy = null
    }
    simRef.current?.alphaTarget(0)
    if (drag.moved) suppressClickRef.current = true
    nodeDragRef.current = null
  }

  function handleNodeKeyDown(event: React.KeyboardEvent, index: number) {
    const step =
      event.key === 'ArrowRight' || event.key === 'ArrowDown'
        ? 1
        : event.key === 'ArrowLeft' || event.key === 'ArrowUp'
          ? -1
          : 0
    if (step === 0) return
    event.preventDefault()
    const next = (index + step + graph.nodes.length) % graph.nodes.length
    setFocusIndex(next)
    nodeRefs.current[next]?.focus()
  }

  return (
    <div
      // 배경 클릭 해제는 마우스 보조 수단 — 키보드는 선택 대상 재클릭(Enter) 토글이 담당한다.
      role="presentation"
      ref={canvasRef}
      className={`bg-body relative touch-none overflow-hidden rounded-lg ${className ?? ''}`}
      data-testid="graph-canvas"
      onClick={handleBackgroundClick}
      onPointerDown={handlePointerDown}
      onPointerMove={handlePointerMove}
      onPointerUp={() => (dragRef.current = null)}
      onPointerLeave={() => (dragRef.current = null)}
    >
      <div
        className="absolute top-0 left-0"
        style={{
          width: LAYOUT.width,
          height: LAYOUT.height,
          transform: `translate(${transform.x}px, ${transform.y}px) scale(${transform.scale})`,
          transformOrigin: '0 0',
        }}
      >
        <svg
          width={LAYOUT.width}
          height={LAYOUT.height}
          className="absolute inset-0"
          aria-hidden="true"
        >
          {graph.edges.map((edge, index) => {
            const source = positionAt(indexById.get(edge.source) ?? 0)
            const target = positionAt(indexById.get(edge.target) ?? 0)
            const isSelected =
              selection?.kind === 'edge' && selection.index === index
            return (
              <g key={index}>
                {/* 평소에는 무방향 선 하나다(§3.2). 선을 누르면 방향마다 화살표 곡선으로 펼쳐
                    반대 방향의 관계도 보인다. 색은 payload의 관계 유형 색, 모양은 감정 선 종류다. */}
                {isSelected ? (
                  edge.directions.map((direction) => {
                    const curve = directionCurveOf(direction, edge)
                    const tone =
                      direction.color === undefined ? 'stroke-border' : ''
                    return (
                      <g key={direction.from} data-direction={direction.from}>
                        <path
                          d={curvePath(curve, direction.line)}
                          data-line={direction.line}
                          fill="none"
                          stroke={direction.color}
                          strokeDasharray={LINE_DASH[direction.line]}
                          strokeLinecap={
                            direction.line === 'dotted' ? 'round' : undefined
                          }
                          className={tone}
                          strokeWidth={2.5}
                        />
                        <path
                          d={arrowHeadPath(curve)}
                          fill={direction.color}
                          className={
                            direction.color === undefined ? 'fill-border' : ''
                          }
                        />
                      </g>
                    )
                  })
                ) : (
                  <path
                    d={edgePath(source, target, edge.line)}
                    data-line={edge.line}
                    fill="none"
                    stroke={edge.color}
                    strokeDasharray={LINE_DASH[edge.line]}
                    strokeLinecap={edge.line === 'dotted' ? 'round' : undefined}
                    className={`${edge.color === undefined ? 'stroke-border' : ''} ${
                      isEdgeDimmed(graph, selection, index) ? 'opacity-35' : ''
                    }`}
                    strokeWidth={1.5}
                  />
                )}
                {/* 마우스용 히트 라인 — 시안 "선을 누르면"의 직접 충족. 키보드는 라벨 칩이 진다. */}
                <line
                  x1={source.x}
                  y1={source.y}
                  x2={target.x}
                  y2={target.y}
                  stroke="transparent"
                  strokeWidth={14}
                  style={{ pointerEvents: 'stroke', cursor: 'pointer' }}
                  onClick={(event) => {
                    event.stopPropagation()
                    onSelect({ kind: 'edge', index })
                  }}
                />
              </g>
            )
          })}
        </svg>
        {graph.edges.flatMap((edge, index) => {
          const source = positionAt(indexById.get(edge.source) ?? 0)
          const target = positionAt(indexById.get(edge.target) ?? 0)
          const handleClick = (event: React.MouseEvent) => {
            event.stopPropagation()
            onSelect({ kind: 'edge', index })
          }
          const chipClass =
            'border-border bg-surface absolute -translate-x-1/2 -translate-y-1/2 rounded-full border px-2 py-0.5 text-xs'
          const isSelected =
            selection?.kind === 'edge' && selection.index === index
          if (!isSelected) {
            return [
              <button
                key={index}
                type="button"
                // 같은 라벨(동료 등)이 여러 선에 걸린다 — 어느 두 사람의 선인지까지 이름에 싣는다.
                aria-label={`${edge.source} ↔ ${edge.target}: ${edge.label}`}
                onClick={handleClick}
                className={`${chipClass} text-secondary ${
                  isEdgeDimmed(graph, selection, index) ? 'opacity-35' : ''
                }`}
                style={{
                  left: (source.x + target.x) / 2,
                  top: (source.y + target.y) / 2,
                }}
              >
                {edge.label}
              </button>,
            ]
          }
          // 펼친 곡선마다 그 방향의 라벨을 곡선 가운데에 건다. 첫 칩은 묶인 선의 칩과 key가 같아
          // 같은 버튼이 자리만 옮긴다 — 키보드로 펼쳐도 초점이 남는다.
          return edge.directions.map((direction, order) => {
            const curve = directionCurveOf(direction, edge)
            return (
              <button
                key={order === 0 ? index : `${index}-${order}`}
                type="button"
                aria-label={`${direction.from} → ${direction.to}: ${direction.label}`}
                onClick={handleClick}
                className={`${chipClass} text-primary font-medium`}
                style={{
                  left: curve.middle.x,
                  top: curve.middle.y,
                  borderColor: direction.color,
                }}
              >
                {direction.label}
              </button>
            )
          })
        })}
        {graph.nodes.map((node, index) => {
          const relations = relationSentences(graph, node)
          const isSelected =
            selection?.kind === 'node' && selection.id === node.name
          // 엣지 선택의 양끝도 링을 받는다(SPEC §2 — "정상+링") — 눌림 상태는 노드 선택만.
          const selectedEdge =
            selection?.kind === 'edge'
              ? graph.edges[selection.index]
              : undefined
          const isEdgeEndpoint =
            selectedEdge !== undefined &&
            (selectedEdge.source === node.name ||
              selectedEdge.target === node.name)
          return (
            <button
              key={node.name}
              type="button"
              ref={(element) => {
                nodeRefs.current[index] = element
              }}
              tabIndex={index === focusIndex ? 0 : -1}
              onFocus={() => setFocusIndex(index)}
              onKeyDown={(event) => handleNodeKeyDown(event, index)}
              onPointerDown={(event) => handleNodePointerDown(event, index)}
              onPointerMove={handleNodePointerMove}
              onPointerUp={handleNodePointerUp}
              onPointerCancel={handleNodePointerUp}
              onClick={(event) => {
                event.stopPropagation()
                if (suppressClickRef.current) {
                  suppressClickRef.current = false
                  return
                }
                onSelect({ kind: 'node', id: node.name })
              }}
              aria-pressed={isSelected}
              aria-label={
                relations.length > 0
                  ? `${node.name} — ${relations.join(', ')}`
                  : node.name
              }
              className={`absolute w-28 -translate-x-1/2 -translate-y-1/2 ${
                isNodeDimmed(graph, selection, node.name) ? 'opacity-35' : ''
              }`}
              style={{ left: positionAt(index).x, top: positionAt(index).y }}
            >
              <NodeFigure node={node} selected={isSelected || isEdgeEndpoint} />
            </button>
          )
        })}
      </div>
      <div
        role="presentation"
        className="absolute right-2 bottom-2 flex gap-1"
        onClick={(event) => event.stopPropagation()}
      >
        <Button
          label={t('guide.graph.zoomIn')}
          variant="secondary"
          onClick={() => zoomBy(0.25)}
        />
        <Button
          label={t('guide.graph.zoomOut')}
          variant="secondary"
          onClick={() => zoomBy(-0.25)}
        />
        <Button
          label={t('guide.graph.zoomReset')}
          variant="secondary"
          onClick={() => setTransform({ x: 0, y: 0, scale: 1 })}
        />
      </div>
    </div>
  )
}

/** 상세 접기·펼치기 — 펼쳐 있으면 아래(접기), 접혀 있으면 위(펼치기)를 가리킨다. */
function ChevronIcon({ up }: { up: boolean }) {
  return (
    <svg viewBox="0 0 24 24" width={20} height={20} fill="none" aria-hidden>
      <path
        d={up ? 'M6 15l6-6 6 6' : 'M6 9l6 6 6-6'}
        stroke="currentColor"
        strokeWidth={2}
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  )
}

const detailChip =
  'bg-brand-coral-soft text-brand-coral rounded-full px-3 py-1 text-[13px] font-medium'
/** 상세 안의 소제목 — 인물의 부가 항목 제목과 관계의 방향 줄이 같은 자리다. */
const detailLabel =
  'text-brand-coral text-[13px] leading-5 font-bold tracking-[0.4px]'
const detailBody = 'text-primary text-[15px] leading-relaxed'

/**
 * 선택 상세 — 인물(852:471)/관계(852:539) 겸용. 빈 값은 줄을 생략한다(케이스 13).
 *
 * 머리부(사진 옆 이름 · 칩)와 본문을 구분선 하나로 가른다. 본문은 본문색, 소제목과 칩만
 * 코랄이다 — 전부 회색이던 때에는 어디가 제목이고 어디가 내용인지 한눈에 갈리지 않았다.
 */
function DetailPanel({
  graph,
  resolved,
  className,
  collapsible = false,
}: {
  graph: Graph
  resolved: ResolvedSelection
  className?: string
  /** 전체화면 하단 카드 — 머리부만 남기고 접어 그래프를 넓게 본다. */
  collapsible?: boolean
}) {
  const { t } = useTranslation()
  const [isCollapsed, setIsCollapsed] = useState(false)
  const toggle = collapsible ? (
    <span className="ml-auto shrink-0">
      <Button
        label={t(
          isCollapsed
            ? 'guide.graph.detailExpand'
            : 'guide.graph.detailCollapse',
        )}
        icon={<ChevronIcon up={isCollapsed} />}
        isIconOnly
        variant="ghost"
        size="sm"
        onClick={() => setIsCollapsed((prev) => !prev)}
      />
    </span>
  ) : null
  const panelClass = `border-border bg-surface flex flex-col items-start gap-3 rounded-lg border p-4 ${className ?? ''}`
  const headDivider = 'border-border border-b pb-3.5'

  if (resolved.kind === 'node') {
    const { node } = resolved
    // 머리부 아래에 올 것이 없으면 구분선도 서지 않는다.
    const hasBody =
      !isCollapsed &&
      (Boolean(node.description) || node.subDescription.length > 0)
    return (
      <div className={panelClass}>
        <div
          className={`flex w-full flex-col gap-3 ${hasBody ? headDivider : ''}`}
        >
          <div className="flex w-full items-center gap-3">
            <GraphAvatar node={node} className="size-14 text-[17px]" />
            <div className="flex min-w-0 flex-col gap-0.5">
              <p className="text-primary text-xl font-bold">{node.name}</p>
              {aliasOf(node) ? (
                <p className="text-secondary text-[13px] leading-5">
                  {aliasOf(node)}
                </p>
              ) : null}
            </div>
            {toggle}
          </div>
          {!isCollapsed && node.groupTag.length > 0 ? (
            <ul className="flex flex-wrap gap-1.5">
              {node.groupTag.map((group) => (
                <li key={group} className={detailChip}>
                  {group}
                </li>
              ))}
            </ul>
          ) : null}
        </div>
        {hasBody && node.description ? (
          <Markdown text={node.description} className={detailBody} />
        ) : null}
        {hasBody && node.subDescription.length > 0 ? (
          <dl className="mt-1 flex w-full flex-col gap-3.5">
            {node.subDescription.map((item, index) => (
              <div key={index} className="flex flex-col gap-0.5">
                <dt className={detailLabel}>{item.title}</dt>
                <dd className={detailBody}>
                  <Markdown text={item.content} />
                </dd>
              </div>
            ))}
          </dl>
        ) : null}
      </div>
    )
  }

  const { edge } = resolved
  const source = graph.nodes.find((node) => node.name === edge.source)
  const target = graph.nodes.find((node) => node.name === edge.target)
  return (
    <div className={panelClass}>
      <div
        className={`flex w-full items-center gap-3 ${isCollapsed ? '' : headDivider}`}
      >
        <span className="flex shrink-0">
          {source ? (
            <GraphAvatar node={source} className="size-10 text-sm" />
          ) : null}
          {target ? (
            <GraphAvatar node={target} className="-ml-2 size-10 text-sm" />
          ) : null}
        </span>
        {/* 사진 옆에 서므로 인물 이름보다 한 단 작다 — 두 이름이 한 줄에 들어가야 한다. */}
        <p className="text-primary min-w-0 text-[17px] leading-6 font-bold">
          {edge.source} ↔ {edge.target}
        </p>
        {toggle}
      </div>
      {/* 계약의 방향 간선 그대로 — 한쪽만 온 관계는 그 방향 하나만 선다. */}
      {(isCollapsed ? [] : edge.directions).map((direction) => (
        <div key={direction.from} className="flex w-full flex-col gap-2">
          <p className={detailLabel}>
            {direction.from} → {direction.to}
          </p>
          <ul className="flex flex-wrap gap-1.5">
            {direction.relation.tag.map((tag) => (
              <li key={tag} className={detailChip}>
                {tag}
              </li>
            ))}
          </ul>
          {direction.relation.description ? (
            <Markdown
              text={direction.relation.description}
              className={detailBody}
            />
          ) : null}
        </div>
      ))}
    </div>
  )
}

/**
 * 카드 하단 범례(852:493) — 관계 유형(선 색)과 감정 선(선 모양). 둘 다 payload가 간선에서 뽑아
 * 준 값이라 간선이 없으면 정당하게 비고, 빈 묶음은 세우지 않는다.
 */
function Legend({ graph }: { graph: Graph }) {
  const { t } = useTranslation()
  if (graph.relationType.length === 0 && graph.relationLine.length === 0) {
    return null
  }
  const groupLabel = 'text-secondary text-[15px] font-medium tracking-[0.18px]'
  return (
    <div className="border-border flex flex-wrap items-center gap-x-6 gap-y-2 border-t pt-4">
      {graph.relationType.length > 0 ? (
        <div className="flex flex-wrap items-center gap-4">
          <span className={groupLabel}>{t('guide.graph.legend')}</span>
          {graph.relationType.map((type) => (
            <span key={type.name} className="flex items-center gap-1.5">
              <span
                aria-hidden
                className="h-[3px] w-[18px] rounded-[2px]"
                style={{ backgroundColor: type.color }}
              />
              <span className="text-secondary text-[15px] font-medium">
                {type.name}
              </span>
            </span>
          ))}
        </div>
      ) : null}
      {graph.relationLine.length > 0 ? (
        <div className="flex flex-wrap items-center gap-4">
          <span className={groupLabel}>{t('guide.graph.legendLine')}</span>
          {graph.relationLine.map((line) => (
            <span key={line.name} className="flex items-center gap-1.5">
              <svg
                width={36}
                height={10}
                aria-hidden="true"
                className="stroke-secondary"
              >
                <path
                  d={edgePath({ x: 0, y: 5 }, { x: 36, y: 5 }, line.type)}
                  fill="none"
                  strokeWidth={1.5}
                  strokeDasharray={LINE_DASH[line.type]}
                  strokeLinecap={line.type === 'dotted' ? 'round' : undefined}
                />
              </svg>
              <span className="text-secondary text-[15px] font-medium">
                {line.name}
              </span>
            </span>
          ))}
        </div>
      ) : null}
    </div>
  )
}

/** 이름 아래 한 줄 부제 — 별칭이 이름과 같으면(별칭이 따로 없는 인물) 되풀이하지 않는다. */
function aliasOf(node: GraphNode): string | null {
  return node.alias && node.alias !== node.name ? node.alias : null
}

/** 원형 아바타 — 이미지 또는 이니셜칩. 로드 실패는 그 아바타만 칩으로 강등한다(SD-3). */
function GraphAvatar({
  node,
  className,
}: {
  node: GraphNode
  className: string
}) {
  const [imageFailed, setImageFailed] = useState(false)
  const imageUrl = imageUrlOf(node)

  if (imageUrl !== null && !imageFailed) {
    return (
      <img
        src={imageUrl}
        alt=""
        // 노드를 끌 때 브라우저가 사진을 집어 끌지 않게 한다 — 끌리는 것은 노드여야 한다.
        draggable={false}
        onError={() => setImageFailed(true)}
        className={`border-border shrink-0 rounded-full border object-cover ${className}`}
      />
    )
  }
  return (
    <span
      aria-hidden="true"
      className={`text-on-accent font-heading flex shrink-0 items-center justify-center rounded-full ${
        node.color === undefined ? nodeHueClass(node.name) : ''
      } ${className}`}
      style={
        node.color === undefined ? undefined : { backgroundColor: node.color }
      }
    >
      {[...node.name][0]}
    </span>
  )
}

/** 그래프 노드 본체 — 아바타 64 + 이름 + 부제(시안 노드 규격). 선택 시 accent 링. */
function NodeFigure({
  node,
  ariaLabel,
  selected,
}: {
  node: GraphNode
  ariaLabel?: string
  selected?: boolean
}) {
  return (
    <span className="flex flex-col items-center gap-1" aria-label={ariaLabel}>
      <GraphAvatar
        node={node}
        className={`size-16 text-xl ${
          selected ? 'ring-accent ring-2 ring-offset-2' : ''
        }`}
      />
      <span className="text-primary text-sm font-bold">{node.name}</span>
      {aliasOf(node) ? (
        <span className="text-secondary text-xs">{aliasOf(node)}</span>
      ) : null}
    </span>
  )
}
