import { useEffect, useMemo, useState } from 'react'
import { useMutation } from '@tanstack/react-query'
import { Badge, Button } from '@astryxdesign/core'
import { deleteCurationSection, saveCurationSection } from '@/api/curation'
import { ApiError } from '@/lib/fetch-client'
import type { CurationSection } from '@/schemas/curation'
import { CountedTextField } from './CountedTextField'
import { ItemComposer } from './ItemComposer'
import {
  CURATION_MESSAGES,
  describeDeleteFailure,
  describeSaveFailure,
  formatTimestamp,
} from './messages'
import {
  SLUG_MAX_LENGTH,
  TEXT_LIMITS,
  hasFormError,
  isFormDirty,
  toPreviewSection,
  toSectionForm,
  toSectionRequest,
  validateSectionForm,
  withServerItemValues,
} from './section-form'
import type { SectionForm } from './section-form'

interface SectionEditorProps {
  section: CurationSection
  onDirtyChange: (isDirty: boolean) => void
  /** 저장 전 편집 상태를 미리보기가 그대로 그리도록 밖으로 흘린다. */
  onDraftChange: (draft: CurationSection | null) => void
  onSaved: () => void | Promise<void>
  onDeleted: () => void | Promise<void>
  onMissing: () => void | Promise<void>
}

/**
 * 섹션 편집기 — 제목·부제를 두 언어로 받고, 작품 구성을 채우고, 저장한다.
 *
 * 저장은 곧 반영이다(게시 중 섹션이면 메인 라이브). 그래서 안내를 상시 띄우고, 게시 중에는
 * 조회 키인 슬러그와 삭제를 잠근다 — 잠금은 서버도 거는 규칙이라 화면은 그 사유를 미리 보인다.
 */
export function SectionEditor({
  section,
  onDirtyChange,
  onDraftChange,
  onSaved,
  onDeleted,
  onMissing,
}: SectionEditorProps) {
  const [form, setForm] = useState<SectionForm>(() => toSectionForm(section))
  const [baseline, setBaseline] = useState<SectionForm>(() =>
    toSectionForm(section),
  )
  const [notice, setNotice] = useState<string | null>(null)

  const isPublished = section.publishedOrder !== null
  const errors = validateSectionForm(form)
  const isInvalid = hasFormError(errors)
  const isDirty = isFormDirty(form, baseline)

  useEffect(() => {
    onDirtyChange(isDirty)
  }, [isDirty, onDirtyChange])

  // 폼은 처음 열 때만 서버 값으로 만들어진다. 작품 축 값(표지 등)은 편집 대상이 아니라서, 그릴 때마다
  // 지금 섹션의 값으로 덮어 그린다 — 저장 뒤 재조회가 가져온 표지가 편집기를 다시 열지 않아도 보인다.
  const shown = useMemo(
    () => withServerItemValues(form, section),
    [form, section],
  )

  useEffect(() => {
    onDraftChange(toPreviewSection(section, shown))
  }, [section, shown, onDraftChange])

  // 편집기가 닫히면 흘려 둔 편집분도 함께 거둔다 — 다음 섹션 미리보기에 묻어 가지 않게.
  useEffect(() => () => onDraftChange(null), [onDraftChange])

  const saveMutation = useMutation({
    mutationFn: () =>
      saveCurationSection(section.sectionId, toSectionRequest(form)),
    onSuccess: async () => {
      setBaseline(form)
      setNotice(null)
      await onSaved()
    },
    onError: async (error) => {
      if (error instanceof ApiError && error.status === 404) {
        await onMissing()
        return
      }
      setNotice(describeSaveFailure(error))
    },
  })

  const deleteMutation = useMutation({
    mutationFn: () => deleteCurationSection(section.sectionId),
    onSuccess: async () => await onDeleted(),
    onError: (error) => setNotice(describeDeleteFailure(error)),
  })

  function patch(next: Partial<SectionForm>) {
    setForm((current) => ({ ...current, ...next }))
  }

  return (
    <section
      aria-label="섹션 편집기"
      className="border-border bg-surface flex flex-col gap-4 rounded-lg border px-6 py-5"
    >
      <div className="flex items-start justify-between gap-6">
        <div className="flex flex-col gap-1">
          <p className="text-brand-coral text-[10px] font-bold tracking-[1.5px]">
            CURATION #{section.sectionId}
          </p>
          <div className="flex items-center gap-2">
            <h2 className="text-primary text-[19px] font-bold">
              {form.titleKo}
            </h2>
            <Badge
              variant={isPublished ? 'green' : 'neutral'}
              label={isPublished ? '게시 중' : '보관'}
            />
          </div>
        </div>
        <p className="text-secondary shrink-0 text-[11px]">
          최근 저장 {formatTimestamp(section.updatedAt)}
        </p>
      </div>

      {isPublished && (
        <p className="border-border bg-muted text-primary rounded-md border px-3 py-2 text-[12px]">
          {CURATION_MESSAGES.liveSave}
        </p>
      )}
      <p className="border-border text-secondary rounded-md border px-3 py-2 text-[12px]">
        {CURATION_MESSAGES.spoilerWarning}
      </p>

      <div className="grid grid-cols-2 gap-4">
        <div className="flex flex-col gap-1">
          <p className="text-primary text-[12px] font-bold">제목</p>
          <CountedTextField
            label="제목(한국어)"
            value={form.titleKo}
            limit={TEXT_LIMITS.titleKo}
            error={errors.titleKo}
            onChange={(value) => patch({ titleKo: value })}
          />
          <CountedTextField
            label="제목(영문)"
            placeholder="Great place to start"
            value={form.titleEn}
            limit={TEXT_LIMITS.titleEn}
            error={errors.titleEn}
            onChange={(value) => patch({ titleEn: value })}
          />
        </div>
        <div className="flex flex-col gap-1">
          <p className="text-primary text-[12px] font-bold">보조 문구</p>
          <CountedTextField
            label="보조 문구(한국어)"
            value={form.subtitleKo}
            limit={TEXT_LIMITS.subtitleKo}
            error={errors.subtitleKo}
            onChange={(value) => patch({ subtitleKo: value })}
          />
          <CountedTextField
            label="보조 문구(영문)"
            placeholder="Titles you can follow with the guide alone"
            value={form.subtitleEn}
            limit={TEXT_LIMITS.subtitleEn}
            error={errors.subtitleEn}
            onChange={(value) => patch({ subtitleEn: value })}
          />
        </div>
      </div>

      <div className="flex flex-col gap-1">
        <p className="text-primary text-[12px] font-bold">슬러그</p>
        <CountedTextField
          label="슬러그"
          value={form.slug}
          limit={SLUG_MAX_LENGTH}
          error={errors.slug}
          isDisabled={isPublished}
          onChange={(value) => patch({ slug: value })}
        />
        {isPublished && (
          <p className="text-brand-coral text-[11px]">
            {CURATION_MESSAGES.slugLocked}
          </p>
        )}
      </div>

      <div className="flex items-end justify-between gap-6">
        <div className="flex flex-col gap-1">
          <p className="text-secondary text-[12px]">
            {isDirty ? '저장하지 않은 변경이 있습니다' : '저장된 상태입니다'}
          </p>
          {isPublished && (
            <p className="text-secondary text-[11px]">
              {CURATION_MESSAGES.deleteLocked}
            </p>
          )}
          {notice && (
            <p role="status" className="text-brand-coral text-[12px]">
              {notice}
            </p>
          )}
        </div>
        <div className="flex shrink-0 items-center gap-2">
          <Button
            variant="destructive"
            size="sm"
            label="섹션 삭제"
            isDisabled={isPublished}
            isLoading={deleteMutation.isPending}
            onClick={() => deleteMutation.mutate()}
          />
          <Button
            variant="primary"
            size="sm"
            label="저장"
            isDisabled={isInvalid}
            isLoading={saveMutation.isPending}
            onClick={() => saveMutation.mutate()}
          />
        </div>
      </div>

      <ItemComposer
        items={shown.items}
        errors={errors.items}
        onItemsChange={(items) => patch({ items })}
      />
    </section>
  )
}
