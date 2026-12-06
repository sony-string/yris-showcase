import { useTranslation } from 'react-i18next'
import { Token } from '@astryxdesign/core/Token'
import type { Account } from '@/schemas/user-profile'

/**
 * 계정 정보 — 이름·이메일·로그인 수단을 **읽기 전용**으로 보인다(SPEC-FDH-209-web §3.2 · FR-1).
 *
 * 셋 다 소셜 계정에서 온 사실이라 이 화면에서 바뀌지 않는다(PRD 비목표 5) — 입력칸이 아니라
 * 이름-값 목록(`<dl>`)이다. 시안(`AccountCard`)은 라벨 없이 이름을 크게·이메일을 작게 보이고
 * 로그인 수단을 오른쪽 배지로 두므로, 라벨은 보조기술에만 남긴다.
 *
 * 값이 비는 경우가 계약상 없으므로 빈 상태 분기를 두지 않는다. `account` 자체가 없는 옛 서버
 * 응답은 라우트가 이 카드를 그리지 않는 것으로 처리한다(§9).
 *
 * 로그인 수단 문구는 `provider` 값을 소문자로 바꿔 화면 리소스에서 찾는다(decisions.md D-43) —
 * 서버가 표시 문구를 싣지 않는다.
 */

interface AccountInfoCardProps {
  account: Account
}

export function AccountInfoCard({ account }: AccountInfoCardProps) {
  const { t } = useTranslation()

  return (
    <dl className="bg-surface border-border flex flex-col gap-3 rounded-2xl border px-6 py-5 sm:flex-row sm:items-center sm:gap-4">
      <div
        data-clarity-mask="true"
        className="flex min-w-0 flex-1 flex-col gap-1"
      >
        <dt className="sr-only">{t('profile.field.name')}</dt>
        <dd className="text-primary text-lg font-bold">{account.name}</dd>
        <dt className="sr-only">{t('profile.field.email')}</dt>
        <dd className="text-secondary truncate text-xs">{account.email}</dd>
      </div>
      <div className="flex">
        <dt className="sr-only">{t('profile.field.loginMethod')}</dt>
        <dd>
          <Token
            color="gray"
            label={t(`profile.provider.${account.provider.toLowerCase()}`)}
          />
        </dd>
      </div>
    </dl>
  )
}
