import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { HandoffScreen } from '@/components/handoff/HandoffScreen'
import { openWebLobby } from '@/lib/handoff/web-lobby'

/** P24 — 로그아웃. 웹에서 로그인하면 쿠키 감시로 보던 방에 돌아온다(SD-7). */
export function SignInScreen() {
  const { t } = useTranslation()

  return (
    <HandoffScreen code="P24">
      <p className="text-primary text-base">{t('panel.signIn.body')}</p>
      <Button
        label={t('panel.signIn.cta')}
        variant="primary"
        onClick={openWebLobby}
      />
    </HandoffScreen>
  )
}
