import { useState } from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { Button } from '@astryxdesign/core'
import { invalidateAfterMetaPublish, publishAnimeMeta } from '@/api/publish'
import type { MetaPublishResult, PublishAxis } from '@/schemas/publish'
import {
  PUBLISH_MESSAGES,
  describeFailure,
  formatMetaLoaded,
  formatMetaPublishResult,
} from './messages'

interface MetaStripProps {
  animeId: number
  meta: PublishAxis['meta']
}

/**
 * 적재 상태 줄 + 메타 게시 (FR-6·8).
 *
 * **확인을 두지 않는다** — PRD가 요구하지 않고, 시안에 확인 상태가 없고, 재실행이 더하기만이라
 * 무해하다(ARCH §4.3 6항 · SPEC §2 메타 3-1항). 실행 중에는 이 버튼만 잠근다: 다른 영역은
 * 계속 쓸 수 있어야 영역 격리가 성립한다.
 */
export function MetaStrip({ animeId, meta }: MetaStripProps) {
  const queryClient = useQueryClient()
  const [result, setResult] = useState<MetaPublishResult | null>(null)
  const [failure, setFailure] = useState<string | null>(null)

  const publish = useMutation({
    mutationFn: () => publishAnimeMeta(animeId),
    onSuccess: async (published) => {
      setFailure(null)
      setResult(published)
      // 재조회 지도 — 메타 게시는 게시 축 하나다.
      await invalidateAfterMetaPublish(queryClient, animeId)
    },
    onError: (error: unknown) => {
      setResult(null)
      setFailure(describeFailure(error))
    },
  })

  // `null` 여부 하나가 두 상태를 가른다(§3.3) — 좁힌 값을 그대로 들고 내려간다.
  const publishedAt = meta.publishedAt
  const isLoaded = publishedAt !== null

  return (
    <section
      aria-label="메타 적재 상태"
      className="border-border bg-surface flex flex-col gap-2 rounded-[12px] border px-[18px] py-3"
    >
      <div className="flex items-center justify-between gap-4">
        <div className="min-w-0">
          <p className="text-secondary text-[10.5px] font-bold tracking-[0.08em]">
            {PUBLISH_MESSAGES.metaEyebrow}
          </p>
          <p className="text-secondary text-[12px]">
            {PUBLISH_MESSAGES.metaDescription}
          </p>
        </div>

        <p
          className={`shrink-0 text-[12.5px] font-bold ${isLoaded ? 'text-primary' : 'text-brand-coral'}`}
        >
          {publishedAt === null
            ? PUBLISH_MESSAGES.metaNotPublished
            : formatMetaLoaded(meta.loadedEpisodeCount, publishedAt)}
        </p>

        <Button
          variant={isLoaded ? 'secondary' : 'primary'}
          size="sm"
          label={PUBLISH_MESSAGES.metaPublishAction}
          isLoading={publish.isPending}
          onClick={() => publish.mutate()}
        />
      </div>

      {/* 결과는 그 줄 아래 인라인이다 — 토스트를 만들지 않는다(§3.4 3항). */}
      {result && (
        <p role="status" className="text-secondary text-[12px]">
          {formatMetaPublishResult(result)}
        </p>
      )}
      {failure && (
        <p role="alert" className="text-brand-coral text-[12px]">
          {failure}
        </p>
      )}
    </section>
  )
}
