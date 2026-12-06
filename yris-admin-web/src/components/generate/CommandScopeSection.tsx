import { RadioList, RadioListItem } from '@astryxdesign/core'
import { FormSection } from './FormSection'
import { PendingCommandPicker } from './PendingCommandPicker'
import { RADIO_HIT_AREA_CLASS } from '@/components/radio-hit-area'
import type { JobType } from './job-launch-rules'

export type CommandMode = 'all' | 'specific'

interface CommandScopeSectionProps {
  animeId: number
  jobType: JobType
  mode: CommandMode
  onModeChange: (mode: CommandMode) => void
  selectedCommandIds: string[]
  onSelectedCommandIdsChange: (commandIds: string[]) => void
}

/**
 * 검수 명령 범위 구획 — 증분 잡만 명령을 소화하므로 온보딩에서는 통째로 잠긴다.
 *
 * 목록은 「특정 명령만」을 고른 뒤에 부른다. 전량 소화가 기본이라 그 전에는 목록이 판단을
 * 바꾸지 않기 때문이다.
 */
export function CommandScopeSection({
  animeId,
  jobType,
  mode,
  onModeChange,
  selectedCommandIds,
  onSelectedCommandIdsChange,
}: CommandScopeSectionProps) {
  const isOnboarding = jobType === 'onboarding'

  return (
    <FormSection
      chip="증분 선택"
      title="검수 명령 범위"
      contractName="command_scope"
    >
      <RadioList
        label="검수 명령 범위 모드"
        isLabelHidden
        orientation="horizontal"
        value={mode}
        isDisabled={isOnboarding}
        onChange={(value) =>
          onModeChange(value === 'specific' ? 'specific' : 'all')
        }
      >
        <RadioListItem
          label="미소화 전체(기본)"
          value="all"
          className={RADIO_HIT_AREA_CLASS}
        />
        <RadioListItem
          label="특정 명령만"
          value="specific"
          className={RADIO_HIT_AREA_CLASS}
        />
      </RadioList>

      {isOnboarding && (
        <p className="text-secondary text-[11px]">
          검수 명령 소화는 증분 잡 전용입니다
        </p>
      )}

      {!isOnboarding && mode === 'specific' && (
        <PendingCommandPicker
          animeId={animeId}
          selectedCommandIds={selectedCommandIds}
          onChange={onSelectedCommandIdsChange}
        />
      )}
    </FormSection>
  )
}
