import {
  Button,
  CheckboxInput,
  SegmentedControl,
  SegmentedControlItem,
  Selector,
  Switch,
} from '@astryxdesign/core'
import { REVIEW_MESSAGES } from './messages'

export interface AxisState {
  boundary: number
  lang: string
  unreviewedOnly: boolean
}

interface AxisBarProps extends AxisState {
  maxBoundary: number
  /** 경계 회차의 사용자에게 보이는 번호(`S2 · 0화`). 못 만들면 `null`이고 항목에 붙이지 않는다. */
  labelOf?: (boundary: number) => string | null
  areShortcutsEnabled: boolean
  onBoundaryChange: (boundary: number) => void
  onLangChange: (lang: string) => void
  onUnreviewedOnlyChange: (unreviewedOnly: boolean) => void
  onShortcutsChange: (areEnabled: boolean) => void
}

/** 화면이 지원하는 언어 축 2종 — 계약의 뷰 축이 ko·en 둘이다. */
const LANGS = ['ko', 'en']

const SHORTCUT_HINT = '단축키 · J/K 블록 이동 · A 승인 · R 적재'

/**
 * 축 바 — 경계 회차·언어·미검수만·회차 이동·단축키 켬끔.
 *
 * 회차 이동은 언어를 유지한 채 그 경계의 첫 블록으로 착지한다(블록 선택을 지운다).
 */
export function AxisBar({
  boundary,
  lang,
  unreviewedOnly,
  maxBoundary,
  labelOf,
  areShortcutsEnabled,
  onBoundaryChange,
  onLangChange,
  onUnreviewedOnlyChange,
  onShortcutsChange,
}: AxisBarProps) {
  const boundaryOptions = Array.from({ length: maxBoundary }, (_, index) => {
    const label = labelOf?.(index + 1)
    return {
      value: String(index + 1),
      label: `${index + 1}화까지 본 사용자 기준${label ? ` · ${label}` : ''}`,
    }
  })

  return (
    <section
      aria-label="검수 축"
      className="border-border bg-surface flex flex-wrap items-center gap-4 rounded-lg border px-5 py-3"
    >
      {/* 라벨을 필드 위가 아니라 옆에 세워 축 바가 한 줄로 남게 한다 — 읽는 이름은 그대로다. */}
      <div className="flex items-center gap-2">
        <span className="text-secondary text-[12px] whitespace-nowrap">
          경계
        </span>
        <Selector
          label="경계"
          isLabelHidden
          size="sm"
          width={280}
          options={boundaryOptions}
          value={String(boundary)}
          onChange={(value) => onBoundaryChange(Number(value))}
        />
      </div>

      <SegmentedControl
        label="언어"
        size="sm"
        value={lang}
        onChange={onLangChange}
      >
        {LANGS.map((code) => (
          <SegmentedControlItem
            key={code}
            value={code}
            label={code.toUpperCase()}
          />
        ))}
      </SegmentedControl>

      <CheckboxInput
        label="미검수만 보기"
        value={unreviewedOnly}
        onChange={onUnreviewedOnlyChange}
      />

      <div className="ml-auto flex items-center gap-3">
        <Switch
          label="단축키"
          isLabelHidden
          value={areShortcutsEnabled}
          onChange={onShortcutsChange}
        />
        <span className="text-secondary text-[12px]">
          {areShortcutsEnabled ? SHORTCUT_HINT : REVIEW_MESSAGES.shortcutsOff}
        </span>
        <Button
          variant="secondary"
          size="sm"
          label="이전 회차"
          isDisabled={boundary <= 1}
          onClick={() => onBoundaryChange(boundary - 1)}
        />
        <Button
          variant="secondary"
          size="sm"
          label="다음 회차"
          isDisabled={boundary >= maxBoundary}
          onClick={() => onBoundaryChange(boundary + 1)}
        />
      </div>
    </section>
  )
}
