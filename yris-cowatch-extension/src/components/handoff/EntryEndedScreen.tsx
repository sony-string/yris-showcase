import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { HandoffScreen } from '@/components/handoff/HandoffScreen'
import { openWebLobby } from '@/lib/handoff/web-lobby'

/** 입장 결과 「방이 끝났어요」(404·409) — 「같이보기 목록으로」는 새 탭, 결과는 그대로 둔다. */
export function EntryEndedScreen() {
  const { t } = useTranslation()

  return (
    <HandoffScreen code="방이 끝났어요">
      <p className="text-primary text-base">{t('panel.entryEnded.body')}</p>
      <Button
        label={t('panel.toLobby')}
        variant="secondary"
        onClick={openWebLobby}
      />
    </HandoffScreen>
  )
}
