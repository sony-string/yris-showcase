import {
  SegmentedControl,
  SegmentedControlItem,
  TextArea,
} from '@astryxdesign/core'
import type { PolicyLang } from './draft-state'
import { POLICY_MESSAGES, charCountText, langName } from './messages'

type LangDot = 'unsaved' | 'empty' | null

interface DraftEditorProps {
  lang: PolicyLang
  onLangChange: (lang: PolicyLang) => void
  /** 지금 고른 언어의 편집 값. */
  value: string
  onChange: (value: string) => void
  /** 언어 세그먼트 옆 점 — 주황(저장 안 한 변경)이 빨강(빈 본문)보다 앞선다. */
  dots: Record<PolicyLang, LangDot>
  /** 쓰는 중·사라진 작성본이면 편집 칸을 잠근다. */
  isDisabled: boolean
}

const DOT_CLASS: Record<Exclude<LangDot, null>, string> = {
  unsaved: 'bg-orange-vivid',
  empty: 'bg-red-vivid',
}

/**
 * 점은 세그먼트 항목의 아이콘 자리에 둔다 — 항목 이름(「한국어」·「영어」)은 그대로 접근 가능 이름이
 * 되고, 같은 사실은 부제(「저장하지 않은 변경이 있어요」)·빈 본문 배너가 글로 말한다.
 */
function dotIcon(dot: LangDot) {
  if (dot === null) return undefined
  return (
    <span
      aria-hidden="true"
      data-dot={dot}
      className={`size-1.5 rounded-full ${DOT_CLASS[dot]}`}
    />
  )
}

/** 작성 중 편집 칸 — 세그먼트·`TextArea`·글자 수·힌트·언어 점(SPEC-FDH-289-admin-fe §3.3). */
export function DraftEditor({
  lang,
  onLangChange,
  value,
  onChange,
  dots,
  isDisabled,
}: DraftEditorProps) {
  return (
    <section
      aria-label={POLICY_MESSAGES.editorTitle}
      className="bg-surface flex min-w-0 flex-col gap-3 rounded-[14px] px-5 py-5"
    >
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-3">
          <h2 className="text-primary text-[13px] font-bold">
            {POLICY_MESSAGES.editorTitle}
          </h2>
          <SegmentedControl
            label={POLICY_MESSAGES.editorLangLabel}
            size="sm"
            value={lang}
            onChange={(next) => onLangChange(next === 'en' ? 'en' : 'ko')}
          >
            <SegmentedControlItem
              value="ko"
              label="한국어"
              icon={dotIcon(dots.ko)}
            />
            <SegmentedControlItem
              value="en"
              label="영어"
              icon={dotIcon(dots.en)}
            />
          </SegmentedControl>
        </div>
        <p className="text-secondary/70 text-[10px]">
          {charCountText(lang, value)}
        </p>
      </div>
      <TextArea
        // 언어마다 칸을 새로 세운다 — 한 칸을 재사용하면 커서·스크롤이 다른 언어로 넘어간다.
        key={lang}
        label={`${langName(lang)} 본문`}
        isLabelHidden
        placeholder={
          lang === 'ko' ? '한국어 본문을 입력하세요' : '영어 본문을 입력하세요'
        }
        value={value}
        onChange={(next) => onChange(next)}
        rows={24}
        isDisabled={isDisabled}
      />
      <p className="text-secondary/70 text-[10px]">
        {POLICY_MESSAGES.editorHint}
      </p>
    </section>
  )
}
