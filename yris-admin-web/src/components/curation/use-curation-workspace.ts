import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  applyPublishedSet,
  createCurationSection,
  curationReleasesQueryOptions,
  curationsQueryOptions,
} from '@/api/curation'
import type { CurationSectionRequest } from '@/api/curation'
import { ApiError } from '@/lib/fetch-client'
import { useConfirm } from '@/components/confirm/use-confirm'
import type { CurationReleaseEvent, CurationSection } from '@/schemas/curation'
import {
  CURATION_MESSAGES,
  describeApplyFailure,
  describeCreateFailure,
  describeLoadPartial,
} from './messages'
import {
  loadComposition,
  publishedSectionIds,
  reconcileComposition,
  summarizePendingChanges,
} from './pending-composition'
import { MAX_SECTIONS } from './section-form'

/**
 * 큐레이션 화면의 상태 한 벌 — 조회 2종·보류 조립·선택 섹션·확인 게이트·안내 문구.
 *
 * 보류는 화면 로컬이라 새로고침·이탈로 사라진다. 모수를 다시 읽을 때마다 살아 있는 섹션과
 * 대조해 재조립하므로, 편집기에서 지운 섹션이나 다른 어드민이 지운 섹션이 보류에 남지 않는다.
 */

/** 생성 버튼은 곧바로 섹션을 만든다 — 편집기를 그 섹션으로 열려면 식별자가 있어야 한다. */
function draftSectionRequest(
  sections: CurationSection[],
): CurationSectionRequest {
  const usedSlugs = new Set(sections.map((section) => section.slug))
  let index = sections.length + 1
  while (usedSlugs.has(`new-curation-${index}`)) index += 1

  return {
    slug: `new-curation-${index}`,
    title: { ko: '새 큐레이션', en: null },
    subtitle: { ko: null, en: null },
    items: [],
  }
}

export function useCurationWorkspace() {
  const queryClient = useQueryClient()
  const confirm = useConfirm()
  const curations = useQuery(curationsQueryOptions)
  const releases = useQuery(curationReleasesQueryOptions)

  const [pendingComposition, setPendingComposition] = useState<number[] | null>(
    null,
  )
  const [selectedSectionId, setSelectedSectionId] = useState<number | null>(
    null,
  )
  const [isEditorDirty, setIsEditorDirty] = useState(false)
  /** 편집기가 들고 있는 저장 전 상태 — 「선택 섹션」 미리보기가 이것을 그린다. */
  const [editorDraft, setEditorDraft] = useState<CurationSection | null>(null)
  const [notice, setNotice] = useState<string | null>(null)

  const sections = curations.data?.sections ?? []
  const currentPublished = publishedSectionIds(sections)
  const composition = pendingComposition
    ? reconcileComposition(pendingComposition, sections)
    : currentPublished
  const changes = summarizePendingChanges(currentPublished, composition)
  const selectedSection =
    sections.find((section) => section.sectionId === selectedSectionId) ?? null

  function refetchSections() {
    return queryClient.invalidateQueries({
      queryKey: curationsQueryOptions.queryKey,
    })
  }

  const applyMutation = useMutation({
    mutationFn: applyPublishedSet,
    onSuccess: async () => {
      setPendingComposition(null)
      setNotice(null)
      await Promise.all([
        refetchSections(),
        queryClient.invalidateQueries({
          queryKey: curationReleasesQueryOptions.queryKey,
        }),
      ])
    },
    onError: async (error) => {
      setNotice(describeApplyFailure(error))
      // 낡은 구성으로 거절당했으면 모수를 다시 읽는다 — 보류는 그 결과로 자동 재조립된다.
      if (error instanceof ApiError && error.status === 400) {
        await refetchSections()
      }
    },
  })

  const createMutation = useMutation({
    mutationFn: createCurationSection,
    onSuccess: async (created) => {
      setNotice(null)
      await refetchSections()
      setIsEditorDirty(false)
      setSelectedSectionId(created.sectionId)
    },
    onError: (error) => setNotice(describeCreateFailure(error)),
  })

  /** 저장하지 않은 편집을 두고 자리를 뜨기 전에 한 번 묻는다. */
  async function confirmLeavingEditor() {
    if (!isEditorDirty) return true
    return confirm({
      title: CURATION_MESSAGES.leaveGate,
      confirmLabel: '버리고 이동',
      destructive: true,
    })
  }

  async function selectSection(sectionId: number) {
    if (sectionId === selectedSectionId) return
    if (!(await confirmLeavingEditor())) return

    setIsEditorDirty(false)
    setNotice(null)
    setSelectedSectionId(sectionId)
  }

  async function createSection() {
    if (sections.length >= MAX_SECTIONS) {
      setNotice(CURATION_MESSAGES.sectionLimit)
      return
    }
    if (!(await confirmLeavingEditor())) return

    createMutation.mutate(draftSectionRequest(sections))
  }

  async function applyComposition() {
    if (composition.length === 0) {
      const confirmed = await confirm({
        title: CURATION_MESSAGES.clearAllGate,
        confirmLabel: '반영',
        destructive: true,
      })
      if (!confirmed) return
    }
    applyMutation.mutate(composition)
  }

  function discardPending() {
    setPendingComposition(null)
    setNotice(null)
  }

  /** 이력의 구성을 보류로 되살린다 — 삭제된 섹션은 빠지고, 전부 삭제됐으면 막는다. */
  function loadRelease(event: CurationReleaseEvent) {
    const loaded = loadComposition(event, sections)
    if (event.composition.length > 0 && loaded.sectionIds.length === 0) {
      setNotice(CURATION_MESSAGES.loadBlocked)
      return
    }
    setPendingComposition(loaded.sectionIds)
    setNotice(
      loaded.missingTitles.length > 0
        ? describeLoadPartial(loaded.missingTitles)
        : null,
    )
  }

  async function handleSectionSaved() {
    setIsEditorDirty(false)
    await refetchSections()
  }

  async function handleSectionDeleted() {
    setIsEditorDirty(false)
    setSelectedSectionId(null)
    await refetchSections()
  }

  /** 편집 중이던 섹션이 이미 사라졌을 때 — 편집기를 닫고 목록을 다시 읽는다. */
  async function handleSectionMissing() {
    setNotice(CURATION_MESSAGES.sectionMissing)
    setIsEditorDirty(false)
    setSelectedSectionId(null)
    await refetchSections()
  }

  return {
    sections,
    releases: releases.data?.items ?? [],
    isSectionsPending: curations.isPending,
    isSectionsError: curations.isError,
    isReleasesError: releases.isError,
    refetchSectionsArea: () => {
      void curations.refetch()
    },
    composition,
    currentPublished,
    changes,
    selectedSection,
    selectedSectionId,
    editorDraft,
    notice,
    isApplying: applyMutation.isPending,
    setPendingComposition,
    setIsEditorDirty,
    setEditorDraft,
    selectSection,
    createSection,
    applyComposition,
    discardPending,
    loadRelease,
    handleSectionSaved,
    handleSectionDeleted,
    handleSectionMissing,
  }
}
