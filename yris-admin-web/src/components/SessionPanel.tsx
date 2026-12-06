import { useMutation, useQuery } from '@tanstack/react-query'
import { adminSessionQueryOptions, logout } from '@/api/auth'
import { endSession } from '@/lib/session-end'
import { useRemainingTime } from '@/lib/use-remaining-time'
import type { AdminSession } from '@/schemas/auth'

/**
 * 사이드바 하단 계정 푸터 — 계정 ID · 세션 남은 시간 · 로그아웃 (FR-7 · US-3).
 *
 * 조형의 정본은 Figma `Admin / Sidebar / Account Footer`(node 1353:9)와 그 DETAIL 프레임
 * (node 1360:29) 실측이다. 로그아웃에 확인 모달을 걸지 않는다 — 되돌리기 어려운 조작이 아니다.
 */

/** 어드민 웹에는 i18n을 두지 않으므로 문구를 코드에 직접 쓴다(FDH-131 확정). */
const LOGOUT_FAILURE_MESSAGE = '로그아웃하지 못했습니다. 다시 시도해 주세요'

export function SessionPanel() {
  const { data: session } = useQuery(adminSessionQueryOptions)

  // 가드가 이미 채워 둔 캐시를 읽는다. 비어 있는 구간은 로그인 경로뿐이고 거기서는 사이드바
  // 자체가 렌더되지 않는다(`__root.tsx` 골격 분기).
  if (!session) return null

  return <SessionPanelBody session={session} />
}

/** 훅이 만료 시각을 요구해 세션이 확정된 뒤로 분리한다 — 훅 호출을 조건 뒤에 두지 않는다. */
function SessionPanelBody({ session }: { session: AdminSession }) {
  const remainingLabel = useRemainingTime(session.expiresAt)
  const logoutMutation = useMutation({
    mutationFn: logout,
    // ⚠ 서버가 200을 준 경우에만 화면을 정리한다(ARCH §6 D-8). 세션 쿠키가 HttpOnly라
    // FE에는 그것을 지울 수단이 없어, 실패한 채 정리하면 "끊긴 줄 알았는데 살아 있는 세션"이 된다.
    onSuccess: () => endSession(),
  })

  function handleLogoutClick() {
    logoutMutation.mutate()
  }

  return (
    <div className="mt-auto flex flex-col gap-2">
      {/* 칩 배경·테두리는 시안 변수 `alpha/white-10`이다. FDH-131이 같은 값을 먼저 쓰면서
          `--color-nav-border`로 이름 붙였으므로 그것을 그대로 쓴다 — 같은 색에 이름을 하나
          더 만들면 나중에 한쪽만 바뀐다(SPEC-FDH-131-setup §3 ③). */}
      <div className="bg-nav-border flex items-center gap-2 rounded-md p-3">
        <div className="flex min-w-0 flex-1 flex-col gap-0.5">
          <p className="text-nav-text-muted text-[9px] leading-[normal] font-medium tracking-[1.08px]">
            로그인 계정
          </p>
          <p className="text-nav-text truncate text-[13px] leading-[normal] font-bold">
            {session.accountId}
          </p>
          <p className="text-nav-text-muted text-[10px] leading-[normal] font-medium">
            {remainingLabel}
          </p>
        </div>

        {/* 실패해도 비활성으로 만들지 않는다 — 서버 계약이 멱등이라 재시도가 안전하다(ARCH §5).
            Astryx Button을 쓰지 않는 이유는 시안이 버튼이 아니라 테두리만 있는 pill 칩이고
            (px 9 · py 5 · 10px), 그 조형이 Astryx의 어느 variant·size와도 맞지 않아서다. */}
        <button
          type="button"
          onClick={handleLogoutClick}
          className="border-nav-border text-nav-text-muted shrink-0 rounded-full border px-[9px] py-[5px] text-[10px] leading-[normal] font-medium"
        >
          로그아웃
        </button>
      </div>

      {logoutMutation.isError && (
        <p
          role="alert"
          className="text-brand-coral px-1 text-[10px] font-medium"
        >
          {LOGOUT_FAILURE_MESSAGE}
        </p>
      )}
    </div>
  )
}
