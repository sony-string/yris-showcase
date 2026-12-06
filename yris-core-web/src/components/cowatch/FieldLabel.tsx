import type { ReactNode } from 'react'

/**
 * 같이보기 모달의 칸 라벨 — 모든 칸이 같은 한 가지 모양(14 Bold 기본 글자색)이다.
 *
 * `htmlFor`가 있으면 입력과 잇는 `label`, 없으면(칸이 여럿이거나 이름을 따로 주는 선택 칸) 글씨만
 * 둔다. `id`는 선택 칸이 이 라벨을 이름으로 가리킬 때 쓴다.
 */
export function FieldLabel({
  children,
  htmlFor,
  id,
}: {
  children: ReactNode
  htmlFor?: string
  id?: string
}) {
  const className = 'text-primary text-base font-bold'
  return htmlFor === undefined ? (
    <p id={id} className={className}>
      {children}
    </p>
  ) : (
    <label id={id} htmlFor={htmlFor} className={className}>
      {children}
    </label>
  )
}
