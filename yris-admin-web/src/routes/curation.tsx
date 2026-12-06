import { createFileRoute } from '@tanstack/react-router'
import { Button } from '@astryxdesign/core'
import { CurationSummary } from '@/components/curation/CurationSummary'
import { MainPreview } from '@/components/curation/MainPreview'
import { PublishBar } from '@/components/curation/PublishBar'
import { PublishPanel } from '@/components/curation/PublishPanel'
import { ReleaseHistoryCard } from '@/components/curation/ReleaseHistoryCard'
import { SectionEditor } from '@/components/curation/SectionEditor'
import { useCurationWorkspace } from '@/components/curation/use-curation-workspace'

export const Route = createFileRoute('/curation')({
  component: CurationPage,
})

/**
 * 메인화면 큐레이션 설정 — 섹션 저작과 게시 구성 조립을 한 화면에서 한다.
 *
 * 영역은 다섯이고 각자 자기 상태로 선다. 섹션 내용 저장은 즉시 반영이고, 게시 포함·순서만
 * 보류로 모였다가 「게시 구성 반영」에서 한 번에 나간다 — 이 갈림이 화면 배치의 근거다.
 */
function CurationPage() {
  const workspace = useCurationWorkspace()
  const {
    sections,
    releases,
    isSectionsError,
    isSectionsPending,
    isReleasesError,
    composition,
    currentPublished,
    changes,
    selectedSection,
    selectedSectionId,
    editorDraft,
    notice,
  } = workspace

  const hasSectionCount = !isSectionsPending && !isSectionsError

  return (
    <div className="flex flex-col gap-5">
      <div className="flex items-start justify-between gap-6">
        <div className="flex flex-col gap-1">
          <h1 className="text-primary text-[26px] font-bold">
            메인화면 큐레이션 설정
          </h1>
          <p className="text-secondary text-[13px]">
            메인에 노출할 섹션을 편집합니다. 섹션 내용은 저장 즉시 반영되고,
            게시 포함·순서만 모아서 반영합니다.
          </p>
        </div>
        <Button
          variant="primary"
          size="sm"
          label="새 큐레이션"
          onClick={() => void workspace.createSection()}
        />
      </div>

      <CurationSummary
        publishedCount={hasSectionCount ? currentPublished.length : null}
        archivedCount={
          hasSectionCount ? sections.length - currentPublished.length : null
        }
        pendingChangeCount={changes.total}
        releaseCount={isReleasesError ? null : releases.length}
      />

      <PublishBar
        changes={changes}
        publishedCount={currentPublished.length}
        lastRelease={releases[0] ?? null}
        isApplying={workspace.isApplying}
        onApply={() => void workspace.applyComposition()}
        onDiscard={workspace.discardPending}
      />

      {notice && (
        <p
          role="status"
          className="border-brand-coral bg-brand-coral-soft text-brand-coral rounded-md border px-4 py-2 text-[12px]"
        >
          {notice}
        </p>
      )}

      <ReleaseHistoryCard onLoadComposition={workspace.loadRelease} />

      <div className="grid grid-cols-[minmax(0,320px)_minmax(0,1fr)] items-start gap-5">
        <PublishPanel
          sections={sections}
          composition={composition}
          currentPublished={currentPublished}
          selectedSectionId={selectedSectionId}
          isPending={isSectionsPending}
          isError={isSectionsError}
          onRetry={workspace.refetchSectionsArea}
          onSelectSection={(sectionId) =>
            void workspace.selectSection(sectionId)
          }
          onCompositionChange={workspace.setPendingComposition}
          onCreateSection={() => void workspace.createSection()}
        />

        {selectedSection ? (
          <SectionEditor
            key={selectedSection.sectionId}
            section={selectedSection}
            onDirtyChange={workspace.setIsEditorDirty}
            onDraftChange={workspace.setEditorDraft}
            onSaved={workspace.handleSectionSaved}
            onDeleted={workspace.handleSectionDeleted}
            onMissing={workspace.handleSectionMissing}
          />
        ) : (
          <section
            aria-label="섹션 편집기"
            className="border-border bg-surface flex items-center justify-center rounded-lg border px-6 py-16"
          >
            <p className="text-secondary text-[13px]">
              섹션을 선택하면 여기서 편집합니다
            </p>
          </section>
        )}
      </div>

      <MainPreview
        sections={sections}
        composition={composition}
        selectedSectionId={selectedSectionId}
        editorDraft={editorDraft}
      />
    </div>
  )
}
