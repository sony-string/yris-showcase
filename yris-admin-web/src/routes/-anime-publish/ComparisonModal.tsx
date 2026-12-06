import { useQuery } from '@tanstack/react-query'
import {
  Badge,
  Button,
  Dialog,
  DialogHeader,
  Skeleton,
} from '@astryxdesign/core'
import { publishComparisonQueryOptions } from '@/api/publish'
import { blockLabel } from '@/lib/block-labels'
import { BlockPreview } from './BlockPreview'
import type {
  BlockType,
  PublishComparison,
  PublishLang,
} from '@/schemas/publish'
import { PUBLISH_MESSAGES, describeFailure, formatDateTime } from './messages'

interface ComparisonModalProps {
  animeId: number
  blockType: BlockType
  boundary: number | undefined
  lang: PublishLang | undefined
  onClose: () => void
}

/**
 * 판 대조 모달 (FR-18 · US-6).
 *
 * 이 화면에서 모달을 쓰는 자리는 여기 하나다(ARCH §3) — 좌우를 나란히 놓는 것이 목적이라
 * 인라인으로는 폭이 나오지 않는다.
 *
 * **판 선택·되돌리기 수단을 두지 않는다**(SD-8) — 판(버전) 축은 블록 뷰 탭 소유다. 닫기
 * 하나뿐이고, 어떤 경로로 닫아도 아무 상태도 바꾸지 않는다: 무효화할 쿼리가 없다(재조회 지도
 * — 판 비교는 「없음」).
 */
export function ComparisonModal({
  animeId,
  blockType,
  boundary,
  lang,
  onClose,
}: ComparisonModalProps) {
  // 모달을 열 때만 돈다 — 미리 받지 않는다(§3.2 5항).
  const { data, isPending, isError, error } = useQuery(
    publishComparisonQueryOptions(animeId, { blockType, boundary, lang }),
  )

  return (
    <Dialog
      isOpen
      width={1100}
      onOpenChange={(isOpen) => {
        if (!isOpen) onClose()
      }}
    >
      <DialogHeader
        title={`${PUBLISH_MESSAGES.comparisonTitle} · ${blockLabel(blockType)}`}
      />

      <div className="flex flex-col gap-4">
        <div className="flex flex-wrap items-center gap-1.5">
          <Badge variant="neutral" label={`anime_id ${animeId}`} />
          {boundary !== undefined && (
            <Badge variant="neutral" label={`${boundary}화 경계`} />
          )}
          <Badge variant="neutral" label={(lang ?? 'ko').toUpperCase()} />
          <Badge variant="neutral" label={blockType} />
        </div>

        {isPending && <Skeleton height={280} radius={2} />}

        {isError && (
          <p
            role="alert"
            className="text-brand-coral py-10 text-center text-[13px]"
          >
            {describeFailure(error)}
          </p>
        )}

        {data && <ComparisonPanes comparison={data} />}

        <div className="border-border flex items-end justify-between gap-4 border-t pt-4">
          <div>
            <p className="text-primary text-[13px] font-bold">
              {PUBLISH_MESSAGES.comparisonFooter}
            </p>
            <p className="text-secondary mt-0.5 text-[12px]">
              {PUBLISH_MESSAGES.comparisonNoVersionControl}
            </p>
          </div>
          <Button
            variant="primary"
            label={PUBLISH_MESSAGES.comparisonCloseAction}
            onClick={onClose}
          />
        </div>
      </div>
    </Dialog>
  )
}

/** 왼쪽이 현재 게시본, 오른쪽이 내보낼 활성 판이다. 한 번도 나간 적 없으면 왼쪽이 빈다(US-6.2). */
function ComparisonPanes({ comparison }: { comparison: PublishComparison }) {
  return (
    <div className="grid grid-cols-2 gap-4">
      <ComparisonPane
        side={PUBLISH_MESSAGES.comparisonCurrentSide}
        blockType={comparison.blockType}
        version={comparison.current?.version ?? null}
        caption={
          comparison.current
            ? `게시 ${formatDateTime(comparison.current.publishedAt)}`
            : null
        }
        payload={comparison.current?.payload ?? null}
      />
      <ComparisonPane
        side={PUBLISH_MESSAGES.comparisonActiveSide}
        blockType={comparison.blockType}
        version={comparison.active.version}
        caption={null}
        payload={comparison.active.payload}
      />
    </div>
  )
}

interface ComparisonPaneProps {
  side: string
  blockType: BlockType
  version: number | null
  caption: string | null
  payload: Record<string, unknown> | null
}

function ComparisonPane({
  side,
  blockType,
  version,
  caption,
  payload,
}: ComparisonPaneProps) {
  return (
    <section
      aria-label={side}
      className="border-border bg-surface flex flex-col gap-3 rounded-[12px] border p-4"
    >
      <div className="flex items-center gap-2">
        {version !== null && <Badge variant="neutral" label={`v${version}`} />}
        <p className="text-primary text-[13px] font-bold">{side}</p>
        {caption && <p className="text-secondary text-[12px]">{caption}</p>}
      </div>

      {payload === null ? (
        <p className="text-secondary py-16 text-center text-[13px]">
          {PUBLISH_MESSAGES.comparisonEmptyCurrent}
        </p>
      ) : (
        /*
         * **사용자 웹이 쓰는 렌더러 그대로** 그린다 — 대조가 답해야 하는 물음이 「사용자에게
         * 어떻게 달라 보이는가」라 JSON 문법은 그 판단을 돕지 않는다. payload의 내용은
         * 손대지 않는다(`C-1` · NFR-4) — 렌더러가 하는 일은 그리기뿐이다.
         */
        /* 관계도 렌더러가 데스크톱에서 520px를 쓴다 — 그보다 낮게 자르면 그래프가 노드
           중간에서 끊겨 «깨진 화면»으로 읽힌다. 더 긴 블록은 이 안에서 스크롤된다. */
        <div className="max-h-[620px] overflow-auto">
          <BlockPreview blockType={blockType} payload={payload} />
        </div>
      )}
    </section>
  )
}
