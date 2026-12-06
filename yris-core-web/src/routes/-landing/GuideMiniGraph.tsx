import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useLanguage } from '@/hooks/use-language'
import { charactersUpTo, relationsUpTo, useLandingDemo } from './landing-demo'
import { GuideGraphBox } from './GuideGraphBox'

interface GuideMiniGraphProps {
  /** 이 회차까지 실린 인물·관계만 그린다. */
  episode: number
  /** 상자 안 왼쪽 위 블록 이름. */
  caption?: string
  className?: string
}

/** 새로 들어온 인물이 차례로 떠오르는 간격(ms)과, 새 관계선이 그 끝 인물보다 늦게 그려지는 시간(ms). */
const NODE_STAGGER_MS = 90
const EDGE_LAG_MS = 150

/**
 * 랜딩용 미니 인물 관계도(데모 작품) — 가이드의 `CharacterGraphBlock`을 가볍게 다시 그렸다. 노드는 공식
 * 인물 얼굴이다.
 *
 * 고른 회차 뒤에 나오는 인물·관계·이미지는 DOM에 아예 넣지 않는다(가이드 게이팅과 같은 규칙 — 찾기로도
 * 안 보이고 브라우저가 그 얼굴을 요청하지도 않는다). 그 자리에는 이름 없는 자물쇠 실루엣과 「N화부터」만
 * 둔다 — 뒤에 무언가 잠겨 있다는 걸 보이려는 장식이다(드러나는 건 첫 등장 회차뿐). 인물 목록은 이름이 보이는
 * 실제 목록이고, 선과 실루엣은 장식이다.
 *
 * 「첫 등장」은 직전에 보이던 회차를 기준으로 단다 — 앞으로 넘어가면(스크롤 3→7화) 그 사이 처음 나온 인물
 * 모두에, 뒤로 가면 그 회차에 처음 나온 인물에만 붙는다. 1화는 모두가 처음이라 표시하지 않는다. 앞으로 넘어갈
 * 때 새 인물은 목록 순서대로 조금씩 늦게 떠오르고 새 관계선은 끝 인물이 선 뒤에 그려진다(움직임 줄이기면
 * 애니메이션 자체가 없다).
 */
export function GuideMiniGraph({
  episode,
  caption,
  className = '',
}: GuideMiniGraphProps) {
  const { t } = useTranslation()
  const language = useLanguage()
  const demo = useLandingDemo()
  // 직전 회차 — 「첫 등장」 범위와 차례 지연을 정한다(렌더 중 갱신: 이전 값에서 파생한 상태).
  const [move, setMove] = useState({ from: episode, to: episode })
  if (move.to !== episode) setMove({ from: move.to, to: episode })

  const isForward = move.to > move.from
  const newSince = isForward ? move.from : episode - 1
  const characters = charactersUpTo(demo, episode)
  const arrivals = isForward
    ? characters.filter((character) => character.firstEpisode > newSince)
    : []
  const delay = new Map<string, number>(
    arrivals.map((character, index) => [character.id, index * NODE_STAGGER_MS]),
  )

  const nodes = characters.map((character) => ({
    ...character,
    key: character.id,
    name: character.name[language],
    isMain: character.id === demo.characters[0]?.id,
    newLabel:
      episode > 1 && character.firstEpisode > newSince
        ? t('landing.guide.gate.newBadge')
        : undefined,
    enterDelayMs: delay.get(character.id),
  }))
  // 열 때 실루엣이 사라지고 인물이 새로 떠오르도록 key를 따로 둔다.
  const lockedNodes = demo.characters
    .filter((character) => character.firstEpisode > episode)
    .map((character) => ({
      ...character,
      key: `${character.id}-locked`,
      imageUrl: null,
      name: t('landing.guide.gate.lockedFrom', { n: character.firstEpisode }),
      isLocked: true,
    }))
  const edges = relationsUpTo(demo, episode).map((relation) => {
    const ends = [delay.get(relation.from.id), delay.get(relation.to.id)]
    const lead = Math.max(...ends.map((value) => value ?? -1))
    return {
      ...relation,
      key: `${relation.from.id}-${relation.to.id}-${relation.line}`,
      enterDelayMs: lead < 0 ? undefined : lead + EDGE_LAG_MS,
    }
  })

  return (
    <GuideGraphBox
      nodes={[...nodes, ...lockedNodes]}
      edges={edges}
      caption={caption}
      className={className}
    />
  )
}
