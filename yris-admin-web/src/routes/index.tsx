import { createFileRoute, redirect } from '@tanstack/react-router'

/**
 * 루트는 첫 메뉴로 보낸다 (SPEC-FDH-131-shell §2 · FR-2).
 * 컴포넌트를 렌더한 뒤 이동하면 빈 화면이 한 번 깜빡이므로 `beforeLoad`에서 던진다.
 */
export const Route = createFileRoute('/')({
  beforeLoad: () => {
    throw redirect({ to: '/anime' })
  },
})
