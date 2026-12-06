import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { HandoffScreen } from '@/components/handoff/HandoffScreen'
import { openWebLobby } from '@/lib/handoff/web-lobby'

/** P25 — 재동의 필요. 웹에서 동의하면 쿠키 감시로 보던 방에 돌아온다(US-5 AC7). */
export function ReconsentScreen() {
  const { t } = useTranslation()

  return (
    <HandoffScreen code="P25">
      <p className="text-primary text-base">{t('panel.reconsent.body')}</p>
      <Button
        label={t('panel.reconsent.cta')}
        variant="primary"
        onClick={openWebLobby}
      />
    </HandoffScreen>
  )
}
