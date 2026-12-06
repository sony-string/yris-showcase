import { useState } from 'react'
import type { WatchTypeCharacter } from './watch-type-data'

interface CharacterAvatarProps {
  character: WatchTypeCharacter
  /** 지름 — 「나와 닮은 애니 캐릭터」. */
  size: 'md'
}

// Tailwind가 찾을 수 있게 클래스를 통째로 적는다.
const SIZE_CLASS = {
  md: 'size-20 text-3xl',
} as const

/**
 * 애니 캐릭터 그림 — 가이드 관계도와 같은 자산(1화 공개 인물)을 둥근 틀에 보인다. 그림을 못 받으면 이름 첫
 * 글자가 자리를 지킨다. 저장 방지 처리(`useImageSaveGuard`)는 셸이 전역으로 건다.
 */
export function CharacterAvatar({ character, size }: CharacterAvatarProps) {
  const [hasFailed, setHasFailed] = useState(false)

  return (
    <span
      className={`${SIZE_CLASS[size]} bg-ev-surface border-ev-line flex shrink-0 items-center justify-center overflow-hidden rounded-full border leading-none font-black`}
    >
      {hasFailed ? (
        <span aria-hidden="true">{character.shortName.slice(0, 1)}</span>
      ) : (
        <img
          src={character.image}
          alt={character.name}
          loading="lazy"
          draggable={false}
          onError={() => setHasFailed(true)}
          className="size-full object-cover object-top"
        />
      )}
    </span>
  )
}
