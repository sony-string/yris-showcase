import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { createFileRoute, useBlocker } from '@tanstack/react-router'
import { AreaError } from '@/components/AreaError'
import { useConfirm } from '@/components/confirm/use-confirm'
import {
  animeBlockLayoutQueryOptions,
  describePublishFailure,
  episodeBlockLayoutQueryOptions,
  publishAnimeBlockLayout,
  publishEpisodeBlockLayout,
  revertEpisodeToInheritance,
} from '@/api/block-layout'
import type { AdminEpisodeRow, BlockType } from '@/schemas/block-layout'
import { BlockSelectionList } from './-block-layout/BlockSelectionList'
import { EpisodePicker } from './-block-layout/EpisodePicker'
import { PreviewCard } from './-block-layout/PreviewCard'
import { PublishBar } from './-block-layout/PublishBar'
import { blockLabel } from '@/lib/block-labels'
import {
  createDraft,
  isDirty,
  move,
  publishedSelection,
  toPublishItems,
  toggle,
} from './-block-layout/layer-draft'
import type { LayerDraft } from './-block-layout/layer-draft'

export const Route = createFileRoute('/anime/$animeId/blocks/settings')({
  component: BlockLayoutPage,
})

/**
 * 블록 노출 설정 탭 (SPEC-FDH-145-admin-web · 조형 정본은 Figma `06.1A`·`06.2A`·`06.2B`).
 *
 * <b>편집본을 이 화면이 소유한다</b>(SD-14). 체크·순서 변경은 서버로 가지 않고 여기 상태에만
 * 쌓이며, 반영을 누를 때 한 번에 나간다. 그래서 이 화면이 지는 몫이 둘 늘어난다 — 편집본과
 * 게시본의 차이를 스스로 판정하고, 회차 번호판의 「직접 설정됨」에 자기 편집분을 덧칠한다.
 *
 * 탭 셸(FDH-134)보다 먼저 서서 한동안 레이아웃 밖 `/anime/$animeId/block-layout`에 있었다.
 * 식별자 검증·헤더 프리페치는 부모 레이아웃이 진다 — 여기서 반복하지 않는다.
 */
function BlockLayoutPage() {
  const { animeId: animeIdParam } = Route.useParams()
  const animeId = Number(animeIdParam)
  const queryClient = useQueryClient()
  const confirm = useConfirm()

  const [layer, setLayer] = useState<'anime' | 'episode'>('anime')
  const [episode, setEpisode] = useState<AdminEpisodeRow | null>(null)
  /**
   * 층별 편집분. <b>층을 옮겨도 버리지 않는다</b>(케이스 29b) — 회차 A를 고쳐 두고 B로 갔다
   * 돌아오면 A의 편집분이 그대로 있어야 한다. 브라우저 저장소에는 남기지 않는다(SD-14 대가 3).
   */
  const [drafts, setDrafts] = useState<Record<string, LayerDraft>>({})
  const [failure, setFailure] = useState<string | null>(null)

  const episodeId = episode?.episodeId ?? null
  const draftKey = layer === 'anime' ? 'anime' : `ep-${episodeId}`

  const animeLayout = useQuery(animeBlockLayoutQueryOptions(animeId))
  const episodeLayout = useQuery({
    ...episodeBlockLayoutQueryOptions(animeId, episodeId ?? 0),
    enabled: layer === 'episode' && episodeId !== null,
  })

  const layout = layer === 'anime' ? animeLayout.data : episodeLayout.data
  const inherited =
    layer === 'episode' && (episodeLayout.data?.inherited ?? false)
  const draft = drafts[draftKey]
  const selection =
    draft?.blockTypes ?? (layout ? publishedSelection(layout.blocks) : [])
  const dirty = isDirty(draft)
  const layerName =
    layer === 'anime' ? '작품 기본' : `${episode?.absoluteNumber ?? ''}화`

  const anyDirty = Object.values(drafts).some(isDirty)
  // 편집본은 이 화면에만 있다 — 나가면 남지 않으므로 그 사실을 나가기 전에 알린다(케이스 29).
  useBlocker({
    shouldBlockFn: () => {
      if (!anyDirty) return false
      return !window.confirm(
        '반영하지 않은 편집분이 있습니다. 이 화면을 떠나면 사라집니다. 나갈까요?',
      )
    },
    enableBeforeUnload: anyDirty,
  })

  /** 편집분이 없던 층이면 지금 나가고 있는 구성을 시작값으로 만들어 둔다. */
  function editDraft(change: (current: LayerDraft) => LayerDraft) {
    setDrafts((current) => {
      const existing = current[draftKey]
      if (existing) return { ...current, [draftKey]: change(existing) }
      if (!layout) return current
      return {
        ...current,
        [draftKey]: change(createDraft(layout.blocks, { inherited })),
      }
    })
  }

  const publish = useMutation({
    mutationFn: (blockTypes: BlockType[]) =>
      layer === 'anime'
        ? publishAnimeBlockLayout(animeId, toPublishItems(blockTypes))
        : publishEpisodeBlockLayout(
            animeId,
            episodeId ?? 0,
            toPublishItems(blockTypes),
          ),
  })

  const revert = useMutation({
    mutationFn: () => revertEpisodeToInheritance(animeId, episodeId ?? 0),
  })

  /** 반영 성공 뒤 — 그 층을 다시 읽고 편집분을 비운다. 회차 쪽이면 번호판의 예외 표시도 갈린다. */
  async function refreshAfterWrite() {
    setDrafts((current) =>
      Object.fromEntries(
        Object.entries(current).filter(([key]) => key !== draftKey),
      ),
    )
    await queryClient.invalidateQueries({ queryKey: ['block-layout', animeId] })
    if (layer === 'episode') {
      await queryClient.invalidateQueries({
        queryKey: ['block-layout-episodes', animeId],
      })
    }
  }

  async function onPublish() {
    const accepted = await confirm({
      title: `${layerName} 구성을 반영할까요?`,
      description: `블록 ${selection.length}개가 사용자 화면에 적용됩니다.`,
      confirmLabel: '반영',
    })
    if (!accepted) return

    setFailure(null)
    try {
      await publish.mutateAsync(selection)
      await refreshAfterWrite()
    } catch (error) {
      // 편집 중인 내용을 지우지 않는다 — 사라지면 어드민이 처음부터 다시 해야 한다.
      setFailure(describePublishFailure(error, blockLabel))
    }
  }

  async function onRevert() {
    const accepted = await confirm({
      title: `${layerName}를 작품 기본으로 되돌릴까요?`,
      description: '되돌리는 즉시 이 회차가 작품 기본 구성을 따릅니다.',
      confirmLabel: '되돌리기',
      destructive: true,
    })
    if (!accepted) return

    setFailure(null)
    try {
      await revert.mutateAsync()
      await refreshAfterWrite()
    } catch (error) {
      setFailure(describePublishFailure(error, blockLabel))
    }
  }

  const generatedCount =
    animeLayout.data?.blocks.filter((block) => block.generated).length ?? 0
  const animeBlockCount = animeLayout.data
    ? publishedSelection(animeLayout.data.blocks).length
    : 0

  return (
    <div className="flex flex-col gap-4">
      <div className="flex items-center gap-4">
        <div role="group" aria-label="구성 층" className="flex gap-2">
          <ScopeTab
            label="작품 기본"
            active={layer === 'anime'}
            onClick={() => setLayer('anime')}
          />
          <ScopeTab
            label="회차별"
            active={layer === 'episode'}
            onClick={() => setLayer('episode')}
          />
        </div>
        <p className="text-secondary text-[13px]">
          {layer === 'anime'
            ? '이 작품 전 회차의 기본 구성입니다. 회차 구성이 없는 회차는 전부 이 구성을 따릅니다.'
            : '회차를 골라 그 회차만 다르게 설정합니다. 설정하지 않은 회차는 작품 기본을 상속합니다.'}
        </p>
      </div>

      {layer === 'episode' && (
        <EpisodePicker
          animeId={animeId}
          selected={episode}
          onSelect={setEpisode}
          inherited={
            episodeId === null || episodeLayout.data === undefined
              ? null
              : inherited
          }
          draftsByEpisodeId={Object.fromEntries(
            Object.entries(drafts)
              .filter(([key]) => key.startsWith('ep-'))
              .map(([key, value]) => [Number(key.slice(3)), value]),
          )}
        />
      )}

      <section
        aria-label="노출 구성 개요"
        className="border-border bg-surface flex items-start justify-between gap-6 rounded-[16px] border px-6 py-5"
      >
        <div className="flex flex-col gap-1">
          <p className="text-brand-coral text-[10px] font-bold tracking-[1.5px]">
            EXPOSURE SETTINGS
          </p>
          <h1 className="text-primary text-[20px] font-bold">
            사용자 노출 블록 구성
          </h1>
          <p className="text-secondary text-[13px]">
            파이프라인이 만든 10종 블록 중 사용자에게 노출할 항목과 순서를
            정합니다. 반영을 눌러야 사용자 화면이 바뀝니다.
          </p>
        </div>
        <div className="flex shrink-0 gap-3">
          <SummaryTile
            label="생성된 블록"
            value={`${generatedCount}/${animeLayout.data?.blocks.length ?? 10}`}
          />
          <SummaryTile label="작품 기본 포함" value={`${animeBlockCount}`} />
        </div>
      </section>

      {layer === 'episode' && episodeId === null ? (
        <p className="text-secondary text-[13px]">
          위 번호판에서 회차를 고르면 그 회차의 구성을 볼 수 있습니다.
        </p>
      ) : (animeLayout.isError && layer === 'anime') ||
        (episodeLayout.isError && layer === 'episode') ? (
        <AreaError
          area="블록 목록"
          onRetry={() =>
            void (layer === 'anime'
              ? animeLayout.refetch()
              : episodeLayout.refetch())
          }
        />
      ) : layout ? (
        <div className="grid grid-cols-[minmax(0,582fr)_minmax(0,496fr)] items-start gap-4">
          <section
            aria-label="블록 선택과 노출 순서"
            className="border-border bg-surface flex flex-col rounded-[16px] border"
          >
            <div className="flex flex-col gap-1 px-5 pt-5 pb-4">
              <div className="flex items-baseline justify-between gap-4">
                <h2 className="text-primary text-[17px] font-bold">
                  블록 선택과 노출 순서
                </h2>
                <span className="text-secondary text-[12px]">
                  {selection.length}개 선택
                </span>
              </div>
              <p className="text-secondary text-[13px]">
                체크한 블록만 사용자 화면에 나갑니다. 손잡이를 드래그하거나
                화살표로 순서를 조정하세요.
              </p>
            </div>

            {inherited && !draft && (
              <div className="bg-brand-coral-soft mx-5 mb-4 flex items-center gap-3 rounded-[10px] px-4 py-3">
                <span className="text-brand-coral flex-1 text-[13px]">
                  이 회차는 작품 기본 구성을 그대로 따르고 있습니다.
                </span>
                <button
                  type="button"
                  className="bg-surface text-primary border-border rounded-[8px] border px-3 py-1.5 text-[13px] font-bold"
                  onClick={() =>
                    // 이 시점에 서버로 나가는 요청이 없다 — 지금 값을 시작값으로 편집을 열 뿐이다.
                    editDraft((current) => current)
                  }
                >
                  이 회차만 다르게 설정
                </button>
              </div>
            )}

            <BlockSelectionList
              blocks={layout.blocks}
              selected={selection}
              readOnly={inherited && !draft}
              onToggle={(blockType) =>
                editDraft((current) => toggle(current, blockType))
              }
              onMove={(from, to) =>
                editDraft((current) => move(current, from, to))
              }
            />

            <PublishBar
              layerName={layerName}
              dirty={dirty}
              blockCount={selection.length}
              publishedAt={layout.publishedAt}
              isPublishing={publish.isPending || revert.isPending}
              failure={failure}
              onPublish={() => void onPublish()}
              onRevert={layer === 'episode' ? () => void onRevert() : undefined}
              canRevert={layer === 'episode' && !inherited}
            />
          </section>

          <PreviewCard
            draft={selection}
            published={publishedSelection(layout.blocks)}
            layerName={layerName}
            basis={
              layer === 'anime'
                ? '최신 회차 기준 · KO'
                : `${episode?.absoluteNumber}화 기준 · KO${inherited ? ' (작품 기본 상속)' : ''}`
            }
          />
        </div>
      ) : null}
    </div>
  )
}

/** 층 전환. 시안이 밑줄 탭이 아니라 두 개의 알약 버튼으로 확정했다. */
function ScopeTab({
  label,
  active,
  onClick,
}: {
  label: string
  active: boolean
  onClick: () => void
}) {
  return (
    <button
      type="button"
      aria-pressed={active}
      onClick={onClick}
      className={`rounded-[8px] border px-4 py-2 text-[13px] font-bold ${
        active
          ? 'bg-accent text-on-accent border-transparent'
          : 'border-border bg-surface text-primary'
      }`}
    >
      {label}
    </button>
  )
}

function SummaryTile({ label, value }: { label: string; value: string }) {
  return (
    <div
      role="group"
      aria-label={label}
      className="border-border flex min-w-[104px] flex-col gap-1 rounded-[12px] border px-4 py-3"
    >
      <span className="text-secondary text-[11px]">{label}</span>
      <span className="text-primary text-[20px] font-bold tabular-nums">
        {value}
      </span>
    </div>
  )
}
