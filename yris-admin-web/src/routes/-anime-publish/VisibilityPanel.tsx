import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  Badge,
  Button,
  SegmentedControl,
  SegmentedControlItem,
  Skeleton,
} from '@astryxdesign/core'
import {
  animeVisibilityQueryOptions,
  invalidateAfterAnimeVisibility,
  invalidateAfterListBadge,
  setAnimeListBadge,
  setAnimeVisibility,
} from '@/api/publish'
import { AreaError } from '@/components/AreaError'
import { listBadgeSchema } from '@/schemas/publish'
import type { ListBadge } from '@/schemas/publish'
import { ConfirmStrip } from './ConfirmStrip'
import { EpisodeVisibilityList } from './EpisodeVisibilityList'
import {
  PUBLISH_MESSAGES,
  describeFailure,
  formatVisibilityWarning,
} from './messages'

/**
 * 작품·회차 공개 상태 패널 (FR-13·14·16).
 *
 * 두 축이 나란히 서지만 **서로 전파하지 않는다**(SD-6) — 작품을 숨겨도 회차 상태는 그대로이고,
 * 다시 열면 이전 노출이 그대로 복귀한다(US-4.3).
 *
 * 작품 칸에는 목록 강조가 구분선 아래 함께 선다. 공개 상태와 따로 저장되지만 같은 공개 축
 * 응답으로 읽는다.
 */
export function VisibilityPanel({ animeId }: { animeId: number }) {
  return (
    <section
      aria-label="작품·회차 공개 상태"
      className="border-border bg-surface flex flex-col gap-4 rounded-[16px] border p-6"
    >
      <div>
        <p className="text-secondary text-[10.5px] font-bold tracking-[0.08em]">
          {PUBLISH_MESSAGES.visibilityPanelEyebrow}
        </p>
        <h2 className="text-primary text-[19px] font-bold">
          {PUBLISH_MESSAGES.visibilityPanelTitle}
        </h2>
        <p className="text-secondary mt-1 text-[12.5px]">
          {PUBLISH_MESSAGES.visibilityPanelDescription}
        </p>
      </div>

      <div className="flex flex-col gap-6 lg:flex-row">
        <div className="flex min-w-0 flex-1 flex-col gap-4">
          <AnimeVisibilityRow animeId={animeId} />
          <div className="border-border border-t pt-4">
            <ListBadgeRow animeId={animeId} />
          </div>
        </div>

        <div className="border-border min-w-0 flex-1 lg:border-l lg:pl-6">
          <p className="text-secondary text-[10.5px] font-bold tracking-[0.08em]">
            {PUBLISH_MESSAGES.episodeAxisEyebrow}
          </p>
          <h3 className="text-primary text-[17px] font-bold">
            {PUBLISH_MESSAGES.episodeAxisTitle}
          </h3>
          <p className="text-secondary mt-1 mb-3 text-[12px]">
            {PUBLISH_MESSAGES.episodeAxisDescription}
          </p>
          <EpisodeVisibilityList animeId={animeId} />
        </div>
      </div>
    </section>
  )
}

/**
 * 작품 공개 행 — 상태 pill · 여닫는 버튼 · 인라인 확인 · 사라질 건수 경고.
 *
 * **작품 토글 뒤에는 공개 축만 재조회한다**(재조회 지도 · SD-6) — 회차 목록·게시 축을 함께
 * 무효화하면 「전파한다」는 오해가 코드에 박힌다.
 */
function AnimeVisibilityRow({ animeId }: { animeId: number }) {
  const queryClient = useQueryClient()
  const [isConfirming, setIsConfirming] = useState(false)
  const [failure, setFailure] = useState<string | null>(null)
  const { data, isPending, isError, refetch } = useQuery(
    animeVisibilityQueryOptions(animeId),
  )

  const toggle = useMutation({
    mutationFn: (status: 'opened' | 'closed') =>
      setAnimeVisibility(animeId, status),
    onSuccess: async () => {
      setFailure(null)
      setIsConfirming(false)
      await invalidateAfterAnimeVisibility(queryClient, animeId)
    },
    onError: (error: unknown) => setFailure(describeFailure(error)),
  })

  if (isPending) return <Skeleton height={120} radius={2} />

  if (isError) {
    return (
      <AreaError
        area="작품 공개 상태"
        onRetry={() => {
          void refetch()
        }}
      />
    )
  }

  const isOpened = data.status === 'opened'

  return (
    <div className="flex flex-col gap-3">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="min-w-0">
          <p className="text-primary text-[13px] font-bold">
            {PUBLISH_MESSAGES.animeVisibilityRowTitle}
          </p>
          <p className="text-secondary text-[12px]">
            {PUBLISH_MESSAGES.animeVisibilityRowSubtitle}
          </p>
        </div>

        <div className="flex shrink-0 items-center gap-2">
          <Badge variant={isOpened ? 'green' : 'red'} label={data.status} />
          {/*
           * 확인 중에는 이 버튼을 확인 줄이 **대신한다**(시안 146.3A). 남겨 두면 화면에
           * 같은 이름의 버튼이 둘 생겨 어느 쪽이 확정인지 이름만으로 갈리지 않는다.
           */}
          {!isConfirming && (
            <Button
              variant="secondary"
              size="sm"
              label={
                isOpened
                  ? PUBLISH_MESSAGES.animeHideAction
                  : PUBLISH_MESSAGES.animeOpenAction
              }
              isLoading={toggle.isPending}
              // 여는 방향은 확인 없이 실행한다 — 보이는 것이 늘 뿐이라 되돌릴 손해가 없다.
              onClick={() =>
                isOpened ? setIsConfirming(true) : toggle.mutate('opened')
              }
            />
          )}
        </div>
      </div>

      {isConfirming && (
        <ConfirmStrip
          message={PUBLISH_MESSAGES.animeHideConfirmPrompt}
          confirmLabel={PUBLISH_MESSAGES.animeHideAction}
          isRunning={toggle.isPending}
          onCancel={() => setIsConfirming(false)}
          onConfirm={() => toggle.mutate('closed')}
        />
      )}

      {/*
       * 사라질 건수는 **작품 전체** `published` 수다 — 경계 값이 아니다(ARCH §4.1 · FR-13).
       * 확인 중에는 경고 톤이 세지고 문면이 「즉시 사라집니다」로 바뀐다(시안 146.3A).
       */}
      {isOpened && (
        <p
          role="status"
          className="bg-brand-coral-tint border-brand-coral-soft text-brand-coral rounded-[10px] border px-3 py-2.5 text-[12px] font-bold"
        >
          {formatVisibilityWarning(data.publishedViewCount, isConfirming)}
        </p>
      )}

      {failure && (
        <p role="alert" className="text-brand-coral text-[12px]">
          {failure}
        </p>
      )}
    </div>
  )
}

/** 3칸 선택 컨트롤은 문자열 값만 받는다 — 강조 없음(`null`)을 이 값으로 옮겨 싣는다. */
const LIST_BADGE_NONE = 'none'

function toListBadge(value: string): ListBadge | null {
  const parsed = listBadgeSchema.safeParse(value)
  return parsed.success ? parsed.data : null
}

/**
 * 목록 강조 행 — 칸을 누르면 확인 없이 바로 저장한다. 켜고 끄는 것 모두 되돌리기가 같은 한 번의
 * 누름이라 확인 단계가 막아 줄 손해가 없다.
 *
 * 저장 중에는 누른 칸을 선택된 채 보이고 조작을 잠근다. 실패하면 그 표시를 버려 서버 값으로
 * 돌아간다 — 캐시를 손으로 고치지 않으니 되돌릴 것도 그 표시 하나뿐이다.
 */
function ListBadgeRow({ animeId }: { animeId: number }) {
  const queryClient = useQueryClient()
  const [failure, setFailure] = useState<string | null>(null)
  const { data, isPending, isError } = useQuery(
    animeVisibilityQueryOptions(animeId),
  )

  const save = useMutation({
    mutationFn: (listBadge: ListBadge | null) =>
      setAnimeListBadge(animeId, listBadge),
    onSuccess: async () => {
      setFailure(null)
      await invalidateAfterListBadge(queryClient, animeId)
    },
    onError: (error: unknown) => setFailure(describeFailure(error)),
  })

  if (isPending) return <Skeleton height={56} radius={2} />

  // 같은 조회를 위의 작품 공개 행이 함께 읽는다. 실패 안내와 재시도는 그 행이 한 번만 낸다.
  if (isError) return null

  // 이 칸을 모르는 옛 서버는 키를 빼고 보낸다 — 그때도 「없음」으로 선다.
  const savedBadge = data.listBadge ?? null
  const shownBadge = save.isPending ? save.variables : savedBadge

  return (
    <div className="flex flex-col gap-3">
      <div className="flex items-center justify-between gap-3">
        <div className="min-w-0 flex-1">
          <p className="text-primary text-[13px] font-bold">
            {PUBLISH_MESSAGES.listBadgeRowTitle}
          </p>
          <p className="text-secondary text-[12px]">
            {PUBLISH_MESSAGES.listBadgeRowSubtitle}
          </p>
        </div>

        <div className="shrink-0">
          <SegmentedControl
            label={PUBLISH_MESSAGES.listBadgeRowTitle}
            size="sm"
            value={shownBadge ?? LIST_BADGE_NONE}
            isDisabled={save.isPending}
            onChange={(value) => save.mutate(toListBadge(value))}
          >
            <SegmentedControlItem
              value={LIST_BADGE_NONE}
              label={PUBLISH_MESSAGES.listBadgeNone}
            />
            <SegmentedControlItem
              value="new"
              label={PUBLISH_MESSAGES.listBadgeNew}
            />
            <SegmentedControlItem
              value="update"
              label={PUBLISH_MESSAGES.listBadgeUpdate}
            />
          </SegmentedControl>
        </div>
      </div>

      {failure && (
        <p role="alert" className="text-brand-coral text-[12px]">
          {failure}
        </p>
      )}
    </div>
  )
}
