import { useEffect, useRef, useState } from 'react'
import { Badge, Button } from '@astryxdesign/core'
import { TITLE_LANGS } from './use-anime-titles'
import type {
  TitleErrors,
  TitleFieldState,
  TitleLang,
} from './use-anime-titles'

/**
 * 작품 제목 두 칸 — 글자로 보이다가 누르면 그 자리가 입력 칸이 된다 (SPEC-FDH-135-form §2 제목).
 *
 * 불러온 값을 «바로 적용된 제목»으로 보이는 것이 이 칸의 요점이다 — 따로 누르는 적용 단계가 없고,
 * 고치고 싶을 때만 눌러 고친다. 빈 제목은 작품 공개가 막힌다는 사실까지 같이 적는다(FDH-146 SD-14).
 */

const LABELS: Record<TitleLang, string> = {
  ko: '한국어 제목',
  en: '영어 제목',
}

const EMPTY_TEXT = '비어 있음 — 작품을 공개하려면 필요합니다'

interface AnimeTitleFieldsProps {
  fields: Record<TitleLang, TitleFieldState>
  errors: TitleErrors
  canReload: Record<TitleLang, boolean>
  /** 편집 모드에서 운영 DB 영어 제목이 파이프라인 수집값과 갈렸을 때만 있다 — 판정은 서버 값이다. */
  divergence: { collectedTitleEn: string } | null
  onChange: (lang: TitleLang, value: string) => void
  onAdopt: (lang: TitleLang) => void
  onReload: (lang: TitleLang) => void
}

export function AnimeTitleFields({
  fields,
  errors,
  canReload,
  divergence,
  onChange,
  onAdopt,
  onReload,
}: AnimeTitleFieldsProps) {
  return (
    <fieldset className="border-border flex flex-col gap-3 rounded-sm border p-3">
      <legend className="text-primary text-[13px] font-bold">작품 제목</legend>
      {TITLE_LANGS.map((lang) => (
        <TitleRow
          key={lang}
          lang={lang}
          state={fields[lang]}
          error={errors[lang]}
          canReload={canReload[lang]}
          divergence={lang === 'en' ? divergence : null}
          onChange={(value) => onChange(lang, value)}
          onAdopt={() => onAdopt(lang)}
          onReload={() => onReload(lang)}
        />
      ))}
    </fieldset>
  )
}

function TitleRow({
  lang,
  state,
  error,
  canReload,
  divergence,
  onChange,
  onAdopt,
  onReload,
}: {
  lang: TitleLang
  state: TitleFieldState
  error?: string
  canReload: boolean
  divergence: { collectedTitleEn: string } | null
  onChange: (value: string) => void
  onAdopt: () => void
  onReload: () => void
}) {
  const label = LABELS[lang]
  // 고치는 중에는 입력 칸, 아니면 글자다. 오류가 있는 칸은 열어 둔다 — 닫으면 무엇이 틀렸는지 안 보인다.
  const [editing, setEditing] = useState(false)
  const [valueAtOpen, setValueAtOpen] = useState(state.value)
  const open = editing || error !== undefined
  const inputRef = useRef<HTMLInputElement>(null)

  // 누른 자리가 곧 입력 칸이 되는 동작이라 포커스를 옮겨 준다.
  useEffect(() => {
    if (editing) inputRef.current?.focus()
  }, [editing])

  function startEditing() {
    setValueAtOpen(state.value)
    setEditing(true)
  }

  return (
    <div className="flex flex-col gap-1">
      <div className="flex flex-wrap items-center gap-2">
        <span className="text-secondary text-[12px] font-medium">{label}</span>
        {divergence !== null && <Badge variant="warning" label="갈림" />}
        {state.loading && (
          <span role="status" className="text-secondary text-[12px]">
            불러오는 중
          </span>
        )}
      </div>

      {open ? (
        <input
          type="text"
          aria-label={label}
          ref={inputRef}
          value={state.value}
          onChange={(event) => onChange(event.target.value)}
          onBlur={() => setEditing(false)}
          onKeyDown={(event) => {
            // Enter가 폼 저장으로 새지 않게 막는다 — 칸을 닫기만 한다.
            if (event.key === 'Enter') {
              event.preventDefault()
              setEditing(false)
            }
            if (event.key === 'Escape') {
              event.preventDefault()
              onChange(valueAtOpen)
              setEditing(false)
            }
          }}
          className="border-border text-primary rounded-sm border px-3 py-2 text-[13px]"
        />
      ) : (
        <button
          type="button"
          aria-label={`${label} 수정`}
          onClick={startEditing}
          className="hover:border-border rounded-sm border border-transparent px-3 py-2 text-left text-[13px]"
        >
          {state.value.trim() === '' ? (
            <span className="text-secondary">{EMPTY_TEXT}</span>
          ) : (
            <span className="text-primary">{state.value}</span>
          )}
        </button>
      )}

      {error !== undefined && (
        <span role="alert" className="text-error text-[12px]">
          {error}
        </span>
      )}

      {state.loadFailed && (
        <div className="flex flex-wrap items-center gap-2">
          <span className="text-secondary text-[12px]">불러오지 못함</span>
          {canReload && (
            <Button
              type="button"
              variant="ghost"
              size="sm"
              label="다시 불러오기"
              onClick={onReload}
            />
          )}
        </div>
      )}

      {state.suggestion !== null && (
        <div className="flex flex-wrap items-center gap-2">
          <span className="text-secondary text-[12px]">
            선택한 작품의 제목과 다름: {state.suggestion}
          </span>
          <Button
            type="button"
            variant="secondary"
            size="sm"
            label="이 제목으로 바꾸기"
            onClick={onAdopt}
          />
        </div>
      )}

      {divergence !== null && (
        <span className="text-secondary text-[12px]">
          파이프라인 수집값: {divergence.collectedTitleEn}
        </span>
      )}
    </div>
  )
}
