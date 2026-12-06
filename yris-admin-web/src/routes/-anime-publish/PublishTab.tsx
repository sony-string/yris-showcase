import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Skeleton } from '@astryxdesign/core'
import { animePublishQueryOptions } from '@/api/publish'
import { AreaError } from '@/components/AreaError'
import type { BlockType, PublishAxis, PublishLang } from '@/schemas/publish'
import { BlockTable } from './BlockTable'
import { BoundaryBar } from './BoundaryBar'
import { ComparisonModal } from './ComparisonModal'
import { MetaStrip } from './MetaStrip'
import { PublishActionBar } from './PublishActionBar'
import { UploadTargetList } from './UploadTargetList'
import { VisibilityPanel } from './VisibilityPanel'
import { PUBLISH_MESSAGES, describeFailure } from './messages'

interface PublishTabProps {
  animeId: number
  boundary: number | undefined
  lang: PublishLang | undefined
  onSearchChange: (next: { boundary?: number; lang?: PublishLang }) => void
}

/**
 * 작품 게시 탭 — 패널 둘을 배치한다.
 *
 * 진입은 **3콜**이고 셋을 로더에서 한꺼번에 기다리지 않는다(ARCH §5.1 · §2 라우트 2항) —
 * 영역이 각자 로딩·실패해야 하나가 접혀도 나머지가 선다. 그래서 공개 축·회차 목록 조회는
 * 이 파일이 아니라 `VisibilityPanel` 안에 있다.
 *
 * **게시 축과 공개 축을 갈라 그리는 것 자체가 SC-9다**(FR-16) — 두 축을 한 패널에 합치면
 * 「게시 중인데 사용자에겐 안 보인다」가 한 값으로 뭉개진다.
 */
export function PublishTab({
  animeId,
  boundary,
  lang,
  onSearchChange,
}: PublishTabProps) {
  const [comparing, setComparing] = useState<BlockType | null>(null)
  const publishAxis = useQuery(
    animePublishQueryOptions(animeId, { boundary, lang }),
  )

  return (
    <div className="flex flex-col gap-5">
      <section
        aria-label="게시 대상"
        className="border-border bg-surface flex flex-col gap-4 rounded-[16px] border p-6"
      >
        <PublishPanelHeader axis={publishAxis.data ?? null} />

        {publishAxis.isPending && <Skeleton height={420} radius={2} />}

        {publishAxis.isError && (
          <AreaError
            area="게시 대상"
            onRetry={() => {
              void publishAxis.refetch()
            }}
          />
        )}
        {publishAxis.isError && (
          <p
            role="alert"
            className="text-brand-coral text-center text-[12.5px]"
          >
            {describeFailure(publishAxis.error)}
          </p>
        )}

        {publishAxis.data && (
          <div className="flex flex-col gap-6 lg:flex-row">
            <div className="flex min-w-0 flex-[2] flex-col gap-4">
              <MetaStrip animeId={animeId} meta={publishAxis.data.meta} />
              <BoundaryBar
                boundary={publishAxis.data.boundary}
                episodeVisibility={publishAxis.data.episodeVisibility}
                lang={lang}
                onBoundaryChange={(next) => onSearchChange({ boundary: next })}
                onLangChange={(next) => onSearchChange({ lang: next })}
              />
              <BlockTable
                rows={publishAxis.data.rows}
                onCompare={setComparing}
              />
              {/*
               * 경계·언어가 바뀌면 열려 있던 확인 줄을 닫는다 — 모수가 바뀌어 확인한 영향
               * 범위가 낡기 때문이다(§5.2 6항 · §8 5항). 키를 갈아 상태째 새로 세운다.
               */}
              <PublishActionBar
                key={`${boundary ?? 'max'}-${lang ?? 'ko'}`}
                animeId={animeId}
                axis={publishAxis.data}
              />
            </div>

            <div className="border-border min-w-0 flex-1 lg:border-l lg:pl-6">
              <UploadTargetList
                pendingItems={publishAxis.data.pendingItems}
                excludedIsolated={publishAxis.data.excludedIsolated}
              />
            </div>
          </div>
        )}
      </section>

      <VisibilityPanel animeId={animeId} />

      {comparing && (
        <ComparisonModal
          animeId={animeId}
          blockType={comparing}
          boundary={boundary}
          lang={lang}
          onClose={() => setComparing(null)}
        />
      )}
    </div>
  )
}

/** 패널 머리 — 제목과 지표 3종. 지표는 응답 값 그대로이고 화면이 다시 세지 않는다(§3.3 1항). */
function PublishPanelHeader({ axis }: { axis: PublishAxis | null }) {
  return (
    <div className="flex flex-wrap items-start justify-between gap-4">
      {/* 1440 실측에서 지표 3장(352)과 한 줄에 서는 폭이다 — 더 넓으면 줄이 갈려 지표가
          제목 아래로 내려온다(시안은 제목 좌·지표 우 한 줄이다). */}
      <div className="max-w-[620px] min-w-0">
        <p className="text-secondary text-[10.5px] font-bold tracking-[0.08em]">
          {PUBLISH_MESSAGES.publishPanelEyebrow}
        </p>
        <h2 className="text-primary text-[19px] font-bold">
          {PUBLISH_MESSAGES.publishPanelTitle}
        </h2>
        <p className="text-secondary mt-1 text-[12.5px]">
          {PUBLISH_MESSAGES.publishPanelDescription}
        </p>
      </div>

      {axis && (
        <div className="flex shrink-0 gap-2">
          <MetricCard
            label={PUBLISH_MESSAGES.metricGeneratedViews}
            value={axis.metrics.generatedViews}
          />
          <MetricCard
            label={PUBLISH_MESSAGES.metricPublished}
            value={axis.metrics.published}
          />
          <MetricCard
            label={PUBLISH_MESSAGES.metricPending}
            value={axis.metrics.pending}
            isHighlighted
          />
        </div>
      )}
    </div>
  )
}

interface MetricCardProps {
  label: string
  value: number
  isHighlighted?: boolean
}

/**
 * 지표 카드.
 *
 * `ko·en 합산`을 매 카드에 다는 것은 표·업로드 목록이 **선택 언어**이기 때문이다 — 없으면
 * 「대기 6인데 목록은 3건」이 화면 결함으로 읽힌다(§2 표 9-1항 · 케이스 15).
 */
function MetricCard({ label, value, isHighlighted }: MetricCardProps) {
  return (
    <div
      className={`flex w-[112px] flex-col gap-0.5 rounded-[12px] border px-3.5 py-2.5 ${
        isHighlighted
          ? 'border-brand-coral-soft bg-brand-coral-tint'
          : 'border-border bg-surface'
      }`}
    >
      <p className="text-secondary text-[11.5px]">{label}</p>
      <p
        className={`text-[24px] font-bold ${isHighlighted ? 'text-brand-coral' : 'text-primary'}`}
      >
        {value}
      </p>
      <p className="text-secondary text-[10.5px]">
        {PUBLISH_MESSAGES.metricLanguageNote}
      </p>
    </div>
  )
}
