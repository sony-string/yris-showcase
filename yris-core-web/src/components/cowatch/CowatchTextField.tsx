import { useId, type KeyboardEvent, type Ref } from 'react'
import { FieldLabel } from './FieldLabel'

interface CowatchTextFieldProps {
  label: string
  value: string
  onChange: (value: string) => void
  isDisabled?: boolean
  /** 입력란 아래 안내(규칙) — 오류가 없을 때도 보인다. */
  hint?: string
  /** 있으면 입력란이 `aria-invalid`가 되고 문구를 가리킨다. */
  error?: string
  inputRef?: Ref<HTMLInputElement>
  /** 보이는 라벨 없이 자리표시 글씨와 같은 이름만 준다(3a 비밀번호). */
  isLabelHidden?: boolean
  /** 오류 문구를 칸에 붙이지 않고 모달의 칸 사이 간격(14)만큼 띄운다 — 3b에서 문구는 폼의 한 칸이다. */
  isErrorSpaced?: boolean
}

/**
 * 한글 입력기가 조합을 끝내려고 누른 Enter는 폼을 암묵 제출하지 않게 막는다 — 마지막 글자를 확정하려던
 * Enter에 방이 만들어지거나 입장이 요청된다. 브라우저에 따라 조합 중 표시(`isComposing`) 대신 키 코드
 * 229만 오기도 해서 둘 다 본다. 조합이 끝난 Enter는 그대로 제출한다.
 */
function handleCompositionEnter(event: KeyboardEvent<HTMLInputElement>) {
  if (
    event.key === 'Enter' &&
    (event.nativeEvent.isComposing || event.nativeEvent.keyCode === 229)
  ) {
    event.preventDefault()
  }
}

/**
 * 같이보기 입력 칸 — 방 제목·비밀번호가 쓴다.
 *
 * Astryx `TextInput`이 아니라 `<input>`인 이유: 비밀번호는 가리지 않되 자동 완성·맞춤법 검사에 넘기면
 * 안 된다(`autocomplete="off"`·`spellcheck={false}`). 오류 문구를 `aria-describedby`로 가리켜야 하는데
 * 그 속성들이 Astryx 입력의 타입에 없다. `maxLength`는 UTF-16 단위라 쓰지 않는다 — 길이는 코드
 * 포인트로 따로 잰다.
 */
export function CowatchTextField({
  label,
  value,
  onChange,
  isDisabled = false,
  hint,
  error,
  inputRef,
  isLabelHidden = false,
  isErrorSpaced = false,
}: CowatchTextFieldProps) {
  const id = useId()
  const hintId = `${id}-hint`
  const errorId = `${id}-error`
  const describedBy =
    [hint === undefined ? '' : hintId, error === undefined ? '' : errorId]
      .filter(Boolean)
      .join(' ') || undefined

  return (
    <div className="flex flex-col gap-2">
      {!isLabelHidden && <FieldLabel htmlFor={id}>{label}</FieldLabel>}
      <input
        ref={inputRef}
        id={id}
        type="text"
        autoComplete="off"
        spellCheck={false}
        value={value}
        disabled={isDisabled}
        aria-label={isLabelHidden ? label : undefined}
        placeholder={isLabelHidden ? label : undefined}
        aria-invalid={error !== undefined}
        aria-describedby={describedBy}
        onChange={(event) => onChange(event.target.value)}
        onKeyDown={handleCompositionEnter}
        className="border-border bg-surface text-primary placeholder:text-secondary aria-[invalid=true]:border-error focus-visible:border-accent focus-visible:inset-ring-accent-muted aria-[invalid=true]:focus-visible:border-error h-12 w-full rounded-md border px-4 text-base font-medium outline-none focus-visible:inset-ring-2 disabled:opacity-[0.42] aria-[invalid=true]:border-[1.5px]"
      />
      {hint !== undefined && (
        <p id={hintId} className="text-secondary text-sm font-medium">
          {hint}
        </p>
      )}
      {error !== undefined && (
        <p
          id={errorId}
          className={`text-error text-sm font-medium ${isErrorSpaced ? 'mt-1.5' : ''}`}
        >
          {error}
        </p>
      )}
    </div>
  )
}
