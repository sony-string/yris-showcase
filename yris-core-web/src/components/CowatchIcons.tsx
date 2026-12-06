import type { SVGProps } from 'react'

/**
 * 같이보기 로비·메인 블록의 작은 아이콘 — Figma(Yris `KlK94NKv8MaH9RHiPjRbYY`)에서 내보낸 벡터.
 *
 * Astryx 레지스트리에 없는 모양만 둔다. 시안의 선 색만 `currentColor`로 바꿔 담는 글씨 색을 따르게
 * 했고, 선 굵기·끝 모양·이음 모양은 시안 값 그대로다 — 아이콘마다 달라서 공용 래퍼로 묶지 않는다.
 */

type IconProps = SVGProps<SVGSVGElement>

/** 시청자 수 알약의 두 사람 — `icon/users`(252/RoomCard `3364:2029`). */
export function UsersIcon(props: IconProps) {
  return (
    <svg
      viewBox="0 0 11 11"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      aria-hidden
      {...props}
    >
      <path
        d="M4.125 5.27083C5.01096 5.27083 5.72917 4.55262 5.72917 3.66667C5.72917 2.78071 5.01096 2.0625 4.125 2.0625C3.23904 2.0625 2.52083 2.78071 2.52083 3.66667C2.52083 4.55262 3.23904 5.27083 4.125 5.27083Z"
        stroke="currentColor"
        strokeWidth="1.00833"
      />
      <path
        d="M1.14583 9.16667C1.14583 7.51667 2.475 6.1875 4.125 6.1875C5.775 6.1875 7.10417 7.51667 7.10417 9.16667"
        stroke="currentColor"
        strokeWidth="1.00833"
      />
      <path
        d="M7.79167 5.27083C8.42449 5.27083 8.9375 4.75783 8.9375 4.125C8.9375 3.49217 8.42449 2.97917 7.79167 2.97917C7.15884 2.97917 6.64583 3.49217 6.64583 4.125C6.64583 4.75783 7.15884 5.27083 7.79167 5.27083Z"
        stroke="currentColor"
        strokeWidth="1.00833"
      />
      <path
        d="M7.10417 6.64583C8.47917 6.64583 9.625 7.74583 9.625 9.16667"
        stroke="currentColor"
        strokeWidth="1.00833"
      />
    </svg>
  )
}

/** 방 카드 비번방 알약의 작은 자물쇠 — `icon/lock`(252/RoomCard `3364:2023`, 10×10). */
export function SmallLockIcon(props: IconProps) {
  return (
    <svg
      viewBox="0 0 10 10"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      aria-hidden
      {...props}
    >
      <path
        d="M7.08333 4.58333H2.91667C2.45643 4.58333 2.08333 4.95643 2.08333 5.41667V7.91667C2.08333 8.3769 2.45643 8.75 2.91667 8.75H7.08333C7.54357 8.75 7.91667 8.3769 7.91667 7.91667V5.41667C7.91667 4.95643 7.54357 4.58333 7.08333 4.58333Z"
        stroke="currentColor"
      />
      <path
        d="M3.33333 4.58333V2.91667C3.33333 2.47464 3.50893 2.05072 3.82149 1.73816C4.13405 1.42559 4.55797 1.25 5 1.25C5.44203 1.25 5.86595 1.42559 6.17851 1.73816C6.49107 2.05072 6.66667 2.47464 6.66667 2.91667V4.58333"
        stroke="currentColor"
      />
    </svg>
  )
}

/** 열린 방 없음 화면의 텔레비전 — `icon/tv`(1f `3375:4284`, 40×40). */
export function MonitorIcon(props: IconProps) {
  return (
    <svg
      viewBox="0 0 40 40"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      aria-hidden
      {...props}
    >
      <path
        d="M31.6667 8.33333H8.33333C6.49238 8.33333 5 9.82572 5 11.6667V25C5 26.841 6.49238 28.3333 8.33333 28.3333H31.6667C33.5076 28.3333 35 26.841 35 25V11.6667C35 9.82572 33.5076 8.33333 31.6667 8.33333Z"
        stroke="currentColor"
        strokeWidth="3"
      />
      <path
        d="M13.3333 35H26.6667M20 28.3333V35"
        stroke="currentColor"
        strokeWidth="3"
      />
    </svg>
  )
}

/** 검색·조건 결과 없음 화면의 찡그린 얼굴 — EmptyState 컴포넌트의 `icon/empty`(`430:79`, 32×32). */
export function FrownIcon(props: IconProps) {
  return (
    <svg
      viewBox="0 0 32 32"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      aria-hidden
      {...props}
    >
      <path
        d="M16 28C22.6274 28 28 22.6274 28 16C28 9.37258 22.6274 4 16 4C9.37258 4 4 9.37258 4 16C4 22.6274 9.37258 28 16 28Z"
        stroke="currentColor"
        strokeWidth="2.66667"
      />
      <path
        d="M12 13.3333H12.0133M20 13.3333H20.0133M12.6667 20.6667C13.6 19.7333 14.8 19.3333 16 19.3333C17.2 19.3333 18.4 19.7333 19.3333 20.6667"
        stroke="currentColor"
        strokeWidth="2.66667"
        strokeLinecap="round"
      />
    </svg>
  )
}

/**
 * 캐러셀 화살표 — 원 배경 없는 가는 꺾쇠. 252/CowatchSpotlight의 `nav/next`(`3460:6155`)·`nav/prev`
 * (`3460:6154`). 벡터는 9×20이고, 굵기 2인 선이 양쪽으로 1씩 넘쳐 상자는 11×22다. 아래(`down`)는 같은 꺾쇠를
 * 눕힌 22×11 — 스크롤 힌트(PRD-FDH-351 SD-1)가 같은 모양을 빌려 쓴다.
 */
export function ThinChevronIcon({
  direction,
  ...props
}: IconProps & { direction: 'left' | 'right' | 'down' }) {
  return (
    <svg
      viewBox={direction === 'down' ? '0 0 22 11' : '0 0 11 22'}
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      aria-hidden
      {...props}
    >
      <path
        d={
          direction === 'left'
            ? 'M10 1.00001L1 11L10 21'
            : direction === 'right'
              ? 'M1.00001 1.00001L10 11L1.00001 21'
              : 'M1 1.00001L11 10L21 1.00001'
        }
        stroke="currentColor"
        strokeWidth="2"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  )
}

/** 3a 비번방 배지의 자물쇠 — `icon/lock`(3a `3362:14355`, 24×24). 카드 알약의 10×10 판과 끝 모양이 다르다. */
export function LockIcon(props: IconProps) {
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      aria-hidden
      {...props}
    >
      <path
        d="M17 11H7C5.89543 11 5 11.8954 5 13V19C5 20.1046 5.89543 21 7 21H17C18.1046 21 19 20.1046 19 19V13C19 11.8954 18.1046 11 17 11Z"
        stroke="currentColor"
        strokeWidth="2"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
      <path
        d="M8 11V7C8 5.93913 8.42143 4.92172 9.17157 4.17157C9.92172 3.42143 10.9391 3 12 3C13.0609 3 14.0783 3.42143 14.8284 4.17157C15.5786 4.92172 16 5.93913 16 7V11"
        stroke="currentColor"
        strokeWidth="2"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  )
}

/** 강퇴 화면의 금지 표시 — `icon/ban`(3d `3373:4390`, 44×44). */
export function ProhibitIcon(props: IconProps) {
  return (
    <svg
      viewBox="0 0 44 44"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      aria-hidden
      {...props}
    >
      <path
        d="M22 40.3333C32.1252 40.3333 40.3333 32.1252 40.3333 22C40.3333 11.8748 32.1252 3.66667 22 3.66667C11.8748 3.66667 3.66667 11.8748 3.66667 22C3.66667 32.1252 11.8748 40.3333 22 40.3333Z"
        stroke="currentColor"
        strokeWidth="3.66667"
      />
      <path
        d="M10.0833 10.0833L33.9167 33.9167"
        stroke="currentColor"
        strokeWidth="3.66667"
      />
    </svg>
  )
}

/** 없는 방 화면의 돋보기(−) — 4b의 이름 없는 frame(`3388:4761`, 44×44). */
export function SearchMinusIcon(props: IconProps) {
  return (
    <svg
      viewBox="0 0 44 44"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      aria-hidden
      {...props}
    >
      <path
        d="M20.1667 33C27.2543 33 33 27.2543 33 20.1667C33 13.079 27.2543 7.33333 20.1667 7.33333C13.079 7.33333 7.33333 13.079 7.33333 20.1667C7.33333 27.2543 13.079 33 20.1667 33Z"
        stroke="currentColor"
        strokeWidth="3.66667"
      />
      <path
        d="M36.6667 36.6667L30.25 30.25"
        stroke="currentColor"
        strokeWidth="3.66667"
      />
      <path
        d="M15.5833 20.1667H24.75"
        stroke="currentColor"
        strokeWidth="3.66667"
      />
    </svg>
  )
}

/**
 * 2d 방 만들기 완료의 체크 — `icon/check`(2d `3372:3535`, 44×44). 고객센터 완료 화면의 윤곽 체크와
 * 굵기가 달라 따로 둔다.
 */
export function DoneCheckIcon(props: IconProps) {
  return (
    <svg
      viewBox="0 0 44 44"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      aria-hidden
      {...props}
    >
      <path
        d="M22 40.3333C32.1252 40.3333 40.3333 32.1252 40.3333 22C40.3333 11.8748 32.1252 3.66667 22 3.66667C11.8748 3.66667 3.66667 11.8748 3.66667 22C3.66667 32.1252 11.8748 40.3333 22 40.3333Z"
        stroke="currentColor"
        strokeWidth="3.66667"
      />
      <path
        d="M14.6667 22.9167L19.25 27.5L29.3333 17.4167"
        stroke="currentColor"
        strokeWidth="3.66667"
      />
    </svg>
  )
}

/** 「채팅으로 참여」의 말풍선 — 채팅 참여 시안(FDH-344 PcEntry·Entry, 24×24). */
export function ChatBubbleIcon(props: IconProps) {
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      aria-hidden
      {...props}
    >
      <path
        d="M21 12a8 8 0 0 1-11.6 7.1L4 20.5l1.4-4.9A8 8 0 1 1 21 12z"
        stroke="currentColor"
        strokeWidth="2.1"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  )
}

/** 휴대폰 채팅 참여 안내의 휴대폰 — 채팅 참여 시안(FDH-344 Entry, 24×24). */
export function PhoneIcon(props: IconProps) {
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      aria-hidden
      {...props}
    >
      <g
        stroke="currentColor"
        strokeWidth="1.9"
        strokeLinecap="round"
        strokeLinejoin="round"
      >
        <rect x="6" y="2.5" width="12" height="19" rx="2.5" />
        <rect x="9.5" y="5.5" width="6" height="4" rx="1" />
        <path d="M11 18.5h2" />
      </g>
    </svg>
  )
}

/** PC 채팅 참여 안내의 브라우저 창 — 채팅 참여 시안(FDH-344 PcEntry, 24×24). */
export function BrowserIcon(props: IconProps) {
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      aria-hidden
      {...props}
    >
      <g
        stroke="currentColor"
        strokeWidth="1.9"
        strokeLinecap="round"
        strokeLinejoin="round"
      >
        <rect x="3" y="4" width="18" height="16" rx="2" />
        <path d="M3 9h18" />
        <path d="M6.5 6.5h.01M9.5 6.5h.01" />
      </g>
    </svg>
  )
}
