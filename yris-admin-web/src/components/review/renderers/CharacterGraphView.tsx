import {
  useEffect,
  useId,
  useMemo,
  useRef,
  useState,
  type MouseEvent as ReactMouseEvent,
  type PointerEvent as ReactPointerEvent,
} from 'react'
import type { PreviewGraph, PreviewGraphEdge } from './model'
import type { ForceNode } from './force-graph'
import {
  GRAPH_HEIGHT,
  GRAPH_WIDTH,
  NODE_RADIUS,
  clampToCanvas,
  dashPatternOf,
  edgePath,
  initialForceNodes,
  relationPairKey,
  shouldKeepStepping,
  stepForceGraph,
} from './force-graph'
import { MaskedText } from './MaskedText'

/**
 * 인물 관계도 — 사용자 화면과 같은 힘-기반 그래프.
 *
 * 노드는 힘이 잦아들 때까지 스스로 자리를 잡고, 잡은 뒤에는 손으로 끌어 옮길 수 있다. 인물을
 * 누르면 그 인물의 설명과 나가는 관계가, 선을 누르면 두 사람 사이의 관계가 방향별로 펼쳐진다.
 * 바둑판의 빈 자리를 누르거나 Esc를 치면 선택이 풀려 처음 상태로 돌아온다.
 *
 * **값 교정 지목 모드에서는 그래프가 통째로 잠긴다** — 드래그·선택이 지목 클릭과 겹치지 않게
 * 하고, 고칠 카드는 호출부(`BlockView`)가 그래프 아래에 점선 표면으로 세운다.
 */

type Positions = Record<string, { x: number; y: number }>

interface CharacterGraphViewProps {
  graph: PreviewGraph
  isPicking: boolean
}

/** 방향이 둘 다 있는 쌍은 한 선으로 합쳐 그린다 — 선이 겹쳐 보이지 않게. */
function collapseToPairs(edges: PreviewGraphEdge[]): PreviewGraphEdge[] {
  const groups = new Map<string, PreviewGraphEdge[]>()
  for (const edge of edges) {
    const key = relationPairKey(edge.from, edge.to)
    groups.set(key, [...(groups.get(key) ?? []), edge])
  }
  return [...groups.entries()].map(([key, pair]) => {
    const first = pair[0]
    const reverse = pair.find(
      (edge) => edge.from === first.to && edge.to === first.from,
    )
    if (!reverse) return { ...first, id: `pair:${key}` }
    const isSameEmotion = reverse.emotion === first.emotion
    return {
      ...first,
      id: `pair:${key}`,
      line: isSameEmotion ? first.line : 'dashed',
      emotion: isSameEmotion ? first.emotion : '복합',
    }
  })
}

export function CharacterGraphView({
  graph,
  isPicking,
}: CharacterGraphViewProps) {
  const markerId = `relation-arrow-${useId().replace(/:/g, '')}`

  // 인물 이름을 참조 식별자에 쓸 수 없다 — 이름에 공백이 섞이면 `url(#…)`가 공백에서 끊겨
  // 자르기가 적용되지 않고, 원형 대신 사각 원본이 이름 글자 위로 얹힌다. 정의와 사용이 같은
  // 배열을 같은 순서로 돌므로 첨자로 잇는다.
  const avatarClipId = (index: number) => `avatar-${markerId}-${index}`
  const svgRef = useRef<SVGSVGElement>(null)
  const nodesRef = useRef<ForceNode[]>([])
  const frameRef = useRef<number | null>(null)
  const restartRef = useRef<() => void>(() => undefined)
  const dragRef = useRef<{
    name: string
    startX: number
    startY: number
  } | null>(null)
  /** 마지막 포인터 동작이 드래그였나 — 끌어 놓은 뒤의 클릭이 선택으로 새지 않게 막는다. */
  const draggedRef = useRef(false)
  const [positions, setPositions] = useState<Positions>({})
  // 주소가 살아 있지 않은 이미지 — 지워진 원본이나 만료된 주소. 이름 글자 렌더로 되돌린다.
  // 주소로 담으므로 원본이 다시 올라 주소가 바뀌면 저절로 다시 시도한다.
  const [failedImageUrls, setFailedImageUrls] = useState<ReadonlySet<string>>(
    new Set(),
  )
  const [selectedName, setSelectedName] = useState<string | null>(null)
  const [selectedPairKey, setSelectedPairKey] = useState<string | null>(null)
  const [relation, setRelation] = useState<PreviewGraphEdge | null>(null)

  const { nodes, edges } = graph
  // 미선택이면 상세를 비워 둔다 — 빈 곳 클릭으로 풀었을 때 안내로 돌아가는 상태가 눈에 보여야 한다.
  const active = selectedName
    ? (nodes.find((node) => node.name === selectedName) ?? null)
    : null
  const pairEdges = useMemo(() => collapseToPairs(edges), [edges])
  const selectedPairEdges = useMemo(
    () =>
      selectedPairKey
        ? edges.filter(
            (edge) => relationPairKey(edge.from, edge.to) === selectedPairKey,
          )
        : [],
    [edges, selectedPairKey],
  )
  const outgoing = active
    ? edges.filter((edge) => edge.from === active.name)
    : []
  const visibleEdges = selectedPairKey
    ? selectedPairEdges
    : selectedName
      ? edges.filter((edge) => edge.from === selectedName)
      : pairEdges
  const selectedPairNames = new Set(
    selectedPairEdges.flatMap((edge) => [edge.from, edge.to]),
  )
  const relatedNames = new Set(
    selectedName
      ? [
          selectedName,
          ...edges
            .filter((edge) => edge.from === selectedName)
            .map((edge) => edge.to),
        ]
      : [],
  )

  // 힘이 잦아들 때까지만 프레임을 돈다 — 수렴하면 스스로 멈춘다.
  useEffect(() => {
    nodesRef.current = initialForceNodes(nodes)
    setPositions(positionsOf(nodesRef.current))
    let stepCount = 0
    const tick = () => {
      const step = stepForceGraph(nodesRef.current, edges)
      nodesRef.current = step.nodes
      setPositions(positionsOf(step.nodes))
      stepCount += 1
      frameRef.current = shouldKeepStepping(stepCount, step.energy)
        ? requestAnimationFrame(tick)
        : null
    }
    const restart = () => {
      stepCount = 0
      if (frameRef.current !== null) cancelAnimationFrame(frameRef.current)
      frameRef.current = requestAnimationFrame(tick)
    }
    restartRef.current = restart
    restart()
    return () => {
      if (frameRef.current !== null) cancelAnimationFrame(frameRef.current)
    }
  }, [edges, nodes])

  // 선택은 Esc로도 풀린다 — 빈 자리를 찾아 누르지 않고 처음 상태로 돌아올 수 있어야 한다.
  const hasSelection = selectedName !== null || selectedPairKey !== null
  useEffect(() => {
    if (!hasSelection) return
    function escape(event: KeyboardEvent) {
      if (event.key !== 'Escape') return
      setSelectedName(null)
      setSelectedPairKey(null)
      setRelation(null)
    }
    window.addEventListener('keydown', escape)
    return () => window.removeEventListener('keydown', escape)
  }, [hasSelection])

  function clearSelection() {
    setSelectedName(null)
    setSelectedPairKey(null)
    setRelation(null)
  }

  /**
   * 바둑판의 빈 자리 클릭 — 선택을 통째로 푼다.
   *
   * 노드·간선은 `<circle>`·`<path>`가 사건의 대상이 되므로, 대상이 캔버스(`<svg>`) 자신일
   * 때만 빈 자리다. 버블링을 이렇게 갈라 노드·간선 클릭과 겹치지 않는다. 노드를 끌어다 빈
   * 자리에서 손을 떼면 클릭 대상이 캔버스가 되는데, 그 끌기는 선택 해제가 아니다.
   */
  function clickCanvas(event: ReactMouseEvent<SVGSVGElement>) {
    if (event.target !== event.currentTarget) return
    if (draggedRef.current) {
      draggedRef.current = false
      return
    }
    clearSelection()
  }

  function selectPerson(name: string) {
    setSelectedName((current) => (current === name ? null : name))
    setSelectedPairKey(null)
    setRelation(null)
  }

  function selectEdge(edge: PreviewGraphEdge) {
    // 인물을 고르지 않았으면 선은 두 사람 사이 전체를, 골랐으면 그 방향 하나를 연다.
    if (!selectedName) {
      setSelectedPairKey(relationPairKey(edge.from, edge.to))
      setRelation(null)
      return
    }
    setSelectedPairKey(null)
    setRelation(edge)
  }

  function graphPoint(clientX: number, clientY: number) {
    const rect = svgRef.current?.getBoundingClientRect()
    if (!rect || rect.width === 0 || rect.height === 0) return null
    return clampToCanvas({
      x: ((clientX - rect.left) / rect.width) * GRAPH_WIDTH,
      y: ((clientY - rect.top) / rect.height) * GRAPH_HEIGHT,
    })
  }

  function startDrag(event: ReactPointerEvent<SVGGElement>, name: string) {
    if (isPicking) return
    event.preventDefault()
    // jsdom에는 포인터 캡처가 없다 — 있을 때만 잡는다(테스트가 여기서 죽지 않게).
    event.currentTarget.setPointerCapture?.(event.pointerId)
    draggedRef.current = false
    dragRef.current = { name, startX: event.clientX, startY: event.clientY }
    const node = nodesRef.current.find((entry) => entry.name === name)
    if (node) node.isFixed = true
  }

  function moveDrag(event: ReactPointerEvent<SVGSVGElement>) {
    const drag = dragRef.current
    if (!drag) return
    if (
      Math.hypot(event.clientX - drag.startX, event.clientY - drag.startY) > 4
    )
      draggedRef.current = true
    const point = graphPoint(event.clientX, event.clientY)
    if (!point) return
    const node = nodesRef.current.find((entry) => entry.name === drag.name)
    if (!node) return
    node.x = point.x
    node.y = point.y
    node.vx = 0
    node.vy = 0
    setPositions((current) => ({ ...current, [node.name]: point }))
  }

  function endDrag() {
    const drag = dragRef.current
    if (!drag) return
    const node = nodesRef.current.find((entry) => entry.name === drag.name)
    if (node) node.isFixed = false
    dragRef.current = null
    // 손을 뗀 자리에서 남은 노드들이 다시 자리를 잡는다.
    if (draggedRef.current) restartRef.current()
  }

  if (nodes.length === 0) return null

  return (
    <div className="flex flex-col gap-4 lg:flex-row lg:items-stretch">
      {/* 격자 바탕 — 값 정본은 사용자 화면의 관계도 캔버스다. */}
      <div
        className="border-border relative aspect-[944/520] min-w-0 flex-1 overflow-hidden rounded-[12px] border"
        style={{
          background:
            'linear-gradient(#e8e8e8 1px, transparent 1px), linear-gradient(90deg, #e8e8e8 1px, transparent 1px), #f3f3f3',
          backgroundSize: '44px 44px',
        }}
      >
        <svg
          ref={svgRef}
          role={isPicking ? 'img' : undefined}
          aria-label="인물 관계도"
          viewBox={`0 0 ${GRAPH_WIDTH} ${GRAPH_HEIGHT}`}
          className={`block h-full w-full touch-none select-none ${
            isPicking ? 'pointer-events-none opacity-60' : ''
          }`}
          onPointerMove={moveDrag}
          onPointerUp={endDrag}
          onPointerCancel={endDrag}
          onClick={clickCanvas}
        >
          <defs>
            <marker
              id={markerId}
              viewBox="0 0 10 10"
              refX="8"
              refY="5"
              markerWidth="7"
              markerHeight="7"
              orient="auto-start-reverse"
            >
              <path d="M 0 0 L 10 5 L 0 10 z" fill="#4b5563" />
            </marker>
            {nodes.map((node, index) => (
              <clipPath id={avatarClipId(index)} key={node.name}>
                <circle cx="0" cy="0" r={NODE_RADIUS - 3} />
              </clipPath>
            ))}
          </defs>
          <g>
            {visibleEdges.map((edge, index) => {
              const isDirected = Boolean(selectedName || selectedPairKey)
              return (
                <path
                  key={edge.id}
                  d={edgePath(
                    edge,
                    positions,
                    selectedPairKey && visibleEdges.length > 1
                      ? (index - (visibleEdges.length - 1) / 2) * 18
                      : 0,
                  )}
                  fill="none"
                  strokeWidth={3}
                  strokeLinecap="round"
                  stroke={edge.color}
                  strokeDasharray={dashPatternOf(edge.line)}
                  markerEnd={isDirected ? `url(#${markerId})` : undefined}
                  className={isPicking ? undefined : 'cursor-pointer'}
                  style={{ pointerEvents: 'stroke' }}
                  role={isPicking ? undefined : 'button'}
                  tabIndex={isPicking ? undefined : 0}
                  aria-label={
                    isPicking
                      ? undefined
                      : isDirected
                        ? `${edge.from} → ${edge.to} 관계 보기`
                        : `${edge.from} ↔ ${edge.to} 대표 관계 보기`
                  }
                  onClick={isPicking ? undefined : () => selectEdge(edge)}
                  onKeyDown={(event) => {
                    if (isPicking) return
                    if (event.key === 'Enter' || event.key === ' ') {
                      event.preventDefault()
                      selectEdge(edge)
                    }
                  }}
                />
              )
            })}
          </g>
          <g>
            {nodes.map((node, index) => {
              const point = positions[node.name] ?? {
                x: GRAPH_WIDTH / 2,
                y: GRAPH_HEIGHT / 2,
              }
              const isMuted = selectedPairKey
                ? !selectedPairNames.has(node.name)
                : Boolean(selectedName && !relatedNames.has(node.name))
              const isSelected =
                selectedName === node.name ||
                Boolean(selectedPairKey && selectedPairNames.has(node.name))
              const avatarUrl =
                graph.isImageMode &&
                node.imageUrl &&
                !failedImageUrls.has(node.imageUrl)
                  ? node.imageUrl
                  : null
              return (
                <g
                  key={node.name}
                  transform={`translate(${point.x} ${point.y})`}
                  className={`${isPicking ? '' : 'cursor-grab'} ${
                    isMuted ? 'opacity-20' : ''
                  }`}
                  role={isPicking ? undefined : 'button'}
                  tabIndex={isPicking ? undefined : 0}
                  aria-label={isPicking ? undefined : `${node.name} 인물 선택`}
                  onPointerDown={(event) => startDrag(event, node.name)}
                  onClick={() => {
                    if (isPicking) return
                    if (draggedRef.current) {
                      draggedRef.current = false
                      return
                    }
                    selectPerson(node.name)
                  }}
                  onKeyDown={(event) => {
                    if (isPicking) return
                    if (event.key === 'Enter' || event.key === ' ') {
                      event.preventDefault()
                      selectPerson(node.name)
                    }
                  }}
                >
                  <circle
                    r={NODE_RADIUS + 5}
                    fill="#ffffff"
                    stroke={isSelected ? '#1f2937' : 'none'}
                    strokeWidth={isSelected ? 3 : 0}
                    style={{ filter: 'drop-shadow(0 3px 5px rgba(0,0,0,.16))' }}
                  />
                  <circle r={NODE_RADIUS} fill={node.color} />
                  {avatarUrl ? (
                    <image
                      href={avatarUrl}
                      x={-NODE_RADIUS}
                      y={-NODE_RADIUS}
                      width={NODE_RADIUS * 2}
                      height={NODE_RADIUS * 2}
                      clipPath={`url(#${avatarClipId(index)})`}
                      preserveAspectRatio="xMidYMid slice"
                      onError={() =>
                        setFailedImageUrls((failed) =>
                          new Set(failed).add(avatarUrl),
                        )
                      }
                    />
                  ) : (
                    <text
                      textAnchor="middle"
                      dominantBaseline="central"
                      fill="#ffffff"
                      fontSize={20}
                      fontWeight={800}
                    >
                      {node.name.slice(0, 1)}
                    </text>
                  )}
                  <text
                    y={NODE_RADIUS + 20}
                    textAnchor="middle"
                    fill="#171717"
                    fontSize={14}
                    fontWeight={700}
                  >
                    {node.name}
                  </text>
                  <text
                    y={NODE_RADIUS + 40}
                    textAnchor="middle"
                    fill="#6b6b6b"
                    fontSize={12}
                  >
                    {node.alias}
                  </text>
                </g>
              )
            })}
          </g>
        </svg>
        <p className="text-secondary bg-surface/85 absolute right-3 bottom-2 rounded-full px-2 py-1 text-[10px]">
          {isPicking
            ? '지목 모드에서는 그래프 조작이 잠깁니다'
            : '인물을 끌어 옮길 수 있습니다 · 선을 누르면 관계가 열립니다 · 빈 곳을 누르면 선택이 풀립니다'}
        </p>
      </div>

      {!isPicking && (
        <aside
          aria-live="polite"
          className="border-border flex w-full flex-col gap-3 rounded-[8px] border p-4 lg:w-[280px] lg:shrink-0"
        >
          {selectedPairEdges.length > 0 ? (
            <PairDetail
              edges={selectedPairEdges}
              onClear={() => setSelectedPairKey(null)}
            />
          ) : !active ? (
            <p className="text-secondary text-[13px] leading-[1.6]">
              인물을 누르면 상세가, 선을 누르면 두 사람 사이의 양방향 관계가
              여기에 열립니다.
            </p>
          ) : (
            <>
              <span
                className="grid h-12 w-12 place-items-center rounded-full text-[17px] font-bold text-white"
                style={{ background: active.color }}
              >
                {active.name.slice(0, 1)}
              </span>
              <div className="flex flex-col gap-1">
                <h4 className="text-primary text-[17px] font-bold">
                  <MaskedText text={active.name} />
                </h4>
                <small className="text-secondary text-[12px]">
                  {active.alias}
                </small>
              </div>
              {active.tags.length > 0 && (
                <div className="flex flex-wrap gap-1.5">
                  {active.tags.map((tag) => (
                    <span
                      key={tag}
                      className="text-secondary bg-muted rounded-full px-3 py-1 text-[12px]"
                    >
                      {tag}
                    </span>
                  ))}
                </div>
              )}
              <p className="text-secondary text-[14px] leading-[1.429]">
                <MaskedText text={active.description} />
              </p>
              {active.details.length > 0 && (
                <dl className="grid gap-2 text-[12px]">
                  {active.details.map((detail) => (
                    <div key={detail.label}>
                      <dt className="text-secondary">{detail.label}</dt>
                      <dd className="text-primary">
                        <MaskedText text={detail.value ?? ''} />
                      </dd>
                    </div>
                  ))}
                </dl>
              )}
              <div className="border-border border-t pt-3">
                <h5 className="text-primary flex items-center justify-between text-[12px] font-bold">
                  나가는 관계{' '}
                  <span className="text-secondary">{outgoing.length}</span>
                </h5>
                {outgoing.length > 0 ? (
                  <div className="mt-2 flex flex-col gap-1.5">
                    {outgoing.map((edge) => (
                      <button
                        key={edge.id}
                        type="button"
                        aria-label={`${edge.to}로 가는 관계 보기`}
                        onClick={() => selectEdge(edge)}
                        className={`border-border flex items-center justify-between gap-2 rounded-[8px] border px-3 py-2 text-left ${
                          relation?.id === edge.id ? 'bg-muted' : ''
                        }`}
                      >
                        <span className="text-primary text-[12px] font-bold">
                          {edge.to}
                        </span>
                        <b className="text-secondary text-[11px] font-medium">
                          {edge.relationType} · {edge.emotion}
                        </b>
                      </button>
                    ))}
                  </div>
                ) : (
                  <p className="text-secondary mt-2 text-[12px]">
                    표시할 나가는 관계가 없습니다.
                  </p>
                )}
              </div>
              {relation && (
                <div
                  className="bg-muted flex flex-col gap-1 rounded-[8px] border-l-[3px] px-3 py-2"
                  style={{ borderLeftColor: relation.color }}
                >
                  <span className="text-primary text-[11px] font-bold">
                    {relation.from} → {relation.to}
                  </span>
                  <b className="text-secondary text-[11px] font-medium">
                    {relation.tags.join(' · ')}
                  </b>
                  <p className="text-secondary text-[11px] leading-[1.5]">
                    <MaskedText text={relation.description} />
                  </p>
                </div>
              )}
            </>
          )}
        </aside>
      )}
    </div>
  )
}

function PairDetail({
  edges,
  onClear,
}: {
  edges: PreviewGraphEdge[]
  onClear: () => void
}) {
  return (
    <>
      <header className="flex items-start justify-between gap-3">
        <div>
          <small className="text-brand-coral block text-[10px] font-bold tracking-widest">
            선택한 관계
          </small>
          <h4 className="text-primary text-[17px] font-bold">
            {edges[0].from} ↔ {edges[0].to}
          </h4>
        </div>
        <button
          type="button"
          onClick={onClear}
          className="border-border text-secondary shrink-0 rounded-[8px] border px-2 py-1 text-[11px]"
        >
          전체 보기
        </button>
      </header>
      <p className="text-secondary text-[11px] leading-[1.55]">
        두 인물이 서로에게 가진 관계를 방향별로 함께 표시합니다.
      </p>
      <div className="flex flex-col gap-2">
        {edges.map((edge) => (
          <article
            key={edge.id}
            className="border-border bg-muted flex flex-col gap-1 rounded-[8px] border border-l-[3px] p-3"
            style={{ borderLeftColor: edge.color }}
          >
            <header className="flex items-center justify-between gap-2">
              <strong className="text-primary text-[11px]">
                {edge.from} → {edge.to}
              </strong>
              <b className="text-secondary text-[10px] font-medium">
                {edge.relationType} · {edge.emotion}
              </b>
            </header>
            <p className="text-secondary text-[11px] leading-[1.55]">
              <MaskedText text={edge.description} />
            </p>
          </article>
        ))}
      </div>
    </>
  )
}

function positionsOf(nodes: ForceNode[]): Positions {
  return Object.fromEntries(
    nodes.map((node) => [node.name, { x: node.x, y: node.y }]),
  )
}
