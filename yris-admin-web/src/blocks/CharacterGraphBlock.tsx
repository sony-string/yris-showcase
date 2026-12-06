import { useEffect, useRef, useState } from 'react'
import {
  forceCenter,
  forceCollide,
  forceLink,
  forceManyBody,
  forceSimulation,
  type Simulation,
  type SimulationNodeDatum,
} from 'd3-force'
import { Button } from '@astryxdesign/core/Button'
import { useMediaQuery } from '@astryxdesign/core/hooks'
import type { z } from 'zod'
import type { characterGraphSchema } from '@/schemas/guide-blocks'

/**
 * 인물 관계도 (FDH-119 · 블록 02) — 자체 SVG+HTML 하이브리드(스파이크 선정 — SPEC §3.1).
 *
 * 엣지는 SVG 레이어, 노드는 HTML `<button>`이다 — 노드가 DOM 요소라 키보드 초점·스크린리더가
 * 네이티브로 성립한다(LD-12 하드 요건. canvas 기반 라이브러리는 이 지점에서 탈락했다).
 * payload의 노드·엣지 **전량**을 그린다 — reveal·회차 필터 코드 경로 자체가 없다(C-1은
 * payload 생산 시점에 끝났다 — ai-pipeline §6.11).
 *
 * 선택 인터랙션(SPEC §2 — 시안 852:436·852:504·852:572): 노드/엣지 배타 1개 선택 →
 * 비관련 35% 디밍 + 상세(데스크톱 우측 패널 · 비-데스크톱 그래프 아래 · 전체화면 하단 시트).
 * 선택 참조는 매 렌더 view 조회로 해소한다 — 조회 실패 = 해제(§8).
 *
 * 좌표는 결정적 원형 배치다. 1차 작품 규모(인물 수 명~십수 명)에서 물리 시뮬레이션이 풀어 줄
 * 복잡도가 없다. ponytail: 원형 배치 O(n), 수십+ 노드에서 겹침 발생 시 d3-force 도입이 업그레이드 경로.
 */

type CharacterGraphView = z.infer<typeof characterGraphSchema>
type GraphNode = CharacterGraphView['nodes'][number]
type GraphEdge = CharacterGraphView['edges'][number]
type GraphSelection =
  { kind: 'node'; id: string } | { kind: 'edge'; index: number } | null
type ResolvedSelection =
  { kind: 'node'; node: GraphNode } | { kind: 'edge'; edge: GraphEdge }

const LAYOUT = { width: 800, height: 520, radius: 190 }

type SimNode = SimulationNodeDatum & { id: string }

/**
 * 이름칩 배경 hue — 노드 등장 순 순환 배정(시안의 인물별 파스텔 원 + 흰 이니셜 정합).
 * 의미 없는 구분색이다 — 입력(노드 순서)이 같으면 색이 같고, 이웃 인덱스는 항상 다른 색이다
 * (id 해시는 인접 충돌을 제어할 수 없어 버렸다 — 프리렌/페른이 같은 색으로 실측됨).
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

function nodeHueClass(view: CharacterGraphView, id: string): string {
  const index = view.nodes.findIndex((node) => node.id === id)
  return NODE_HUE_CLASSES[(index < 0 ? 0 : index) % NODE_HUE_CLASSES.length]
}

/**
 * 관계 유형 → 색은 등장 순 팔레트 순환 — 의미 매핑 아님(유형 어휘는 payload 자유·언어 중립).
 * Astryx가 Tailwind에 노출하는 hue 유틸 이름은 `<hue>-ring`(보더 채도)·`<hue>-subtle`(배경
 * 틴트)·`<hue>-vivid`(텍스트)다 — `border-<hue>` 같은 원시 토큰명은 유틸을 만들지 않는다.
 */
const EDGE_TYPE_STYLES = [
  {
    stroke: 'stroke-blue-ring',
    swatch: 'bg-blue-ring',
    chip: 'bg-blue-subtle text-blue-vivid',
  },
  {
    stroke: 'stroke-red-ring',
    swatch: 'bg-red-ring',
    chip: 'bg-red-subtle text-red-vivid',
  },
  {
    stroke: 'stroke-purple-ring',
    swatch: 'bg-purple-ring',
    chip: 'bg-purple-subtle text-purple-vivid',
  },
  {
    stroke: 'stroke-orange-ring',
    swatch: 'bg-orange-ring',
    chip: 'bg-orange-subtle text-orange-vivid',
  },
]

function uniqueEdgeTypes(view: CharacterGraphView): string[] {
  return [
    ...new Set(
      view.edges
        .map((edge) => edge.type)
        .filter((type): type is string => type !== undefined),
    ),
  ]
}

function edgeTypeStyle(types: string[], type: string | undefined) {
  if (type === undefined) return null
  return EDGE_TYPE_STYLES[types.indexOf(type) % EDGE_TYPE_STYLES.length]
}

/** index 기반 원형 배치 — 입력이 같으면 좌표가 같다(테스트 가능성·SSR 무관 결정성). */
function nodePositions(count: number): { x: number; y: number }[] {
  const cx = LAYOUT.width / 2
  const cy = LAYOUT.height / 2
  if (count <= 1) return [{ x: cx, y: cy }]
  return Array.from({ length: count }, (_, index) => {
    const angle = (index / count) * 2 * Math.PI - Math.PI / 2
    return {
      x: cx + LAYOUT.radius * Math.cos(angle),
      y: cy + LAYOUT.radius * Math.sin(angle),
    }
  })
}

/** 초점 노드의 관계를 보조기술이 읽을 문장으로 — 라벨·이름은 view 원문 그대로(재해석 없음). */
function relationSentences(
  view: CharacterGraphView,
  node: GraphNode,
): string[] {
  const names = new Map(view.nodes.map((item) => [item.id, item.name]))
  return view.edges
    .filter((edge) => edge.source === node.id || edge.target === node.id)
    .map((edge) => {
      const otherId = edge.source === node.id ? edge.target : edge.source
      return `${edge.label}: ${names.get(otherId) ?? otherId}`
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
  view: CharacterGraphView,
  selection: GraphSelection,
): ResolvedSelection | null {
  if (!selection) return null
  if (selection.kind === 'node') {
    const node = view.nodes.find((item) => item.id === selection.id)
    return node ? { kind: 'node', node } : null
  }
  const edge = view.edges[selection.index]
  return edge ? { kind: 'edge', edge } : null
}

/** 노드 선택 = 인접만 정상, 엣지 선택 = 양끝만 정상 — 나머지 35% 디밍(SPEC §2). */
function isNodeDimmed(
  view: CharacterGraphView,
  selection: GraphSelection,
  nodeId: string,
): boolean {
  if (!selection) return false
  if (selection.kind === 'node') {
    if (selection.id === nodeId) return false
    return !view.edges.some(
      (edge) =>
        (edge.source === selection.id && edge.target === nodeId) ||
        (edge.target === selection.id && edge.source === nodeId),
    )
  }
  const edge = view.edges[selection.index]
  if (!edge) return false
  return edge.source !== nodeId && edge.target !== nodeId
}

function isEdgeDimmed(
  view: CharacterGraphView,
  selection: GraphSelection,
  index: number,
): boolean {
  if (!selection) return false
  if (selection.kind === 'edge') return selection.index !== index
  const edge = view.edges[index]
  return edge.source !== selection.id && edge.target !== selection.id
}

export function CharacterGraphBlock({ view }: { view: CharacterGraphView }) {
  // 데스크톱(1024+)은 인라인 뷰가 정본이라 전체화면 트리거를 두지 않는다(2026-07-30 확정).
  // 768 실측 결과 인라인 가용폭(~720px)로 충분하되 확대 여지가 유효해 태블릿은 유지한다(§3.1).
  const isDesktop = useMediaQuery('(min-width: 1024px)')
  const [isFullscreen, setIsFullscreen] = useState(false)
  const [selection, setSelection] = useState<GraphSelection>(null)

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
  if (view.nodes.length === 1) {
    return (
      <div className="border-border bg-surface flex justify-center rounded-md border p-6">
        <NodeFigure
          view={view}
          node={view.nodes[0]}
          ariaLabel={view.nodes[0].name}
        />
      </div>
    )
  }

  const resolved = resolveSelection(view, selection)
  const legendTypes = uniqueEdgeTypes(view)

  function handleSelect(next: GraphSelection) {
    setSelection((prev) => (sameSelection(prev, next) ? null : next))
  }

  return (
    <div className="flex flex-col gap-4">
      <p className="text-secondary -mt-2 text-xs">
        {
          '인물을 누르면 관계된 인물만 남고, 선을 누르면 두 사람의 관계 설명이 열립니다.'
        }
      </p>
      {isDesktop ? null : (
        <div className="self-end">
          <Button
            label={'관계도 전체화면'}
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
          view={view}
          selection={selection}
          onSelect={handleSelect}
          className={isDesktop ? 'h-[520px] min-w-0 flex-1' : 'h-96'}
        />
        {resolved ? (
          <DetailPanel
            view={view}
            resolved={resolved}
            className={isDesktop ? 'w-80 shrink-0' : ''}
          />
        ) : null}
      </div>
      {legendTypes.length > 0 ? <Legend types={legendTypes} /> : null}
      {isFullscreen ? (
        <div
          role="dialog"
          aria-modal="true"
          aria-label={'인물 관계도'}
          className="bg-surface fixed inset-0 z-50 flex flex-col gap-2 p-4"
        >
          <div className="self-end">
            <Button
              label={'닫기'}
              variant="secondary"
              onClick={() => setIsFullscreen(false)}
            />
          </div>
          <GraphCanvas
            view={view}
            selection={selection}
            onSelect={handleSelect}
            className="min-h-0 flex-1"
          />
          {legendTypes.length > 0 ? <Legend types={legendTypes} /> : null}
          {resolved ? <DetailPanel view={view} resolved={resolved} /> : null}
        </div>
      ) : null}
    </div>
  )
}

function GraphCanvas({
  view,
  selection,
  onSelect,
  className,
}: {
  view: CharacterGraphView
  selection: GraphSelection
  onSelect: (next: GraphSelection) => void
  className?: string
}) {
  const [transform, setTransform] = useState({ x: 0, y: 0, scale: 1 })
  const [focusIndex, setFocusIndex] = useState(0)
  const nodeRefs = useRef<(HTMLButtonElement | null)[]>([])
  const dragRef = useRef<{
    startX: number
    startY: number
    originX: number
    originY: number
  } | null>(null)
  // 팬 드래그 직후의 click은 배경 클릭 해제(SPEC §2)로 오인하지 않는다.
  const movedRef = useRef(false)

  // 물리 배치(§3.1 승격) — 결정적 원형에서 출발해 d3-force가 수렴한다(입력 동일 → 좌표 동일).
  const [positions, setPositions] = useState(() =>
    nodePositions(view.nodes.length),
  )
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
    const initial = nodePositions(view.nodes.length)
    const simNodes: SimNode[] = view.nodes.map((node, index) => ({
      id: node.id,
      x: initial[index].x,
      y: initial[index].y,
    }))
    const ids = new Set(view.nodes.map((node) => node.id))
    const links = view.edges
      .filter((edge) => ids.has(edge.source) && ids.has(edge.target))
      .map((edge) => ({ source: edge.source, target: edge.target }))
    const simulation = forceSimulation(simNodes)
      .force(
        'link',
        forceLink<SimNode, { source: string; target: string }>(links)
          .id((node) => node.id)
          .distance(150)
          .strength(0.6),
      )
      .force('charge', forceManyBody().strength(-550))
      .force('center', forceCenter(LAYOUT.width / 2, LAYOUT.height / 2))
      .force('collide', forceCollide(70))
      .alphaDecay(0.05)
      .stop()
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
        current.tick()
        for (const node of simNodesRef.current) {
          // 경계 클램프 — 라벨(아래 ~40px)까지 캔버스 안에 머문다.
          node.x = Math.min(LAYOUT.width - 70, Math.max(70, node.x ?? 0))
          node.y = Math.min(LAYOUT.height - 100, Math.max(50, node.y ?? 0))
        }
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
  }, [view])

  const indexById = new Map(view.nodes.map((node, index) => [node.id, index]))
  const edgeTypes = uniqueEdgeTypes(view)

  function zoomBy(delta: number) {
    setTransform((current) => ({
      ...current,
      scale: Math.min(2.5, Math.max(0.5, current.scale + delta)),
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
    const next = (index + step + view.nodes.length) % view.nodes.length
    setFocusIndex(next)
    nodeRefs.current[next]?.focus()
  }

  return (
    <div
      // 배경 클릭 해제는 마우스 보조 수단 — 키보드는 선택 대상 재클릭(Enter) 토글이 담당한다.
      role="presentation"
      className={`bg-body relative touch-none overflow-hidden rounded-lg ${className ?? ''}`}
      data-testid="graph-canvas"
      onClick={handleBackgroundClick}
      onPointerDown={handlePointerDown}
      onPointerMove={handlePointerMove}
      onPointerUp={() => (dragRef.current = null)}
      onPointerLeave={() => (dragRef.current = null)}
      onWheel={(event) => zoomBy(event.deltaY < 0 ? 0.15 : -0.15)}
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
          {view.edges.map((edge, index) => {
            const source = positionAt(indexById.get(edge.source) ?? 0)
            const target = positionAt(indexById.get(edge.target) ?? 0)
            const isSelected =
              selection?.kind === 'edge' && selection.index === index
            const strokeClass =
              edgeTypeStyle(edgeTypes, edge.type)?.stroke ?? 'stroke-border'
            return (
              <g key={index}>
                {/* 시각 화살표는 그리지 않는다 — 시안 무방향 선(§3.2). */}
                <line
                  x1={source.x}
                  y1={source.y}
                  x2={target.x}
                  y2={target.y}
                  className={`${strokeClass} ${
                    isEdgeDimmed(view, selection, index) ? 'opacity-35' : ''
                  }`}
                  strokeWidth={isSelected ? 3 : 1.5}
                />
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
        {view.edges.map((edge, index) => {
          const source = positionAt(indexById.get(edge.source) ?? 0)
          const target = positionAt(indexById.get(edge.target) ?? 0)
          return (
            <button
              key={index}
              type="button"
              onClick={(event) => {
                event.stopPropagation()
                onSelect({ kind: 'edge', index })
              }}
              className={`border-border bg-surface text-secondary absolute -translate-x-1/2 -translate-y-1/2 rounded-full border px-2 py-0.5 text-xs ${
                isEdgeDimmed(view, selection, index) ? 'opacity-35' : ''
              }`}
              style={{
                left: (source.x + target.x) / 2,
                top: (source.y + target.y) / 2,
              }}
            >
              {edge.label}
            </button>
          )
        })}
        {view.nodes.map((node, index) => {
          const relations = relationSentences(view, node)
          const isSelected =
            selection?.kind === 'node' && selection.id === node.id
          // 엣지 선택의 양끝도 링을 받는다(SPEC §2 — "정상+링") — 눌림 상태는 노드 선택만.
          const selectedEdge =
            selection?.kind === 'edge' ? view.edges[selection.index] : undefined
          const isEdgeEndpoint =
            selectedEdge !== undefined &&
            (selectedEdge.source === node.id || selectedEdge.target === node.id)
          return (
            <button
              key={node.id}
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
                onSelect({ kind: 'node', id: node.id })
              }}
              aria-pressed={isSelected}
              aria-label={
                relations.length > 0
                  ? `${node.name} — ${relations.join(', ')}`
                  : node.name
              }
              className={`absolute w-28 -translate-x-1/2 -translate-y-1/2 ${
                isNodeDimmed(view, selection, node.id) ? 'opacity-35' : ''
              }`}
              style={{ left: positionAt(index).x, top: positionAt(index).y }}
            >
              <NodeFigure
                view={view}
                node={node}
                selected={isSelected || isEdgeEndpoint}
              />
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
          label={'확대'}
          variant="secondary"
          onClick={() => zoomBy(0.25)}
        />
        <Button
          label={'축소'}
          variant="secondary"
          onClick={() => zoomBy(-0.25)}
        />
        <Button
          label={'원래 크기'}
          variant="secondary"
          onClick={() => setTransform({ x: 0, y: 0, scale: 1 })}
        />
      </div>
    </div>
  )
}

/** 선택 상세 — 인물(852:471)/관계(852:539) 겸용. 없는 필드는 줄을 생략한다(하위호환 — 케이스 13). */
function DetailPanel({
  view,
  resolved,
  className,
}: {
  view: CharacterGraphView
  resolved: ResolvedSelection
  className?: string
}) {
  const panelClass = `border-border bg-surface flex flex-col items-start gap-3 rounded-lg border p-4 ${className ?? ''}`

  if (resolved.kind === 'node') {
    const { node } = resolved
    return (
      <div className={panelClass}>
        <GraphAvatar view={view} node={node} className="size-12 text-[17px]" />
        <p className="text-primary text-[17px] font-bold">{node.name}</p>
        {node.subtitle ? (
          <p className="text-secondary text-xs">{node.subtitle}</p>
        ) : null}
        {node.groups && node.groups.length > 0 ? (
          <ul className="flex flex-wrap gap-1.5">
            {node.groups.map((group) => (
              <li
                key={group}
                className="bg-body text-secondary rounded-full px-3 py-1 text-xs font-medium"
              >
                {group}
              </li>
            ))}
          </ul>
        ) : null}
        {node.description ? (
          <p className="text-secondary text-sm">{node.description}</p>
        ) : null}
        <GraphFacts facts={node.facts} />
      </div>
    )
  }

  const { edge } = resolved
  const source = view.nodes.find((node) => node.id === edge.source)
  const target = view.nodes.find((node) => node.id === edge.target)
  const typeStyle = edgeTypeStyle(uniqueEdgeTypes(view), edge.type)
  return (
    <div className={panelClass}>
      <span className="flex">
        {source ? (
          <GraphAvatar view={view} node={source} className="size-10 text-sm" />
        ) : null}
        {target ? (
          <GraphAvatar
            view={view}
            node={target}
            className="-ml-2 size-10 text-sm"
          />
        ) : null}
      </span>
      <p className="text-primary text-[17px] font-bold">
        {source?.name ?? edge.source} ↔ {target?.name ?? edge.target}
      </p>
      {edge.subtitle ? (
        <p className="text-secondary text-xs">{edge.subtitle}</p>
      ) : null}
      {edge.type ? (
        <span
          className={`rounded-full px-3 py-1 text-xs font-medium ${typeStyle?.chip ?? 'bg-body text-secondary'}`}
        >
          {edge.type}
        </span>
      ) : null}
      {edge.description ? (
        <p className="text-secondary text-sm">{edge.description}</p>
      ) : null}
      <GraphFacts facts={edge.facts} />
    </div>
  )
}

function GraphFacts({ facts }: { facts: GraphNode['facts'] }) {
  if (!facts || facts.length === 0) return null
  return (
    <dl className="flex w-full flex-col gap-2">
      {facts.map((fact) => (
        <div key={fact.label} className="flex flex-col gap-0.5 text-xs">
          <dt className="text-secondary font-medium tracking-[0.18px]">
            {fact.label}
          </dt>
          <dd className="text-secondary">{fact.value}</dd>
        </div>
      ))}
    </dl>
  )
}

/** 카드 하단 관계 유형 범례(852:493) — type 있는 엣지가 하나라도 있을 때만. */
function Legend({ types }: { types: string[] }) {
  return (
    <div className="border-border flex flex-wrap items-center gap-4 border-t pt-4">
      <span className="text-secondary text-xs font-medium tracking-[0.18px]">
        {'관계 유형'}
      </span>
      {types.map((type, index) => (
        <span key={type} className="flex items-center gap-1.5">
          <span
            aria-hidden
            className={`h-[3px] w-[18px] rounded-[2px] ${
              EDGE_TYPE_STYLES[index % EDGE_TYPE_STYLES.length].swatch
            }`}
          />
          <span className="text-secondary text-xs font-medium">{type}</span>
        </span>
      ))}
    </div>
  )
}

/** 원형 아바타 — 이미지 또는 이니셜칩. 로드 실패는 그 아바타만 칩으로 강등한다(SD-3). */
function GraphAvatar({
  view,
  node,
  className,
}: {
  view: CharacterGraphView
  node: GraphNode
  className: string
}) {
  const [imageFailed, setImageFailed] = useState(false)
  const showImage = node.imageUrl !== null && !imageFailed

  if (showImage) {
    return (
      <img
        src={node.imageUrl ?? undefined}
        alt=""
        onError={() => setImageFailed(true)}
        className={`border-border shrink-0 rounded-full border object-cover ${className}`}
      />
    )
  }
  return (
    <span
      aria-hidden="true"
      className={`text-on-accent font-heading flex shrink-0 items-center justify-center rounded-full ${nodeHueClass(view, node.id)} ${className}`}
    >
      {[...node.name][0]}
    </span>
  )
}

/** 그래프 노드 본체 — 아바타 64 + 이름 + 부제(시안 노드 규격). 선택 시 accent 링. */
function NodeFigure({
  view,
  node,
  ariaLabel,
  selected,
}: {
  view: CharacterGraphView
  node: GraphNode
  ariaLabel?: string
  selected?: boolean
}) {
  return (
    <span className="flex flex-col items-center gap-1" aria-label={ariaLabel}>
      <GraphAvatar
        view={view}
        node={node}
        className={`size-16 text-xl ${
          selected ? 'ring-accent ring-2 ring-offset-2' : ''
        }`}
      />
      <span className="text-primary text-sm font-bold">{node.name}</span>
      {node.subtitle ? (
        <span className="text-secondary text-xs">{node.subtitle}</span>
      ) : null}
    </span>
  )
}
