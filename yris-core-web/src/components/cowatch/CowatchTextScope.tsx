import type { ReactNode } from 'react'

/**
 * 같이보기 화면의 한국어 줄바꿈 범위 — 로비·메인 블록·넘김 안내 화면이 제 내용을 이것으로 감싼다.
 *
 * 한국어를 낱말 가운데서 끊지 않고 띄어쓰기에서만 줄을 바꾼다(keep-all). 한 줄에 다 들어가지 않는
 * 붙여 쓴 문자열(긴 방 제목·주소)만 아무 데서나 끊는다(overflow-wrap:anywhere) — 이 둘을 함께 걸면
 * 한국어의 최소 폭이 지금처럼 한 글자로 남아, 좁은 폭에서 가로 넘침이 새로 생기지 않는다. 대신 영어
 * 낱말의 최소 폭도 한 글자가 되어, 가로 flex에서 줄어드는 짧은 항목(배지·나란한 카드)은 낱말 가운데서
 * 끊길 수 있다. 그런 자리는 제자리에서 줄어들지 않게 두거나 break-word로 덮는다.
 *
 * 두 속성은 상속된다. 같이보기 모달·드롭다운은 포털 없이 이 범위 안에서 열려 함께 따른다.
 * 레이아웃에 끼지 않게 상자 없이(`display: contents`) 둔다 — 자식이 그대로 부모의 흐름에 놓인다.
 */
export function CowatchTextScope({ children }: { children: ReactNode }) {
  return <div className="contents wrap-anywhere break-keep">{children}</div>
}
