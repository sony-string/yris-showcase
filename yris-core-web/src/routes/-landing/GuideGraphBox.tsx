import { useTranslation } from 'react-i18next'
import {
  CharacterNode,
  GRAPH_HEIGHT,
  GRAPH_WIDTH,
  RelationLine,
  type GraphEdge,
  type GraphNodeData,
} from './GuideGraphNode'

export interface GraphBoxNode extends GraphNodeData {
  key: string
  name: string
  isMain?: boolean
  newLabel?: string
  /** 아직 안 연 회차의 인물 자리 — 이름 대신 「N화부터」를 단 자물쇠 실루엣(장식). */
  isLocked?: boolean
  /** 처음 나타날 때 떠오르기 시작을 늦추는 시간(ms) — 새 인물이 차례로 들어오게 한다. */
  enterDelayMs?: number
}

export interface GraphBoxEdge extends GraphEdge {
  key: string
  /** 처음 그려질 때 늦추는 시간(ms) — 새 관계선이 끝 인물보다 먼저 서지 않게 한다. */
  enterDelayMs?: number
}

interface GuideGraphBoxProps {
  nodes: readonly GraphBoxNode[]
  edges: readonly GraphBoxEdge[]
  /** 상자 안 왼쪽 위에 얹는 블록 이름(「인물 관계도」) — 상자 밖에 줄을 따로 쓰지 않아 높이를 아낀다. */
  caption?: string
  className?: string
}

/**
 * 미니 인물 관계도의 틀 — 회색 상자 안에 관계선(SVG, 장식)과 인물 노드 목록(이름이 보이는 실제 목록)을 겹친다.
 * 어느 인물을 넣을지(회차 게이팅)는 쓰는 쪽이 정한다.
 *
 * 경계 데모 패널은 화면에 고정된 채 한 화면에 들어야 해서 상자 높이를 화면 높이에 묶고, 선 모양 범례는 두지
 * 않는다(선은 장식이라 빼도 읽는 내용이 줄지 않는다).
 */
export function GuideGraphBox({
  nodes,
  edges,
  caption,
  className = '',
}: GuideGraphBoxProps) {
  const { t } = useTranslation()

  const plot = caption === undefined ? 'top-12 bottom-14' : 'top-14 bottom-9'

  return (
    <div
      className={`bg-body border-border relative h-[min(15.5rem,30svh)] overflow-hidden rounded-md border lg:h-[min(24rem,44svh)] ${className}`}
    >
      {caption !== undefined && (
        <p className="text-primary lg:text-landing-label absolute top-3 left-4 text-base font-bold">
          {caption}
        </p>
      )}
      <div className={`absolute inset-x-10 ${plot}`}>
        <svg
          viewBox={`0 0 ${GRAPH_WIDTH} ${GRAPH_HEIGHT}`}
          preserveAspectRatio="none"
          aria-hidden
          className="absolute inset-0 size-full overflow-visible"
        >
          {edges.map((edge) => (
            <RelationLine
              key={edge.key}
              relation={edge}
              enterDelayMs={edge.enterDelayMs}
            />
          ))}
        </svg>
        <ul
          aria-label={t('landing.guide.gate.charactersLabel')}
          className="absolute inset-0"
        >
          {nodes.map((node) => (
            <CharacterNode
              key={node.key}
              character={node}
              name={node.name}
              isMain={node.isMain}
              newLabel={node.newLabel}
              isLocked={node.isLocked}
              enterDelayMs={node.enterDelayMs}
            />
          ))}
        </ul>
      </div>
    </div>
  )
}
