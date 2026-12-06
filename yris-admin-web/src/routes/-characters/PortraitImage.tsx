import { useState } from 'react'
import { CHARACTER_MESSAGES } from './messages'

const SIZE_CLASS = {
  44: 'h-[44px] w-[44px] rounded-[8px] text-[11px]',
  88: 'h-[88px] w-[88px] rounded-[10px] text-[12px]',
} as const

type PortraitSize = keyof typeof SIZE_CLASS

/** 그림 대신 서는 점선 칸 — 「숨김」(그림은 있는데 안 붙음) 또는 「없음」. */
export function PortraitPlaceholder({
  label,
  size,
}: {
  label: string
  size: PortraitSize
}) {
  return (
    <div
      role="img"
      aria-label={`초상 ${label}`}
      className={`border-border-strong bg-muted text-secondary flex shrink-0 items-center justify-center border-[1.5px] border-dashed ${SIZE_CLASS[size]}`}
    >
      {label}
    </div>
  )
}

/**
 * 초상 그림 — 주소가 없거나(서버가 못 만듦) 깨지면 점선 칸 「없음」으로 대신한다. 표 초상 칸과 초상 공개 회차
 * 대화 상자가 같이 쓴다.
 */
export function PortraitImage({
  url,
  alt,
  size,
}: {
  url: string | null
  alt: string
  size: PortraitSize
}) {
  const [isBroken, setIsBroken] = useState(false)
  if (url === null || isBroken) {
    return (
      <PortraitPlaceholder
        label={CHARACTER_MESSAGES.portraitNone}
        size={size}
      />
    )
  }
  return (
    <img
      src={url}
      alt={alt}
      className={`shrink-0 object-cover ${SIZE_CLASS[size]}`}
      onError={() => setIsBroken(true)}
    />
  )
}
