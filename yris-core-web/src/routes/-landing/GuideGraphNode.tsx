import type { CSSProperties } from 'react'
import { GuideCharacterAvatar } from './GuideCharacterAvatar'
import { LandingLockIcon } from './LandingIcon'

/** 관계도 좌표계(viewBox) — 노드는 이 비율을 퍼센트로 바꿔 놓는다. */
export const GRAPH_WIDTH = 400
export const GRAPH_HEIGHT = 300

/** 관계선 — 호감 실선 · 중립 점선 · 적대 파선(서비스 관계도의 감정 선 이름 중 프리렌 1~7화가 쓰는 것). */
export type GraphLine = 'affinity' | 'neutral' | 'hostility'

export interface GraphPoint {
  /** 관계도 좌표(viewBox 400×300). */
  x: number
  y: number
}

export interface GraphNodeData extends GraphPoint {
  /** 공식 인물 이미지. 없거나 실패하면 이름 첫 글자 칩. */
  imageUrl: string | null
}

export interface GraphEdge {
  from: GraphPoint
  to: GraphPoint
  line: GraphLine
}

// 선 모양 — 색은 전부 중립(accent는 회차 띠가 쓴다).
const LINE_STYLE: Record<GraphLine, { className: string; dash?: string }> = {
  affinity: { className: 'stroke-secondary' },
  neutral: { className: 'stroke-border-strong', dash: '1 5' },
  hostility: { className: 'stroke-secondary', dash: '7 5' },
}

/** 처음 나타나는 애니메이션의 지연 — 없거나 0이면 인라인 스타일을 달지 않는다. */
function enterDelay(ms: number | undefined): CSSProperties | undefined {
  return ms === undefined || ms <= 0 ? undefined : { animationDelay: `${ms}ms` }
}

interface RelationLineProps {
  relation: GraphEdge
  /** 처음 그려지는 순간을 늦추는 시간(ms). 늦추는 동안은 보이지 않는다(애니메이션 `both`). */
  enterDelayMs?: number
}

/**
 * 관계선 — 처음 실릴 때 한 번 흐리게 나타난다. 좌표계를 늘려 그려도 굵기가 그대로이도록
 * `non-scaling-stroke`를 건다(관계도 상자의 가로세로 비율은 화면마다 다르다).
 */
export function RelationLine({ relation, enterDelayMs }: RelationLineProps) {
  const style = LINE_STYLE[relation.line]

  return (
    <line
      x1={relation.from.x}
      y1={relation.from.y}
      x2={relation.to.x}
      y2={relation.to.y}
      strokeWidth={1.5}
      strokeLinecap="round"
      strokeDasharray={style.dash}
      vectorEffect="non-scaling-stroke"
      className={`motion-safe:animate-landing-guide-draw ${style.className}`}
      style={enterDelay(enterDelayMs)}
    />
  )
}

interface CharacterNodeProps {
  character: GraphNodeData
  name: string
  /** 주인공 — 얼굴 원을 크게 그린다. */
  isMain?: boolean
  /** 이번에 처음 나온 인물이면 「첫 등장」 꼬리표를 단다. */
  newLabel?: string
  /** 아직 안 연 회차의 인물 자리 — 얼굴 대신 자물쇠 실루엣, 이름 대신 「N화부터」. 장식이라 목록에서 숨긴다. */
  isLocked?: boolean
  /** 처음 떠오르는 순간을 늦추는 시간(ms). 늦추는 동안은 보이지 않는다(애니메이션 `both`). */
  enterDelayMs?: number
}

/**
 * 인물 노드 — 공식 인물 얼굴 원(실패하면 첫 글자 칩)과 그 아래 이름. 얼굴 원의 가운데가 좌표에 온다.
 * 주인공만 크게 그린다. 이름에는 바탕색을 깔아 관계선 위에서도 읽힌다.
 */
export function CharacterNode({
  character,
  name,
  isMain = false,
  newLabel,
  isLocked = false,
  enterDelayMs,
}: CharacterNodeProps) {
  const position: CSSProperties = {
    left: `${(character.x / GRAPH_WIDTH) * 100}%`,
    top: `${(character.y / GRAPH_HEIGHT) * 100}%`,
  }

  if (isLocked) {
    return (
      <li
        aria-hidden
        className="absolute -mt-5 flex w-0 flex-col items-center gap-1 sm:-mt-6"
        style={position}
      >
        <span className="bg-muted border-border-strong text-secondary inline-grid size-10 shrink-0 place-items-center rounded-full border border-dashed sm:size-12">
          <LandingLockIcon className="size-4" />
        </span>
        <span className="text-secondary text-landing-ui whitespace-nowrap">
          {name}
        </span>
      </li>
    )
  }

  return (
    <li
      className={`motion-safe:animate-landing-rise absolute flex w-0 flex-col items-center gap-1 ${isMain ? '-mt-7 sm:-mt-8' : '-mt-5 sm:-mt-6'}`}
      style={{ ...position, ...enterDelay(enterDelayMs) }}
    >
      <GuideCharacterAvatar
        name={name}
        imageUrl={character.imageUrl}
        className={
          isMain
            ? 'size-14 text-lg sm:size-16 sm:text-xl'
            : 'size-10 text-sm sm:size-12 sm:text-base'
        }
      />
      <span className="bg-surface text-primary rounded-sm px-1 text-base font-bold whitespace-nowrap">
        {name}
      </span>
      {newLabel !== undefined && (
        <span
          aria-hidden
          className="bg-accent text-on-accent text-landing-ui absolute -top-7 rounded-sm px-1.5 py-1 leading-none font-bold whitespace-nowrap"
        >
          {newLabel}
        </span>
      )}
    </li>
  )
}
