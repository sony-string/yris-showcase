import { useState } from 'react'
import { Button, Selector, TextInput } from '@astryxdesign/core'
import { AreaError } from '@/components/AreaError'
import type { CurationSection } from '@/schemas/curation'
import { CompositionZones } from './CompositionZones'
import { CURATION_MESSAGES } from './messages'

interface PublishPanelProps {
  sections: CurationSection[]
  /** 보류까지 반영한 게시 순서 — 반영 버튼이 그대로 실어 보내는 배열이다. */
  composition: number[]
  currentPublished: number[]
  selectedSectionId: number | null
  isPending: boolean
  isError: boolean
  onRetry: () => void
  onSelectSection: (sectionId: number) => void
  onCompositionChange: (next: number[]) => void
  onCreateSection: () => void
}

const STATUS_FILTERS = ['전체', '게시 중', '보관']

/**
 * 게시 구성 패널 — 다음에 내보낼 구성을 여기서 조립한다.
 *
 * 검색·상태 필터는 보이는 행만 줄일 뿐 조립 결과에는 손대지 않는다. 조립은 순서 있는
 * 식별자 배열 하나이고, 그 배열이 곧 반영 요청 본문이다.
 */
export function PublishPanel({
  sections,
  composition,
  currentPublished,
  selectedSectionId,
  isPending,
  isError,
  onRetry,
  onSelectSection,
  onCompositionChange,
  onCreateSection,
}: PublishPanelProps) {
  const [keyword, setKeyword] = useState('')
  const [statusFilter, setStatusFilter] = useState(STATUS_FILTERS[0])

  const needle = keyword.trim().toLowerCase()
  const isVisible = (section: CurationSection) =>
    needle.length === 0 ||
    section.title.ko.toLowerCase().includes(needle) ||
    section.slug.toLowerCase().includes(needle)

  const publishedRows = composition
    .flatMap((sectionId) => {
      const found = sections.find((section) => section.sectionId === sectionId)
      return found ? [found] : []
    })
    .filter(isVisible)
  const archivedRows = sections
    .filter((section) => !composition.includes(section.sectionId))
    .filter(isVisible)

  return (
    <section
      aria-label="게시 구성"
      className="border-border bg-surface flex flex-col gap-4 rounded-lg border px-5 py-5"
    >
      <div className="flex items-start justify-between gap-4">
        <div className="flex flex-col gap-1">
          <h2 className="text-primary text-[15px] font-bold">게시 구성</h2>
          <p className="text-secondary text-[12px]">
            보류 변경까지 반영한 메인 노출 순서입니다.
          </p>
        </div>
        <p className="text-secondary shrink-0 text-[12px]">
          {sections.length}개
        </p>
      </div>

      <div className="flex items-center gap-2">
        <TextInput
          label="섹션 검색"
          isLabelHidden
          size="sm"
          placeholder="섹션 검색 (이름 · 슬러그)"
          width="100%"
          value={keyword}
          onChange={setKeyword}
        />
        <Selector
          label="상태 필터"
          isLabelHidden
          size="sm"
          options={STATUS_FILTERS}
          value={statusFilter}
          onChange={setStatusFilter}
        />
      </div>

      {isPending && (
        <p className="text-secondary py-10 text-center text-[13px]">
          {CURATION_MESSAGES.loading}
        </p>
      )}

      {isError && <AreaError area="게시 구성" onRetry={onRetry} />}

      {!isPending && !isError && sections.length === 0 && (
        <div className="flex flex-col items-center gap-4 py-12">
          <p className="text-secondary text-[13px]">
            {CURATION_MESSAGES.emptySections}
          </p>
          <Button
            variant="primary"
            size="sm"
            label="새 큐레이션"
            onClick={onCreateSection}
          />
        </div>
      )}

      {!isPending && !isError && sections.length > 0 && (
        <CompositionZones
          publishedRows={publishedRows}
          archivedRows={archivedRows}
          composition={composition}
          currentPublished={currentPublished}
          selectedSectionId={selectedSectionId}
          showPublished={statusFilter !== '보관'}
          showArchived={statusFilter !== '게시 중'}
          onSelectSection={onSelectSection}
          onCompositionChange={onCompositionChange}
        />
      )}
    </section>
  )
}
