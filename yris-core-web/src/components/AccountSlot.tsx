import { Component } from 'react'
import type { ReactNode } from 'react'

/**
 * 헤더 우측 계정 슬롯 — **자리·치수·삽입 계약만** 소유한다(SPEC-FDH-26-shell §1 FR-5 경계).
 *
 * 슬롯 **내용**(계정 메뉴·로그인 진입점·`GET /v1/users/me` 소비)은 FDH-28이 `children`으로
 * 주입한다. 셸은 그 내부를 알지 않고, 비어 있어도 죽지 않는다(NFR-4).
 *
 * 치수는 **고정 폭이 아니라 최대 폭**이다(SPEC-FDH-128-fe §3.7 · 2b 택일로 이 슬라이스가 개정).
 * 표시 축이 아바타에서 닉네임으로 바뀌면서 내용 폭이 이름 길이를 따라가게 됐다 — 84px 고정으로는
 * 두 글자만 들어간다. 최대 폭을 못박으면 레이아웃 시프트를 막는 원래 목적(NFR-1·NFR-3)은
 * 그대로다: 슬롯은 그 값을 절대 넘지 않고 헤더 높이도 변하지 않는다(E2E `shell.spec.ts`).
 * `min-w-0`이 없으면 flex 자식이 내용 폭 아래로 줄지 않아 최대 폭이 무시된다.
 */

interface AccountSlotProps {
  children?: ReactNode
}

export function AccountSlot({ children }: AccountSlotProps) {
  return (
    <div
      data-testid="account-slot"
      className="flex h-11 max-w-22 min-w-0 shrink-0 items-center justify-end md:max-w-40"
    >
      <AccountSlotBoundary>{children}</AccountSlotBoundary>
    </div>
  )
}

/**
 * 중립 placeholder — 예약 치수만 지키고 보조기술에는 읽히지 않는다(케이스 8).
 *
 * 시안의 Guest 상태는 이 자리에 '로그인' 고스트 버튼(높이 44 · 좌우 여백 16)을 그린다.
 * 그 버튼은 FDH-28이 주입하므로 셸은 같은 크기의 **빈 자리**만 잡는다 — 스켈레톤을 칠하면
 * 로그인 UI가 오는 자리에 정체불명의 회색 덩어리가 남는다.
 */
function AccountSlotPlaceholder() {
  return (
    <div
      data-testid="account-slot-placeholder"
      aria-hidden="true"
      className="size-full"
    />
  )
}

/**
 * 주입 노드의 렌더 예외를 슬롯 안에 가둔다(케이스 9 — 결정 2026-07-25 '강화 유지').
 *
 * 셸의 `errorComponent`로 승격시키면 계정 조회 실패 하나로 화면 전체가 오류 화면이 된다.
 * React 에러바운더리는 클래스 컴포넌트로만 만들 수 있어 여기만 함수 선언식 규약의 예외다
 * (`conventions.md` §4).
 */
class AccountSlotBoundary extends Component<
  { children?: ReactNode },
  { hasError: boolean }
> {
  state = { hasError: false }

  static getDerivedStateFromError() {
    return { hasError: true }
  }

  render() {
    if (this.state.hasError || !this.props.children) {
      return <AccountSlotPlaceholder />
    }
    return this.props.children
  }
}
