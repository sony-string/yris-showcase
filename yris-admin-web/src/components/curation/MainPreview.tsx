import { useState } from 'react'
import type { CurationItem, CurationSection } from '@/schemas/curation'
import { CURATION_MESSAGES } from './messages'
import {
  PREVIEW_MODES,
  applyConsumptionRules,
  previewModeTitle,
  previewSourceSections,
} from './preview-model'
import type { PreviewMode } from './preview-model'
import { PreviewRail } from './PreviewRail'

interface MainPreviewProps {
  sections: CurationSection[]
  composition: number[]
  selectedSectionId: number | null
  /** 편집기의 저장 전 상태 — 「선택 섹션」·「조립 중 구성」 모드가 겹쳐 그린다. */
  editorDraft: CurationSection | null
}

/**
 * 메인 카드 한 장 — 세로 표지가 왼쪽, 읽을 것이 오른쪽인 가로 조형이다.
 *
 * 크기는 어느 섹션에 놓이든 같다. 첫 섹션과 그 뒤 섹션은 늘어놓는 방식만 다르므로(가로로
 * 밀리느냐 줄로 접히느냐), 카드까지 달라지면 같은 작품이 자리에 따라 다른 물건으로 보인다.
 */
function PreviewCard({ item }: { item: CurationItem }) {
  return (
    <div className="border-border bg-surface flex h-[196px] min-w-0 gap-4 rounded-xl border p-4">
      {item.coverUrl ? (
        <img
          src={item.coverUrl}
          alt=""
          className="bg-muted h-[162px] w-[120px] shrink-0 rounded-lg object-cover"
        />
      ) : (
        <span className="bg-muted h-[162px] w-[120px] shrink-0 rounded-lg" />
      )}
      <div className="flex min-w-0 flex-1 flex-col items-start gap-1.5 overflow-hidden">
        {item.genreCode && (
          <p className="text-brand-coral text-[11px] font-bold tracking-[0.6px]">
            {item.genreCode}
          </p>
        )}
        <p className="text-primary w-full truncate text-[16px] font-bold">
          {item.displayTitle}
        </p>
        <p className="text-primary line-clamp-2 min-h-10 text-[13px]">
          {item.recommendationReason.ko ?? ''}
        </p>
        {item.totalEpisodes !== null && (
          <p className="text-secondary text-[12px]">
            총 {item.totalEpisodes}화
          </p>
        )}
        <span className="border-border text-primary mt-auto inline-flex shrink-0 items-center rounded-full border px-4 py-1.5 text-[13px]">
          가이드 보기 →
        </span>
      </div>
    </div>
  )
}

/**
 * 메인 미리보기 — 소비 측이 이 구성을 받으면 어떻게 보이는지를 어드민 안에서 재현한다.
 *
 * 섹션마다 카드를 한 줄에 세 칸 폭으로 늘어놓고, 넘치면 가로로 민다. 줄바꿈으로 흘리면
 * 넷째 카드부터는 "메인에서 어디에 걸리는지"가 아니라 어드민 화면의 사정으로 자리가 정해져
 * 순서를 손볼 근거가 사라진다. 닫힌 작품과 빈 섹션이 사라지는 것까지 사실대로 그려야
 * "실제로 어떻게 나가나"라는 질문에 답이 된다.
 */
export function MainPreview({
  sections,
  composition,
  selectedSectionId,
  editorDraft,
}: MainPreviewProps) {
  const [mode, setMode] = useState<PreviewMode>('published')

  const source = previewSourceSections(mode, {
    sections,
    composition,
    selectedSectionId,
    editorDraft,
  })
  const visible = applyConsumptionRules(source)
  const isWaitingSelection = mode === 'selected' && selectedSectionId === null

  return (
    <section
      aria-label="메인 미리보기"
      className="border-border bg-surface flex flex-col gap-4 rounded-lg border px-6 py-5"
    >
      <div className="flex items-center justify-between gap-6">
        <div className="flex items-center gap-3">
          <p className="text-brand-coral text-[10px] font-bold tracking-[1.5px]">
            FDH-26 MAIN PREVIEW
          </p>
          <h2 className="text-primary text-[15px] font-bold">
            {previewModeTitle(mode)}
          </h2>
        </div>
        <div className="flex items-center gap-2">
          {PREVIEW_MODES.map((entry) => (
            <button
              key={entry.mode}
              type="button"
              aria-pressed={entry.mode === mode}
              onClick={() => setMode(entry.mode)}
              className="border-border text-secondary aria-pressed:border-brand-coral aria-pressed:text-primary rounded-full border px-3 py-1 text-[12px] aria-pressed:font-bold"
            >
              {entry.label}
            </button>
          ))}
        </div>
      </div>

      {isWaitingSelection && (
        <p className="text-secondary py-10 text-center text-[13px]">
          {CURATION_MESSAGES.previewNoSelection}
        </p>
      )}

      {!isWaitingSelection && visible.length === 0 && (
        <p className="text-secondary py-10 text-center text-[13px]">
          {CURATION_MESSAGES.previewEmpty}
        </p>
      )}

      {visible.map((section) => (
        <section
          key={section.sectionId}
          aria-label={`${section.title.ko} 카드 줄`}
          className="flex flex-col gap-2"
        >
          {section.subtitle.ko && (
            <p className="text-secondary text-[12px]">{section.subtitle.ko}</p>
          )}
          <h3 className="text-primary text-[20px] font-bold">
            {section.title.ko}
          </h3>
          <PreviewRail label={section.title.ko}>
            {section.items.map((item) => (
              <div
                key={item.animeId}
                className="w-[calc((100%-2rem)/3)] shrink-0"
              >
                <PreviewCard item={item} />
              </div>
            ))}
          </PreviewRail>
        </section>
      ))}

      <p className="text-secondary text-[11px]">
        {CURATION_MESSAGES.previewRules}
      </p>
    </section>
  )
}
