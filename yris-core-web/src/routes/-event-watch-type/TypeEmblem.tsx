import type { WatchType } from './watch-type-data'

interface TypeEmblemProps {
  type: WatchType
  /** 크기 — 결과 머리(`lg`)·시작 화면(`md`)·궁합 카드(`sm`)·도감 칸을 꽉 채움(`fill`). */
  size: 'lg' | 'md' | 'sm' | 'fill'
  /** 첫 화면에 바로 보이는 그림은 지연 로드하지 않는다. */
  isEager?: boolean
}

// Tailwind가 찾을 수 있게 클래스를 통째로 적는다.
const SIZE_CLASS = {
  lg: 'size-72 rounded-3xl',
  md: 'size-32 rounded-2xl',
  sm: 'size-20 rounded-2xl',
  fill: 'aspect-square w-full rounded-2xl',
} as const

/**
 * 유형 그림 — 같은 낙서 캐릭터(무표정)가 그 유형다운 시청 장면에 있는 그림이다. 호칭이 시청 행동이라 그림도
 * 그 행동을 그대로 보여 주고, 작품을 몰라도 읽힌다. 애니 캐릭터는 여기 쓰지 않는다 — 결과 아래 「나와 닮은 애니
 * 캐릭터」에서 따로 소개한다.
 *
 * 장면 그림이라 대체 글은 호칭이 아니라 비워 둔다 — 바로 옆에 호칭이 글자로 있어 낭독기가 두 번 읽게 된다.
 */
export function TypeEmblem({ type, size, isEager = false }: TypeEmblemProps) {
  return (
    <img
      src={type.image}
      alt=""
      width={640}
      height={640}
      loading={isEager ? 'eager' : 'lazy'}
      draggable={false}
      className={`${SIZE_CLASS[size]} border-ev-line bg-ev-bg shrink-0 border object-cover`}
    />
  )
}
