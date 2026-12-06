import { useId } from 'react'
import type { ReactNode } from 'react'
import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { Icon } from '@astryxdesign/core/Icon'
import {
  EpisodeField,
  type LockedEpisode,
} from '@/components/inquiry/EpisodeField'
import {
  isEpisodeValue,
  type InquiryFieldValue,
} from '@/components/inquiry/form-schema'
import {
  fieldLabelKey,
  fieldPlaceholderKey,
  optionLabelKey,
  renderableOptions,
} from '@/components/inquiry/form-text'
import type { InquiryScope, InquiryFormField } from '@/schemas/inquiry'

/**
 * 폼 정의의 한 필드를 그린다 — 종류별 렌더러가 모여 있는 자리.
 *
 * **입력 컨트롤이 Astryx가 아니라 네이티브다.** 이 폼의 칸은 서버가 정의하므로 글자 수 상한
 * 같은 값이 속성으로 그대로 실려야 하고, 선택지는 네이티브 목록이어야 모바일에서 기본 피커가
 * 뜬다. 종류 일곱이 같은 껍데기를 공유해야 카테고리를 바꿔도 폼의 인상이 유지되는데, 일부만
 * Astryx를 쓰면 그 일관성이 먼저 깨진다. 셸 검색창·회차 셀렉트·알림 신청 입력과 같은 판단이다.
 */

interface InquiryFieldProps {
  slug: string
  scope: InquiryScope
  field: InquiryFormField
  value: InquiryFieldValue
  /** 검증 실패 안내의 문구 키. 없으면 오류가 아니다. */
  error?: string
  onChange: (value: InquiryFieldValue) => void
  /** 회차를 라우트 값으로 잠근 상태(신고 모달) — 세 칸이 읽기 전용이 된다. */
  lockedEpisode?: LockedEpisode
  /** 목차 선택지를 이 목록과의 교집합으로 좁힌다(그 페이지에 실제로 있는 블록). */
  blockTypes?: string[]
}

export function InquiryField(props: InquiryFieldProps) {
  const { field } = props
  // 화면 없는 필드 둘 — 표시 언어는 아예 그리지 않고, 숨김 칸은 그리되 보이지 않는다.
  if (field.kind === 'display-language') return null
  if (field.kind === 'hidden') return <HiddenField {...props} />
  if (field.kind === 'episode') return <EpisodeInputField {...props} />
  if (field.kind === 'select') return <SelectInputField {...props} />
  return <TextInputField {...props} />
}

/** 라벨·입력·안내·오류의 공통 배치. 안내와 오류는 입력란 아래에 오고 접근성 속성으로 이어진다. */
function FieldShell({
  label,
  htmlFor,
  helper,
  helperId,
  error,
  errorId,
  children,
}: {
  label: string
  htmlFor: string
  helper?: ReactNode
  helperId: string
  error?: string
  errorId: string
  children: ReactNode
}) {
  return (
    <div className="flex flex-col gap-1.5">
      <label htmlFor={htmlFor} className="text-primary text-sm font-medium">
        {label}
      </label>
      {children}
      {helper !== undefined && (
        <div id={helperId} className="text-secondary text-xs">
          {helper}
        </div>
      )}
      {error !== undefined && (
        <p id={errorId} className="text-error text-xs">
          {error}
        </p>
      )}
    </div>
  )
}

/** 입력 한 칸의 공통 모양 — 흰 카드 위에 서므로 면이 아니라 테두리로 경계를 만든다(시안). */
const CONTROL_CLASS =
  'border-border bg-surface text-primary placeholder:text-secondary w-full rounded-xl border px-3.5 text-sm outline-none aria-[invalid=true]:border-error'

/** 라벨 문구 — 선택 사항이면 뒤에 「(선택)」이 붙는다. */
function useFieldLabel(slug: string, field: InquiryFormField): string {
  const { t } = useTranslation()
  const key = fieldLabelKey(slug, field.name)
  // 라벨이 없는 폼은 애초에 그리지 않으므로(조립 실패) 여기 닿는 필드는 키를 가진다.
  const label = key === null ? field.name : t(key)
  return field.required ? label : `${label} ${t('support.field.optional')}`
}

/** 입력 안내는 없어도 폼이 성립한다 — 키가 없으면 속성 자체를 두지 않는다. */
function useFieldPlaceholder(
  slug: string,
  field: InquiryFormField,
): string | undefined {
  const { t } = useTranslation()
  const key = fieldPlaceholderKey(slug, field.name)
  return key === null ? undefined : t(key)
}

function TextInputField({
  slug,
  scope,
  field,
  value,
  error,
  onChange,
}: InquiryFieldProps) {
  const { t } = useTranslation()
  const id = useId()
  const label = useFieldLabel(slug, field)
  const placeholder = useFieldPlaceholder(slug, field)
  const text = typeof value === 'string' ? value : ''
  const isVisitorEmail = scope === 'visitor' && field.kind === 'email'

  return (
    <FieldShell
      label={label}
      htmlFor={id}
      helper={isVisitorEmail ? <VisitorEmailNotice field={field} /> : undefined}
      helperId={`${id}-helper`}
      error={
        error === undefined ? undefined : t(error, { max: field.maxLength })
      }
      errorId={`${id}-error`}
    >
      {field.kind === 'textarea' ? (
        <textarea
          id={id}
          name={field.name}
          rows={5}
          value={text}
          maxLength={field.maxLength ?? undefined}
          placeholder={placeholder}
          aria-invalid={error !== undefined}
          aria-describedby={describedBy(
            id,
            error !== undefined,
            isVisitorEmail,
          )}
          onChange={(event) => onChange(event.target.value)}
          className={`${CONTROL_CLASS} resize-y py-2`}
        />
      ) : (
        <input
          id={id}
          name={field.name}
          type={field.kind === 'email' ? 'email' : 'text'}
          value={text}
          maxLength={field.maxLength ?? undefined}
          placeholder={placeholder}
          aria-invalid={error !== undefined}
          aria-describedby={describedBy(
            id,
            error !== undefined,
            isVisitorEmail,
          )}
          onChange={(event) => onChange(event.target.value)}
          className={`${CONTROL_CLASS} h-11`}
        />
      )}
      {/* 숫자만 그린다 — 남은 양을 말하는 문장에는 번역이 필요한데, 문구 표에 그 키가 없다.
          보조기기에서도 읽히게 둔다: 상한이 있는 칸에서 얼마나 썼는지는 눈으로만 볼 정보가 아니다. */}
      {field.kind === 'textarea' && field.maxLength !== null && (
        <p className="text-secondary self-end text-xs">
          {`${text.length} / ${field.maxLength}`}
        </p>
      )}
    </FieldShell>
  )
}

function describedBy(id: string, hasError: boolean, hasHelper: boolean) {
  const ids = [hasHelper ? `${id}-helper` : '', hasError ? `${id}-error` : '']
    .filter(Boolean)
    .join(' ')
  return ids === '' ? undefined : ids
}

/**
 * 비회원 회신 이메일의 보관 고지. 동의 체크박스를 두지 않는다 — 회신 목적의 최소 수집이라
 * 별도 동의를 받는 대신 무엇을 얼마나 두는지 그 자리에서 알린다.
 */
function VisitorEmailNotice({ field }: { field: InquiryFormField }) {
  const { t } = useTranslation()
  return (
    /* 고지와 링크가 두 줄이다(시안) — 한 줄로 이으면 링크가 문장 끝에 묻혀 눈에 걸리지 않는다. */
    <span className="flex flex-col gap-1">
      <span>
        {t(
          field.required
            ? 'support.visitorEmail.notice.required'
            : 'support.visitorEmail.notice.optional',
        )}
      </span>
      <Link
        to="/policies/privacy-policy"
        className="text-primary self-start underline underline-offset-4"
      >
        {t('support.visitorEmail.privacyLink')}
      </Link>
    </span>
  )
}

/**
 * 셀렉트. 필수면 미선택 안내 행에서 시작하고, 선택 사항이면 「모르겠음」이 맨 앞 기본값이다 —
 * 목차를 모르는 것이 정상 답이라 고르지 않은 상태에 이름을 준다.
 */
function SelectInputField({
  slug,
  field,
  value,
  error,
  onChange,
  blockTypes,
}: InquiryFieldProps) {
  const { t } = useTranslation()
  const id = useId()
  const label = useFieldLabel(slug, field)
  const placeholder = useFieldPlaceholder(slug, field)
  const options = renderableOptions(field.name, field.options).filter(
    (option) => blockTypes === undefined || blockTypes.includes(option),
  )

  return (
    <FieldShell
      label={label}
      htmlFor={id}
      helperId={`${id}-helper`}
      error={error === undefined ? undefined : t(error)}
      errorId={`${id}-error`}
    >
      <span className="relative block">
        <select
          id={id}
          name={field.name}
          value={typeof value === 'string' ? value : ''}
          aria-invalid={error !== undefined}
          aria-describedby={error === undefined ? undefined : `${id}-error`}
          onChange={(event) =>
            onChange(event.target.value === '' ? null : event.target.value)
          }
          className={`${CONTROL_CLASS} h-11 appearance-none pr-9`}
        >
          <option value="">
            {field.required
              ? (placeholder ?? label)
              : t('support.option.unknown')}
          </option>
          {options.map((option) => (
            <option key={option} value={option}>
              {t(optionLabelKey(field.name, option))}
            </option>
          ))}
        </select>
        <span className="pointer-events-none absolute top-1/2 right-3 -translate-y-1/2">
          <Icon icon="chevronDown" size="xsm" color="secondary" />
        </span>
      </span>
    </FieldShell>
  )
}

function EpisodeInputField({
  value,
  error,
  onChange,
  lockedEpisode,
}: InquiryFieldProps) {
  const { t } = useTranslation()
  return (
    <EpisodeField
      value={isEpisodeValue(value) ? value : undefined}
      locked={lockedEpisode}
      error={error === undefined ? undefined : t(error)}
      onChange={onChange}
    />
  )
}

/**
 * 사람에게는 없는 칸 — 눈에도 초점에도 닿지 않지만 문서에는 있다.
 *
 * 화면 밖으로 밀되 `display: none`으로 감추지 않는 것이 요점이다. 감춘 입력은 자동 입력 도구가
 * 건너뛰므로 이 칸이 있으나 마나가 된다. 대신 접근성 트리에서 빼고 탭 순서에서 제외해 사람은
 * 어느 경로로도 닿지 않게 한다.
 *
 * 이 칸의 값을 서버가 어떻게 쓰는지는 서버가 안다 — 화면이 할 일은 그리고, 실어 보내는 것까지다.
 */
function HiddenField({ field, value, onChange }: InquiryFieldProps) {
  return (
    <div
      aria-hidden
      className="absolute left-[-9999px] h-0 w-0 overflow-hidden"
    >
      <input
        name={field.name}
        type="text"
        tabIndex={-1}
        autoComplete="off"
        value={typeof value === 'string' ? value : ''}
        onChange={(event) => onChange(event.target.value)}
      />
    </div>
  )
}
