import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { HandoffScreen } from '@/components/handoff/HandoffScreen'

interface RetryScreenProps {
  /** `P26`(연결 실패) 또는 입장 오류 자리 이름. */
  code: string
  onRetry: () => void
}

/** 「서버에 연결하지 못했어요」·「다시 시도」 — P26은 재발급을, 입장 오류는 같은 고르기를 다시 한다. */
export function RetryScreen({ code, onRetry }: RetryScreenProps) {
  const { t } = useTranslation()

  return (
    <HandoffScreen code={code}>
      <p className="text-primary text-base">{t('panel.retry.body')}</p>
      <Button
        label={t('panel.retry.cta')}
        variant="secondary"
        onClick={onRetry}
      />
    </HandoffScreen>
  )
}
