import { Button } from '@astryxdesign/core/Button'
import { Icon } from '@astryxdesign/core/Icon'
import { useTranslation } from 'react-i18next'
import { KEY_PREFIX } from '@/sync/bar/bar-model'

interface SyncToggleProps {
  expanded: boolean
  onToggle(): void
}

/** 싱크 바 접기·펼치기(Figma `FDH233/SyncToggle` Open·Closed). */
export function SyncToggle({ expanded, onToggle }: SyncToggleProps) {
  const { t } = useTranslation()
  const label = t(KEY_PREFIX + (expanded ? 'button.collapse' : 'button.expand'))

  return (
    <Button
      label={label}
      variant="ghost"
      size="sm"
      isIconOnly
      aria-expanded={expanded}
      icon={
        // 뒤집기는 감싼 span에 건다 — Astryx `Icon`은 이름으로 고른 아이콘에 넘긴 className을 제 클래스로 덮어쓴다.
        <span className={`inline-flex ${expanded ? 'rotate-180' : ''}`}>
          <Icon icon="chevronDown" size="sm" />
        </span>
      }
      onClick={onToggle}
    />
  )
}
