import type { ButtonHTMLAttributes } from 'react'

/**
 * 패널 안의 글자 버튼 — Figma `Button`(15:8)의 Primary · Secondary를 시안 치수 그대로 그린다.
 *
 * Astryx `Button`을 쓰지 않는 이유: 그 크기 단계(28 · 32 · 36)에 시안의 44 · 48이 없고 라벨 글자도
 * 시안(Body/Large)과 다르다. 높이는 자리마다 달라(32 · 36 · 44 · 48) 쓰는 쪽이 `className`으로 준다.
 * 비활성은 시안대로 전체 40% 불투명도다.
 */
export function ChatButton({
  variant = 'secondary',
  className = '',
  type = 'button',
  ...props
}: ButtonHTMLAttributes<HTMLButtonElement> & {
  variant?: 'primary' | 'secondary'
}) {
  const tone =
    variant === 'primary'
      ? 'bg-accent text-on-accent enabled:hover:opacity-90'
      : 'border-border bg-surface text-primary enabled:hover:bg-overlay-hover border'
  return (
    <button
      type={type}
      className={`flex shrink-0 items-center justify-center rounded-md px-4 text-lg leading-6 font-medium whitespace-nowrap disabled:opacity-40 ${tone} ${className}`}
      {...props}
    />
  )
}
