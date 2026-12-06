import type { SVGProps } from 'react'

/**
 * 가이드 챗봇 패널의 아이콘 — Figma(Yris `KlK94NKv8MaH9RHiPjRbYY` · 「💻 FDH-12 Guide Chatbot」)에서
 * 내보낸 벡터다. path는 내보낸 그대로이고, 시안의 고정 선 색만 `currentColor`로 바꿔 담는 글씨 색을
 * 따르게 했다(raw hex는 다크 모드를 못 따라간다 — `design-system.md` §2).
 *
 * 선은 전부 둥근 끝 · 둥근 이음이고, 굵기는 뷰박스에 비례한다(20 → 1.25). 크기는 쓰는 쪽이
 * `className`(`size-5` 등)으로 준다 — 같은 모양을 다른 크기로 쓰는 시안(`sparkle` 20 · 28,
 * `alert` 16 · 28, `close` 20 · 16)이 그대로 맞는다.
 */

type IconProps = SVGProps<SVGSVGElement>

function Svg({
  viewSize,
  lineWidth,
  children,
  ...props
}: IconProps & { viewSize: number; lineWidth: number }) {
  return (
    <svg
      viewBox={`0 0 ${viewSize} ${viewSize}`}
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      aria-hidden
      stroke="currentColor"
      strokeWidth={lineWidth}
      strokeLinecap="round"
      strokeLinejoin="round"
      {...props}
    >
      {children}
    </svg>
  )
}

/** `icon/sparkle` — 패널 헤더(`2461:3`) · 입력바(`2461:54644`) · 빈 상태 안내(`2461:55`). */
export function SparkleIcon(props: IconProps) {
  return (
    <Svg viewSize={20} lineWidth={1.25} {...props}>
      <path d="M10 2.5C10.5 6 13.1667 8.66667 16.6667 9.16667C13.1667 9.66667 10.5 12.3333 10 15.8333C9.5 12.3333 6.83333 9.66667 3.33333 9.16667C6.83333 8.66667 9.5 6 10 2.5Z" />
      <path d="M15.8333 2.08333V4.58333M14.5833 3.33333H17.0833" />
    </Svg>
  )
}

/** 옆 패널 — 입력바의 「챗봇 열기」 버튼. Figma에 아직 없는 아이콘이라 같은 선 규칙으로 그렸다. */
export function PanelIcon(props: IconProps) {
  return (
    <Svg viewSize={20} lineWidth={1.25} {...props}>
      <rect x={2.5} y={3.5} width={15} height={13} rx={2.5} />
      <path d="M12.5 3.5V16.5" />
    </Svg>
  )
}

/** `icon/history` — 헤더의 대화 목록 버튼(`4056:823`). */
export function HistoryIcon(props: IconProps) {
  return (
    <Svg viewSize={20} lineWidth={1.25} {...props}>
      <path d="M2.5 10C2.49843 11.7175 3.08642 13.3836 4.16569 14.7197C5.24495 16.0558 6.7501 16.9809 8.42957 17.3406C10.109 17.7002 11.8611 17.4725 13.3928 16.6955C14.9246 15.9186 16.1432 14.6394 16.8451 13.0718C17.547 11.5043 17.6896 9.74326 17.2491 8.08317C16.8086 6.42309 15.8116 4.9645 14.4248 3.95119C13.038 2.93788 11.3455 2.43125 9.63003 2.51597C7.91458 2.60069 6.28018 3.27164 5 4.41667L2.5 6.66667" />
      <path d="M2.5 2.5V6.66667H6.66667" />
      <path d="M10 5.83333V10L12.5 11.6667" />
    </Svg>
  )
}

/** `icon/pencil` — 헤더의 「새 대화」 버튼(`4056:830`). */
export function PencilIcon(props: IconProps) {
  return (
    <Svg viewSize={20} lineWidth={1.25} {...props}>
      <path d="M10 16.6667H17.5" />
      <path d="M13.75 2.91667C14.0815 2.58515 14.5312 2.3989 15 2.3989C15.4688 2.3989 15.9185 2.58515 16.25 2.91667C16.5815 3.24819 16.7678 3.69783 16.7678 4.16667C16.7678 4.63551 16.5815 5.08515 16.25 5.41667L5.83333 15.8333L2.5 16.6667L3.33333 13.3333L13.75 2.91667Z" />
    </Svg>
  )
}

/** `icon/close` — 헤더의 닫기 버튼(`2461:13`) · 모달의 닫기 칩(`2465:313`). */
export function ChatCloseIcon(props: IconProps) {
  return (
    <Svg viewSize={20} lineWidth={1.25} {...props}>
      <path d="M5 5L15 15M15 5L5 15" />
    </Svg>
  )
}

/** `icon/arrow-left` — 대화 목록 화면의 뒤로 버튼(`4058:1264`). */
export function ArrowLeftIcon(props: IconProps) {
  return (
    <Svg viewSize={20} lineWidth={1.25} {...props}>
      <path d="M15.8333 10H4.16667M10 4.16667L4.16667 10L10 15.8333" />
    </Svg>
  )
}

/** `icon/arrow-up` — 보내기 버튼(`2461:54633`). */
export function ArrowUpIcon(props: IconProps) {
  return (
    <Svg viewSize={16} lineWidth={1.33333} {...props}>
      <path d="M8 12.6667V3.33333M12.6667 8L8 3.33333L3.33333 8" />
    </Svg>
  )
}

/** `icon/search` — 답변 위 안내 줄(`2465:56025`). */
export function SearchIcon(props: IconProps) {
  return (
    <Svg viewSize={12} lineWidth={0.75} {...props}>
      <path d="M5.5 9C7.433 9 9 7.433 9 5.5C9 3.567 7.433 2 5.5 2C3.567 2 2 3.567 2 5.5C2 7.433 3.567 9 5.5 9Z" />
      <path d="M10 10L8.25 8.25" />
    </Svg>
  )
}

/** `icon/info` — 답변하지 않은 질문의 안내 줄(`2464:117`). */
export function InfoIcon(props: IconProps) {
  return (
    <Svg viewSize={12} lineWidth={0.75} {...props}>
      <path d="M6 10.5C8.48528 10.5 10.5 8.48528 10.5 6C10.5 3.51472 8.48528 1.5 6 1.5C3.51472 1.5 1.5 3.51472 1.5 6C1.5 8.48528 3.51472 10.5 6 10.5Z" />
      <path d="M6 5.5V8M6 4H6.005" />
    </Svg>
  )
}

/** `icon/spinner` — 진행 중 안내 줄(`4058:959`) · 이전 턴 불러오기(`4058:1366`). 3/4 원호다. */
export function SpinnerIcon(props: IconProps) {
  return (
    <Svg viewSize={12} lineWidth={0.75} {...props}>
      <path d="M6 1.5C5.10998 1.5 4.23996 1.76392 3.49993 2.25839C2.75991 2.75285 2.18314 3.45566 1.84254 4.27792C1.50195 5.10019 1.41283 6.00499 1.58647 6.87791C1.7601 7.75082 2.18868 8.55264 2.81802 9.18198C3.44736 9.81132 4.24918 10.2399 5.12209 10.4135C5.99501 10.5872 6.89981 10.4981 7.72208 10.1575C8.54434 9.81686 9.24715 9.24009 9.74161 8.50007C10.2361 7.76004 10.5 6.89002 10.5 6" />
    </Svg>
  )
}

/** `icon/book` — 근거 칩(`2461:54657`). */
export function BookIcon(props: IconProps) {
  return (
    <Svg viewSize={12} lineWidth={0.75} {...props}>
      <path d="M1 2H4C4.39782 2 4.77936 2.15804 5.06066 2.43934C5.34196 2.72064 5.5 3.10218 5.5 3.5V10C5.5 9.73478 5.39464 9.48043 5.20711 9.29289C5.01957 9.10536 4.76522 9 4.5 9H1V2ZM11 2H8C7.60218 2 7.22064 2.15804 6.93934 2.43934C6.65804 2.72064 6.5 3.10218 6.5 3.5V10C6.5 9.73478 6.60536 9.48043 6.79289 9.29289C6.98043 9.10536 7.23478 9 7.5 9H11V2Z" />
    </Svg>
  )
}

/** `icon/alert` — 안내 상자(`4056:857`) · 불러오기 실패(`4058:1409`). */
export function AlertIcon(props: IconProps) {
  return (
    <Svg viewSize={16} lineWidth={1} {...props}>
      <path d="M8 14C11.3137 14 14 11.3137 14 8C14 4.68629 11.3137 2 8 2C4.68629 2 2 4.68629 2 8C2 11.3137 4.68629 14 8 14Z" />
      <path d="M8 4.66667V8.66667M8 11H8.00667" />
    </Svg>
  )
}

/** `icon/lock` — 로그인 안내(`2464:81`) · 모달의 하한 안내(`4057:912`). */
export function LockIcon(props: IconProps) {
  return (
    <Svg viewSize={16} lineWidth={1} {...props}>
      <path d="M11.3333 7.33333H4.66667C3.93029 7.33333 3.33333 7.93029 3.33333 8.66667V12.6667C3.33333 13.403 3.93029 14 4.66667 14H11.3333C12.0697 14 12.6667 13.403 12.6667 12.6667V8.66667C12.6667 7.93029 12.0697 7.33333 11.3333 7.33333Z" />
      <path d="M5.33333 7.33333V5.33333C5.33333 4.62609 5.61428 3.94781 6.11438 3.44771C6.61448 2.94762 7.29276 2.66667 8 2.66667C8.70724 2.66667 9.38552 2.94762 9.88562 3.44771C10.3857 3.94781 10.6667 4.62609 10.6667 5.33333V7.33333" />
    </Svg>
  )
}

/** `icon/check` — 랜딩 챗봇 데모의 「물어봄」 추천 질문(FDH-306 `4684:11`). */
export function CheckIcon(props: IconProps) {
  return (
    <Svg viewSize={16} lineWidth={1.25} {...props}>
      <path d="M3.5 8.5L6.5 11.5L12.5 4.5" />
    </Svg>
  )
}

/** `icon/clock` — 소진 안내(`2464:129`). */
export function ChatClockIcon(props: IconProps) {
  return (
    <Svg viewSize={14} lineWidth={0.875} {...props}>
      <path d="M7 12.25C9.8995 12.25 12.25 9.8995 12.25 7C12.25 4.10051 9.8995 1.75 7 1.75C4.10051 1.75 1.75 4.10051 1.75 7C1.75 9.8995 4.10051 12.25 7 12.25Z" />
      <path d="M7 4.08333V7L8.75 8.16667" />
    </Svg>
  )
}

/** `icon/chevron-down` — 모달 셀렉트(`2465:301`). */
export function ChevronDownIcon(props: IconProps) {
  return (
    <Svg viewSize={12} lineWidth={0.75} {...props}>
      <path d="M3 4.5L6 7.5L9 4.5" />
    </Svg>
  )
}

/** 진행 중 표시의 점 셋(`4058:972`, 30×14) — 선이 아니라 채운 원이다. */
export function DotsIcon(props: IconProps) {
  return (
    <svg
      viewBox="0 0 30 14"
      fill="currentColor"
      xmlns="http://www.w3.org/2000/svg"
      aria-hidden
      {...props}
    >
      <circle cx="3" cy="7" r="3" />
      <circle cx="15" cy="7" r="3" />
      <circle cx="27" cy="7" r="3" />
    </svg>
  )
}
