import { Fragment, useId, useState } from 'react'
import type { ReactNode } from 'react'
import type { SourceToggles } from '@/schemas/anime'

/**
 * 소스 어댑터 목록 (SPEC-FDH-135-form §2 FR-8 · 스토리 결정 SD-5).
 *
 * **켜고 끌 수 있는 것은 둘뿐이다.** 나머지 어댑터는 켜진 채 표시만 한다 — 소스 어댑터는
 * 저작권·약관 리스크로 소스를 통째로 끄는 게이트라 아무거나 끄게 두는 축이 아니고, 실제로
 * 계약이 받는 토글 키도 두 개뿐이다.
 *
 * **끄면 무엇이 빠지는지를 함께 보인다**(FR-8). 어댑터 하나가 여러 산출을 물고 있어 끄기의 파급이
 * 화면에서 안 보이기 때문이다 — 그것을 안 적으면 어드민은 «자막을 껐더니 회차 요약이 얇아졌다»를
 * 나중에야 알게 된다.
 */

interface SourceToggleListProps {
  value: SourceToggles
  onChange: (next: SourceToggles) => void
  disabled?: boolean
  /** 자막 보충(FR-12) — 자막 수집의 하위 옵션이다. 자막이 있어야 자막에서 줄거리를 만든다. */
  useSubtitle: boolean
  onUseSubtitleChange: (next: boolean) => void
  useSubtitleError?: string
  /** 자막 보충이 켜졌을 때 그 아래에 놓는 회차 목록. */
  children?: ReactNode
}

/**
 * 조작 가능한 두 어댑터.
 *
 * ⚠ AniList 이미지를 꺼도 <strong>작품 영문·일본어 타이틀 수집은 그대로 돈다</strong>(2026-08-13
 * 코드 실측). 영향 문면에 타이틀을 적으면 사실이 아닌 경고가 된다.
 */
const TOGGLEABLE_SOURCES = [
  {
    key: 'subs' as const,
    label: '자막 수집',
    impact: '끄면 자막에서 뽑는 회차 근거가 빠집니다.',
  },
  {
    key: 'anilistImage' as const,
    label: 'AniList 이미지 수집',
    impact: '끄면 캐릭터 이미지가 빠집니다.',
  },
]

const LOCKED_HINT = '항상 켜져 있습니다.'

/** 켜진 채 표시만 하는 어댑터(`ai-pipeline.md` §6.1 어댑터 5종 중 나머지). */
const LOCKED_SOURCES = [
  { key: 'fandom', label: '원작 위키 (Fandom)' },
  { key: 'tmdb', label: 'TMDB 회차 제목' },
  { key: 'ko-wikipedia', label: '한국어 위키백과' },
]

export function SourceToggleList({
  value,
  onChange,
  disabled = false,
  useSubtitle,
  onUseSubtitleChange,
  useSubtitleError,
  children,
}: SourceToggleListProps) {
  return (
    <fieldset className="border-border flex flex-col gap-3 rounded-sm border p-3">
      <legend className="text-primary text-[13px] font-bold">수집 소스</legend>

      {/*
        이름과 영향 문면을 `<label>` 바로 아래 두 칸으로 편다 — 한 겹 더 감싸면 이름이 접근성
        이름 탐색 깊이(2) 밖으로 밀려 체크박스가 이름 없는 컨트롤이 된다.
      */}
      {TOGGLEABLE_SOURCES.map((source) => (
        <Fragment key={source.key}>
          <label className="grid grid-cols-[auto_1fr] items-start gap-x-2">
            <input
              type="checkbox"
              checked={value[source.key]}
              disabled={disabled}
              onChange={(event) =>
                onChange({ ...value, [source.key]: event.target.checked })
              }
              className="mt-1"
            />
            <span className="text-primary text-[13px]">{source.label}</span>
            {/* 영향은 켜져 있을 때도 보인다 — 끄기 전에 대가를 알아야 판단이 된다. */}
            <span className="text-secondary col-start-2 text-[11px]">
              {source.impact}
            </span>
          </label>
          {source.key === 'subs' && (
            <SubtitleBasisOption
              checked={useSubtitle}
              // 자막 수집이 꺼진 동안은 잠그기만 한다 — 값은 그대로 둔다(SD-19).
              disabled={disabled || !value.subs}
              error={useSubtitleError}
              onChange={onUseSubtitleChange}
            >
              {useSubtitle && children}
            </SubtitleBasisOption>
          )}
        </Fragment>
      ))}

      {LOCKED_SOURCES.map((source) => (
        <label
          key={source.key}
          className="grid grid-cols-[auto_1fr] items-start gap-x-2 opacity-60"
        >
          <input type="checkbox" checked disabled readOnly className="mt-1" />
          <span className="text-primary text-[13px]">{source.label}</span>
          <span className="text-secondary col-start-2 text-[11px]">
            {LOCKED_HINT}
          </span>
        </label>
      ))}
    </fieldset>
  )
}

const SUBTITLE_BASIS_HELP =
  '위키 줄거리가 영어 1,500자 미만이면 자막으로 만듭니다. 회차마다 처음 수집할 때 한 번 정하고, 그 뒤엔 바뀌지 않습니다.'

/**
 * 자막 보충 하위 옵션 — 수집을 켜고 끄는 스위치가 아니라 «얇은 회차는 자막에서 줄거리를 만든다»는
 * 이 작품의 설정이다(FR-12). 자막 수집 바로 아래에 들여 써서 자막에 기대는 관계를 보인다.
 */
function SubtitleBasisOption({
  checked,
  disabled,
  error,
  onChange,
  children,
}: {
  checked: boolean
  disabled: boolean
  error?: string
  onChange: (next: boolean) => void
  children: ReactNode
}) {
  const [isHelpOpen, setIsHelpOpen] = useState(false)
  const helpId = useId()

  return (
    <div className="border-border ml-[22px] flex flex-col gap-3 border-l-2 pl-3.5">
      <div className="flex items-center gap-2">
        <label className="flex items-center gap-2">
          <input
            type="checkbox"
            checked={checked}
            disabled={disabled}
            onChange={(event) => onChange(event.target.checked)}
          />
          <span
            className={`text-[13px] ${disabled ? 'text-secondary' : 'text-primary'}`}
          >
            얇은 회차는 자막으로 줄거리 만들기
          </span>
        </label>
        <button
          type="button"
          aria-label="자막 보충 설명"
          aria-expanded={isHelpOpen}
          aria-controls={helpId}
          onClick={() => setIsHelpOpen((open) => !open)}
          className="border-secondary text-secondary inline-flex size-4 items-center justify-center rounded-full border text-[11px] leading-none"
        >
          i
        </button>
      </div>
      <p
        id={helpId}
        hidden={!isHelpOpen}
        className="text-secondary text-[11px]"
      >
        {SUBTITLE_BASIS_HELP}
      </p>
      {/* 사유는 이 옵션 옆에 붙는다 — 저장을 막은 것이 자막 수집이 아니라 이 옵션이라서다(US-6.2). */}
      {error !== undefined && (
        <span role="alert" className="text-error text-[12px]">
          {error}
        </span>
      )}
      {children}
    </div>
  )
}
