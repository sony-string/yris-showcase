import { useTranslation } from 'react-i18next'
import { Switch } from '@astryxdesign/core/Switch'
import { FieldLabel } from './FieldLabel'

/**
 * 방 만들기 「입장 알림」 칸(SPEC-FDH-237-join-ui §3.4 · 입장 알림 시안 1) — 방 종류 카드와 같은 테두리 카드 안에
 * 제목·설명과 오른쪽 스위치. 끈 채 만들면 생성 흐름이 방 설정에 저장한다.
 */
export function JoinNoticeField({
  value,
  onChange,
  isDisabled,
}: {
  value: boolean
  onChange: (next: boolean) => void
  isDisabled: boolean
}) {
  const { t } = useTranslation()
  return (
    <div className="flex flex-col gap-2">
      <FieldLabel>{t('cowatch.create.joinNotice.label')}</FieldLabel>
      <div className="border-border rounded-md border px-4 py-3.5">
        <Switch
          label={t('cowatch.create.joinNotice.title')}
          description={t('cowatch.create.joinNotice.description')}
          labelPosition="start"
          labelSpacing="spread"
          value={value}
          isDisabled={isDisabled}
          onChange={(next) => onChange(next)}
        />
      </div>
    </div>
  )
}
