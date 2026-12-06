import { useEffect } from 'react'
import { formatShortTimestamp } from '@/lib/format-timestamp'
import type { CowatchTitle } from '@/schemas/cowatch-titles'
import { attachedTvingTitles, isMovie } from './display'
import { ExtensionBanner } from './ExtensionBanner'
import { TVING_MESSAGES } from './messages'
import { TvingAttachedPills, TvingAttachedTitles } from './TvingAttachedTitles'
import { TvingEpisodeTable } from './TvingEpisodeTable'
import { TvingPreviewError, TvingPreviewTable } from './TvingPreviewTable'
import { TvingSource } from './TvingSource'
import { BUTTON, Banner } from './ui'
import type { NetflixExtension } from './use-netflix-extension'
import type { TitleWrites, WriteKind } from './use-title-writes'
import { tvingPreviewPhase } from './use-tving-preview'
import type { TvingPreviewState } from './use-tving-preview'

/** 이 탭의 요약 줄에 모으는 쓰기 — 행 단위 문구는 그 행에 붙는다. 붙이기 실패는 미리보기 카드에. */
const SUMMARY_KINDS: WriteKind[] = [
  'tving-attach',
  'tving-refresh',
  'tving-detach',
]

interface TvingStepPanelProps {
  title: CowatchTitle
  writes: TitleWrites
  preview: TvingPreviewState
  extension: NetflixExtension
}

/**
 * ② OTT 링크의 TVING 탭(SPEC-FDH-409-admin §3.11 TVING 탭 상태 · Figma 409.A1B~A2G).
 *
 * 붙은 작품이 없으면 검색칸부터, 있으면 붙은 작품 줄(「작품 더 찾기」를 누르면 검색칸)과 회차 표를
 * 보인다. TVING은 관리자 크롬의 어드민 확장이 읽는다 — 확장 없음·업데이트 필요·꺼짐이면 지금
 * `ExtensionBanner`를 그대로 쓰고 검색·미리보기·붙이기·직접 넣기를 끈다.
 *
 * 영화 작품은 직접 넣기만 연다(SD-40, W28) — 검색·묶음·미리보기·다시 수집 없이 안내 줄, 붙은 영화 요약,
 * 회차 1행 표만 그린다. 판은 확장이 TVING에서 읽어 직접 넣기가 함께 올린다(SD-41).
 */
export function TvingStepPanel({
  title,
  writes,
  preview,
  extension,
}: TvingStepPanelProps) {
  const { ensureChecked } = extension
  useEffect(() => ensureChecked(), [ensureChecked])
  const isReady = extension.isReady
  const movie = isMovie(title)
  const hasAttached = attachedTvingTitles(title).length > 0
  const isFinding = !hasAttached || preview.isFinding
  const phase = tvingPreviewPhase(preview, writes.attachTving.isPending)
  const feedback = writes.feedback
  const summary =
    feedback !== null &&
    SUMMARY_KINDS.includes(feedback.kind) &&
    !(feedback.kind === 'tving-attach' && feedback.tone === 'error')
      ? feedback
      : null
  const status = title.ottStatus.find((row) => row.provider === 'TVING')
  const failure = status?.lastError ?? null
  const previewData = preview.preview.data
  const previewVariables = preview.preview.variables

  return (
    <>
      <ExtensionBanner extension={extension} />

      {summary !== null &&
        (summary.tone === 'error' ? (
          <Banner tone="error" role="alert" title={summary.text}>
            <div className="flex flex-col items-start gap-2">
              {summary.kind === 'tving-refresh' && failure !== null && (
                <p>
                  {`TVING 실패 · ${formatShortTimestamp(failure.at)} · ${TVING_MESSAGES.failureNote}`}
                </p>
              )}
              {summary.kind === 'tving-refresh' && (
                <button
                  type="button"
                  className={BUTTON.small}
                  disabled={writes.isWriting || !isReady}
                  onClick={() => writes.refreshTving.mutate(undefined)}
                >
                  {TVING_MESSAGES.retry}
                </button>
              )}
            </div>
          </Banner>
        ) : (
          <p
            role="status"
            className="bg-blue-subtle text-blue-vivid rounded-[10px] px-4 py-[11px] text-[12px] font-bold"
          >
            {summary.kind === 'tving-refresh'
              ? `${TVING_MESSAGES.refresh} · ${summary.text}`
              : summary.text}
          </p>
        ))}

      {movie ? (
        <div className="flex flex-col gap-2">
          <p role="note" className="text-secondary/70 text-[11px]">
            {TVING_MESSAGES.movieGuide}
          </p>
          <TvingAttachedPills title={title} />
        </div>
      ) : isFinding ? (
        <>
          {hasAttached && (
            <div className="flex flex-wrap items-center gap-2">
              <TvingAttachedPills title={title} />
              <button
                type="button"
                className={`${BUTTON.small} ml-auto`}
                disabled={writes.isWriting || !isReady}
                onClick={() => writes.refreshTving.mutate(undefined)}
              >
                {TVING_MESSAGES.refresh}
              </button>
            </div>
          )}
          <TvingSource
            title={title}
            preview={preview}
            writes={writes}
            extension={extension}
          />
          {phase === 'error' && previewVariables !== undefined && (
            <TvingPreviewError
              error={preview.preview.error}
              onRetry={() => preview.preview.mutate(previewVariables)}
            />
          )}
          {(phase === 'ready' || phase === 'attaching') &&
            previewData !== undefined && (
              <TvingPreviewTable
                title={title}
                result={previewData}
                writes={writes}
                isReady={isReady}
                onRepick={preview.reset}
              />
            )}
        </>
      ) : (
        <TvingAttachedTitles
          title={title}
          writes={writes}
          isReady={isReady}
          onFindMore={preview.startFinding}
        />
      )}

      <TvingEpisodeTable title={title} writes={writes} isReady={isReady} />
    </>
  )
}
