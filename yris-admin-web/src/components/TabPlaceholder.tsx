interface TabPlaceholderProps {
  /** 탭 이름. 원천은 `lib/workspace-tabs.ts` 하나다 — 자식 라우트가 문자열을 새로 쓰지 않는다. */
  label: string
}

/**
 * 목적지 화면이 아직 없는 탭의 자리 (FR-7 · SD-3).
 *
 * 이름 한 줄만 렌더한다 — 목록·폼·필터·조회를 두지 않는다. 조형은 셸의 라우트 선례
 * (`routes/curation.tsx` 등)와 같게 두어, 하위 FDH-137~146이 이 자리를 채울 때 제목 줄이
 * 그대로 이어지게 한다.
 */
export function TabPlaceholder({ label }: TabPlaceholderProps) {
  return <h1 className="text-primary text-[26px] font-bold">{label}</h1>
}
