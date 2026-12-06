import { MultiSelector } from '@astryxdesign/core/MultiSelector'
import { Selector } from '@astryxdesign/core/Selector'
import { Switch } from '@astryxdesign/core/Switch'
import { TextArea } from '@astryxdesign/core/TextArea'
import type { EntityNames } from '@/schemas/fact-list'
import type { IndexedFieldRule } from './field-rows'

interface FactFieldControlProps {
  rule: IndexedFieldRule
  value: unknown
  /** 지금 활성 값 — 목록 밖 현재 값을 선택지로 남길 때 본다. */
  activeValue: unknown
  error: string | null
  entityNames: EntityNames
  onChange: (value: unknown) => void
}

function labelOf(rule: IndexedFieldRule) {
  const name = rule.labelKo ?? rule.field
  // Astryx의 isRequired는 영문 "Required"를 붙인다 — 필수는 이름표 글로 밝힌다.
  const isRequired =
    (rule.valueKind === 'text' && !rule.allowEmpty) ||
    ((rule.valueKind === 'text_list' || rule.valueKind === 'closed_many') &&
      (rule.minItems ?? 0) > 0)
  return isRequired ? `${name} (필수)` : name
}

/** 닫힌 값 선택지 — 허용 값(한국어 이름표) + 지금 값 중 목록 밖 값은 그대로 남긴다. */
function closedOptions(rule: IndexedFieldRule, current: unknown[]) {
  const allowed = rule.allowedValues.map((option) => ({
    value: option.value,
    label: option.labelKo ?? option.value,
  }))
  const known = new Set(allowed.map((option) => option.value))
  const outside = current
    .map(String)
    .filter((value) => value !== '' && !known.has(value))
    .map((value) => ({ value, label: `${value} (목록 밖)` }))
  return [...allowed, ...outside]
}

function asList(value: unknown) {
  if (Array.isArray(value)) return value
  return value === null || value === undefined || value === '' ? [] : [value]
}

function ReadOnly({
  label,
  text,
  hint,
}: {
  label: string
  text: string
  hint?: string
}) {
  return (
    <div className="flex flex-col gap-0.5 text-[12.5px]">
      <span className="text-secondary">{label}</span>
      <span className="text-primary">{text}</span>
      {hint && <span className="text-secondary text-[12px]">{hint}</span>}
    </div>
  )
}

/** 참조 값 — 「{한국어} ({영어})」, 등록 이름이 없으면 「{식별자} (등록 이름 없음)」. */
function describeRef(value: unknown, entityNames: EntityNames) {
  return asList(value)
    .map((id) => {
      const name = entityNames[String(id)]
      if (!name) return `${String(id)} (등록 이름 없음)`
      return name.ko ? `${name.ko} (${name.en})` : name.en
    })
    .join(', ')
}

/**
 * 칸 하나 — 값 종류가 칸을 정한다. 닫힌 값은 목록에서 고르고, 글은 입력 칸, 참조·코드 소유·모르는
 * 종류는 읽기 전용이다.
 */
export function FactFieldControl({
  rule,
  value,
  activeValue,
  error,
  entityNames,
  onChange,
}: FactFieldControlProps) {
  const label = labelOf(rule)
  const status = error ? { type: 'error' as const, message: error } : undefined

  switch (rule.valueKind) {
    case 'text':
      return (
        <TextArea
          label={label}
          value={typeof value === 'string' ? value : ''}
          rows={2}
          status={status}
          onChange={onChange}
        />
      )
    case 'text_list':
      return (
        <TextArea
          label={label}
          description="한 줄에 하나"
          value={typeof value === 'string' ? value : ''}
          rows={3}
          status={status}
          onChange={onChange}
        />
      )
    case 'closed_one': {
      const options = closedOptions(rule, [
        ...asList(activeValue),
        ...asList(value),
      ])
      const isEmpty = value === null || value === undefined || value === ''
      return (
        <Selector
          label={label}
          options={
            isEmpty ? [{ value: '', label: '(없음)' }, ...options] : options
          }
          value={isEmpty ? '' : String(value)}
          status={status}
          onChange={(next) => onChange(next === '' ? null : next)}
        />
      )
    }
    case 'closed_many':
      // 검색을 켜면 트리거가 콤보 상자가 아니게 된다 — 선택지가 몇 개 안 돼 검색 없이 둔다.
      return (
        <MultiSelector
          label={label}
          options={closedOptions(rule, [
            ...asList(activeValue),
            ...asList(value),
          ])}
          value={asList(value).map(String)}
          triggerDisplay="labels"
          placeholder="고르세요"
          status={status}
          onChange={onChange}
        />
      )
    case 'flag':
      return <Switch label={label} value={value === true} onChange={onChange} />
    case 'ref':
      return (
        <ReadOnly
          label={label}
          text={describeRef(value, entityNames)}
          hint="참조 값은 고칠 수 없습니다 — 틀리면 이 항목을 지우세요"
        />
      )
    case 'code_owned':
      return <ReadOnly label={label} text={JSON.stringify(value) ?? ''} />
    default:
      return <ReadOnly label={label} text={JSON.stringify(value) ?? ''} />
  }
}
