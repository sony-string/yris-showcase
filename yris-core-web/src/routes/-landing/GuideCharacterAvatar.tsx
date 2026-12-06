import { useState } from 'react'

interface GuideCharacterAvatarProps {
  /** 인물 이름 — 이미지가 없거나 실패하면 첫 글자를 그린다. */
  name: string
  /** 공식 인물 이미지(`asset.yris.live`). 없으면 `null`. */
  imageUrl: string | null
  /** 크기·글씨 크기(`size-12 text-base`처럼). 원형 고정 상자다. */
  className?: string
}

/**
 * 인물 얼굴 원 — 서비스 관계도와 같은 공식 이미지를 원 안에 채운다(얼굴이 위쪽이라 위에 맞춘다).
 *
 * 이름은 늘 옆이나 아래에 글자로 따로 놓이므로 이미지는 장식(`alt=""`)이다. 이미지가 안 오면 이름 첫 글자
 * 칩으로 바뀐다 — 실패한 주소를 기억해 같은 주소를 다시 요청하지 않는다.
 */
export function GuideCharacterAvatar({
  name,
  imageUrl,
  className = 'size-12 text-base',
}: GuideCharacterAvatarProps) {
  const [failedUrl, setFailedUrl] = useState<string | null>(null)

  const hasImage = imageUrl !== null && failedUrl !== imageUrl

  return (
    <span
      className={`bg-muted text-secondary border-border-strong relative inline-grid shrink-0 place-items-center overflow-hidden rounded-full border font-bold ${className}`}
    >
      {hasImage ? (
        <img
          src={imageUrl}
          alt=""
          loading="lazy"
          decoding="async"
          draggable={false}
          onError={() => setFailedUrl(imageUrl)}
          className="absolute inset-0 size-full object-cover object-top"
        />
      ) : (
        <span aria-hidden>{Array.from(name)[0]}</span>
      )}
    </span>
  )
}
