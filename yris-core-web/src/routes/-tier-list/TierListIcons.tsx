import type { SVGProps } from 'react'

/**
 * 티어표 화면의 작은 아이콘 — 시안(`Main`·`BoardMobile`·`ListPc`)의 벡터를 그대로 옮겼다. Astryx 레지스트리에 없는
 * 모양만 둔다. 선 색은 `currentColor`라 담는 글씨 색을 따른다.
 */

type IconProps = SVGProps<SVGSVGElement>

function Line({ children, ...props }: IconProps) {
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth={2}
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden
      {...props}
    >
      {children}
    </svg>
  )
}

const HEART_PATH =
  'M12 20s-7-4.4-9-8.6C1.6 8.3 3.6 5 6.8 5c2 0 3.3 1.1 4.2 2.4C11.9 6.1 13.2 5 15.2 5c3.2 0 5.2 3.3 3.8 6.4C19 15.6 12 20 12 20Z'

export function HeartIcon({
  isFilled,
  ...props
}: IconProps & { isFilled?: boolean }) {
  return (
    <Line {...props} fill={isFilled ? 'currentColor' : 'none'}>
      <path d={HEART_PATH} />
    </Line>
  )
}

export function MoreIcon(props: IconProps) {
  return (
    <Line {...props} fill="currentColor">
      <circle cx="5" cy="12" r="1" />
      <circle cx="12" cy="12" r="1" />
      <circle cx="19" cy="12" r="1" />
    </Line>
  )
}

export function ShareIcon(props: IconProps) {
  return (
    <Line {...props}>
      <circle cx="18" cy="5" r="3" />
      <circle cx="6" cy="12" r="3" />
      <circle cx="18" cy="19" r="3" />
      <path d="M8.6 13.5l6.8 4M15.4 6.5l-6.8 4" />
    </Line>
  )
}

/** 체크 — 「공유하기」가 링크를 복사한 동안 공유 아이콘 자리에 선다(같은 선 굵기). */
export function CheckIcon(props: IconProps) {
  return (
    <Line {...props}>
      <path d="M5 13l4 4L19 7" />
    </Line>
  )
}

export function PencilIcon(props: IconProps) {
  return (
    <Line {...props}>
      <path d="M12 20h9" />
      <path d="M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4Z" />
    </Line>
  )
}

export function CommentIcon(props: IconProps) {
  return (
    <Line {...props}>
      <path d="M21 12a8 8 0 0 1-11.6 7.1L4 20l1-4.6A8 8 0 1 1 21 12Z" />
    </Line>
  )
}

export function PlusIcon(props: IconProps) {
  return (
    <Line {...props}>
      <path d="M12 5v14M5 12h14" />
    </Line>
  )
}

export function ArrowRightIcon(props: IconProps) {
  return (
    <Line {...props}>
      <path d="M5 12h14M13 6l6 6-6 6" />
    </Line>
  )
}

export function ArrowUpIcon(props: IconProps) {
  return (
    <Line {...props}>
      <path d="M12 19V5M5 12l7-7 7 7" />
    </Line>
  )
}

export function ReplyIcon(props: IconProps) {
  return (
    <Line {...props}>
      <path d="M6 5v8a3 3 0 0 0 3 3h9M15 13l3 3-3 3" />
    </Line>
  )
}

/** 회원 표시 — 이름 옆의 검은 원 체크. 이름은 부르는 쪽이 `aria-label`로 단다. */
export function MemberBadgeIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" role="img" {...props}>
      <circle cx="12" cy="12" r="10" className="fill-accent" />
      <path
        d="M7.5 12.5l3 3 6-6.5"
        fill="none"
        className="stroke-on-accent"
        strokeWidth={2.4}
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  )
}

/** 돋보기 더하기 — 줄 크게 보기. */
export function ZoomInIcon(props: IconProps) {
  return (
    <Line {...props}>
      <circle cx="11" cy="11" r="7" />
      <path d="m20 20-3.5-3.5M11 8v6M8 11h6" />
    </Line>
  )
}

/** 비공개 — 켜지면 빗금이 그어진다. */
export function EyeIcon({
  isCrossed,
  ...props
}: IconProps & { isCrossed: boolean }) {
  return (
    <Line {...props}>
      <path d="M2 12s3.6-7 10-7 10 7 10 7-3.6 7-10 7-10-7-10-7Z" />
      <circle cx="12" cy="12" r="3" />
      {isCrossed && <path d="m3 3 18 18" />}
    </Line>
  )
}

/** 잠금 — 풀려 있으면 고리가 열린다. */
export function LockIcon({
  isOpen,
  ...props
}: IconProps & { isOpen: boolean }) {
  return (
    <Line {...props}>
      <rect x="5" y="11" width="14" height="10" rx="2" />
      <path
        d={isOpen ? 'M8 11V7a4 4 0 0 1 7.5-2' : 'M8 11V7a4 4 0 0 1 8 0v4'}
      />
    </Line>
  )
}
