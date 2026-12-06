import { useNavigate, useRouter } from '@tanstack/react-router'
import { useQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { AccountMenu } from '@/components/AccountMenu'
import { myProfileQueryOptions, readCachedProfile } from '@/api/users'
import { useAccountActions } from '@/hooks/use-account-actions'
import { promptCowatchLoginToJoin } from '@/hooks/use-room-join'
import { cowatchRoomLoginTarget } from '@/lib/cowatch-room-path'
import { useAuthModalStore } from '@/stores/auth-modal-store'
import { useAuthStore } from '@/stores/auth-store'

/**
 * 헤더 계정 슬롯의 **내용** — 셸(FDH-26)이 잡아 둔 자리에 주입된다(SPEC-FDH-26-shell §1 FR-5 경계).
 *
 * 3상태를 그대로 그린다: 비로그인이면 로그인 진입 버튼, 로그인이면 계정 메뉴, **미확정이면
 * 캐시가 있을 때만 계정 메뉴**다. 미확정에 로그인 버튼을 먼저 그리면 부팅 refresh가 끝나는
 * 순간 버튼이 아바타로 바뀌는 깜빡임이 남고, 반대로 미확정을 통째로 비워 두면 `yris.profile`
 * 캐시가 아무 일도 하지 않는다 — 그 캐시의 존재 이유가 바로 이 왕복 동안의 선렌더다(§2·§3.3).
 *
 * 같이보기 방 모달·채팅 화면에서 누른 로그인은 그 자리의 「로그인」과 같다 — 로그인하면 그 방으로 돌아와 클릭 없이
 * 다시 참여한다(`promptCowatchLoginToJoin`). 다른 화면의 로그인은 돌아갈 자리를 남기지 않는다(메인 착지).
 */
export function AccountArea() {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const router = useRouter()
  // 로그아웃 처리는 `/profile` 계정 관리 구역과 같은 훅이다(SPEC-FDH-209-web §3.4) — 서버 요청이
  // 실패해도 로컬 정리는 그대로 수행한다(§2 · C-4 · 케이스 23). 탈퇴 진입점은 `/profile` 하나다.
  const { logout } = useAccountActions()
  const openAuthModal = useAuthModalStore((state) => state.open)
  const isSessionResolved = useAuthStore((state) => state.isSessionResolved)
  const accessToken = useAuthStore((state) => state.accessToken)

  const isSignedIn = isSessionResolved && Boolean(accessToken)
  const { data: profile } = useQuery({
    ...myProfileQueryOptions,
    enabled: isSignedIn,
  })
  // 부팅 왕복 동안 그릴 값. 쿼리의 `initialData`와 같은 원천이라 응답이 도착하면 자연히 갈린다.
  const cachedProfile = readCachedProfile()

  // 확정 전에는 캐시가 있을 때만 그린다 — 캐시가 없으면 지난 방문에 로그인 상태가 아니었다.
  const shown = isSignedIn
    ? profile
    : isSessionResolved
      ? undefined
      : cachedProfile

  // 주소는 누른 때의 것을 읽는다 — 헤더가 이동마다 다시 그려지지 않게 구독하지 않는다.
  function handleLoginClick() {
    const { pathname, search } = router.state.location
    const room = cowatchRoomLoginTarget(pathname, search.chatOnly)
    if (room === null) {
      openAuthModal({ entry: 'account_menu' })
      return
    }
    promptCowatchLoginToJoin(room.roomId, room.returnTo, 'account_menu')
  }

  if (!shown) {
    // 프로필 조회가 아직이거나 실패했으면 자리만 유지한다 — 계정 조회 실패로 헤더가 죽지 않는다.
    if (!isSessionResolved || isSignedIn) return null
    return (
      <Button
        variant="ghost"
        type="button"
        label={t('auth.login.open')}
        onClick={handleLoginClick}
      />
    )
  }

  return (
    <AccountMenu
      profile={shown}
      onProfile={() => void navigate({ to: '/profile' })}
      onSupport={() => void navigate({ to: '/support' })}
      onLogout={() => void logout()}
    />
  )
}
