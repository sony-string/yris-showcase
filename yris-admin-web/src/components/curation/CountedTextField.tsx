import { TextInput } from '@astryxdesign/core'

interface CountedTextFieldProps {
  /** 접근 가능 이름 — 화면에는 묶음 라벨만 보이고 이 이름이 입력마다 붙는다. */
  label: string
  value: string
  limit: number
  error?: string
  placeholder?: string
  isDisabled?: boolean
  onChange: (value: string) => void
}

/**
 * 상한이 걸린 저작 텍스트 입력. 글자 수를 상시 보여 주는 이유는 상한이 언어별로 달라
 * "몇 자까지"가 눈에 보이지 않으면 저장을 눌러 보고서야 알게 되기 때문이다.
 */
export function CountedTextField({
  label,
  value,
  limit,
  error,
  placeholder,
  isDisabled,
  onChange,
}: CountedTextFieldProps) {
  return (
    <div className="flex flex-col gap-1">
      <TextInput
        label={label}
        isLabelHidden
        size="sm"
        width="100%"
        value={value}
        placeholder={placeholder}
        isDisabled={isDisabled}
        status={error ? { type: 'error' } : undefined}
        onChange={onChange}
      />
      <div className="flex items-start justify-between gap-2">
        <p className="text-brand-coral text-[11px]">{error ?? ''}</p>
        <p className="text-secondary shrink-0 text-[11px]">
          {value.length}/{limit}
        </p>
      </div>
    </div>
  )
}
