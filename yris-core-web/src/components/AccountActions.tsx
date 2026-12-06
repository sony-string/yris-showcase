import type { ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'

/**
 * 계정 관리 — 로그아웃·회원 탈퇴 진입점(SPEC-FDH-209-web §3.2 · FR-9 · 시안 `AccountAdminCard`).
 *
 * **진입점만** 둔다. 동작은 FDH-28 소유이고(PRD 비목표 3) 헤더 계정 메뉴와 같은 훅
 * (`useAccountActions`)을 쓴다. 회원 탈퇴는 이 구역이 유일한 진입점이다 — 헤더 계정 메뉴에는
 * 없다. 탈퇴 확인 모달도 여기서 띄우지 않는다 — 열림 상태와 `WithdrawConfirmModal` 렌더는
 * 라우트가 갖는다.
 *
 * 행마다 무엇이 일어나는지를 먼저 적는다 — 로그아웃은 이 브라우저에서만이고, 탈퇴는 진행도까지
 * 지워 되돌릴 수 없다(US-5.2). 누른 뒤 뜨는 확인 모달이 같은 사실을 한 번 더 묻는다.
 */

interface AccountActionsProps {
  onLogout: () => void
  onWithdrawRequest: () => void
  isWithdrawing: boolean
}

export function AccountActions({
  onLogout,
  onWithdrawRequest,
  isWithdrawing,
}: AccountActionsProps) {
  const { t } = useTranslation()

  return (
    <div className="bg-surface border-border divide-border flex flex-col divide-y rounded-2xl border">
      <ActionRow
        title={t('account.logout')}
        description={t('profile.manage.logoutDescription')}
        action={
          <Button
            variant="secondary"
            size="sm"
            type="button"
            label={t('account.logout')}
            onClick={onLogout}
          />
        }
      />
      <ActionRow
        title={t('account.withdraw')}
        isDanger
        description={t('account.withdraw.body')}
        action={
          <Button
            variant="destructive"
            size="sm"
            type="button"
            label={t('account.withdraw')}
            // 탈퇴 요청이 도는 동안 다시 열지 못하게 한다 — 삭제 요청이 두 번 나갈 자리를 없앤다.
            isDisabled={isWithdrawing}
            onClick={onWithdrawRequest}
          />
        }
      />
    </div>
  )
}

/** 설명 + 오른쪽 버튼 한 줄. 좁은 화면에선 버튼이 설명 아래로 내려간다(시안 375). */
function ActionRow({
  title,
  description,
  action,
  isDanger = false,
}: {
  title: string
  description: string
  action: ReactNode
  isDanger?: boolean
}) {
  return (
    <div className="flex flex-col items-start gap-3 px-5 py-4 sm:flex-row sm:items-center sm:gap-4">
      <div className="flex min-w-0 flex-1 flex-col gap-0.5">
        <p
          className={`text-sm font-bold ${isDanger ? 'text-error' : 'text-primary'}`}
        >
          {title}
        </p>
        <p className="text-secondary text-xs">{description}</p>
      </div>
      {action}
    </div>
  )
}
