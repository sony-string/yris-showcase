import { useEffect } from 'react'
import { formatShortTimestamp } from '@/lib/format-timestamp'
import type { CowatchTitle } from '@/schemas/cowatch-titles'
import {
  CoupangPlayAttachedPills,
  CoupangPlayAttachedTitles,
} from './CoupangPlayAttachedTitles'
import { CoupangPlayEpisodeTable } from './CoupangPlayEpisodeTable'
import {
  CoupangPlayPreviewError,
  CoupangPlayPreviewTable,
} from './CoupangPlayPreviewTable'
import { CoupangPlaySource } from './CoupangPlaySource'
import { attachedCoupangPlayTitles, isMovie } from './display'
import { ExtensionBanner } from './ExtensionBanner'
import { COUPANG_PLAY_MESSAGES } from './messages'
import { BUTTON, Banner } from './ui'
import { coupangPlayPreviewPhase } from './use-coupang-play-preview'
import type { CoupangPlayPreviewState } from './use-coupang-play-preview'
import type { NetflixExtension } from './use-netflix-extension'
import type { TitleWrites, WriteKind } from './use-title-writes'

/** 이 탭의 요약 줄에 모으는 쓰기 — 행 단위 문구는 그 행에 붙는다. 붙이기 실패는 미리보기 카드에. */
const SUMMARY_KINDS: WriteKind[] = [
  'coupang-play-attach',
  'coupang-play-refresh',
  'coupang-play-detach',
]

interface CoupangPlayStepPanelProps {
  title: CowatchTitle
  writes: TitleWrites
  preview: CoupangPlayPreviewState
  extension: NetflixExtension
}

/**
 * ② OTT 링크의 쿠팡플레이 탭(TVING 탭과 같은 꼴, cowatch-extension#66 계약서 §5.4).
 *
 * 붙은 작품이 없으면 입력칸부터, 있으면 붙은 작품 줄(「작품 더 붙이기」를 누르면 입력칸)과 회차 표를
 * 보인다. 쿠팡플레이는 관리자 크롬의 어드민 확장이 읽는다 — 확장 없음·업데이트 필요·꺼짐이면 지금
 * `ExtensionBanner`를 그대로 쓰고 입력·미리보기·붙이기·직접 넣기를 끈다.
 *
 * 영화 작품은 직접 넣기만 연다(계약서 §14, TVING 영화 SD-40 본뜸) — 작품 주소 입력·미리보기·붙이기·다시
 * 수집 없이 안내 줄, 붙은 영화 요약, 회차 1행 표만 그린다. 서버가 첫 직접 넣기에서 그 영화 행을 만든다.
 */
export function CoupangPlayStepPanel({
  title,
  writes,
  preview,
  extension,
}: CoupangPlayStepPanelProps) {
  const { ensureChecked } = extension
  useEffect(() => ensureChecked(), [ensureChecked])
  const isReady = extension.isReady
  const movie = isMovie(title)
  const hasAttached = attachedCoupangPlayTitles(title).length > 0
  const isFinding = !hasAttached || preview.isFinding
  const phase = coupangPlayPreviewPhase(
    preview,
    writes.attachCoupangPlay.isPending,
  )
  const feedback = writes.feedback
  const summary =
    feedback !== null &&
    SUMMARY_KINDS.includes(feedback.kind) &&
    !(feedback.kind === 'coupang-play-attach' && feedback.tone === 'error')
      ? feedback
      : null
  const status = title.ottStatus.find((row) => row.provider === 'COUPANG_PLAY')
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
              {summary.kind === 'coupang-play-refresh' && failure !== null && (
                <p>
                  {`쿠팡플레이 실패 · ${formatShortTimestamp(failure.at)} · ${COUPANG_PLAY_MESSAGES.failureNote}`}
                </p>
              )}
              {summary.kind === 'coupang-play-refresh' && (
                <button
                  type="button"
                  className={BUTTON.small}
                  disabled={writes.isWriting || !isReady}
                  onClick={() => writes.refreshCoupangPlay.mutate(undefined)}
                >
                  {COUPANG_PLAY_MESSAGES.retry}
                </button>
              )}
            </div>
          </Banner>
        ) : (
          <p
            role="status"
            className="bg-blue-subtle text-blue-vivid rounded-[10px] px-4 py-[11px] text-[12px] font-bold"
          >
            {summary.kind === 'coupang-play-refresh'
              ? `${COUPANG_PLAY_MESSAGES.refresh} · ${summary.text}`
              : summary.text}
          </p>
        ))}

      {movie ? (
        <div className="flex flex-col gap-2">
          <p role="note" className="text-secondary/70 text-[11px]">
            {COUPANG_PLAY_MESSAGES.movieGuide}
          </p>
          <CoupangPlayAttachedPills title={title} />
        </div>
      ) : isFinding ? (
        <>
          {hasAttached && (
            <div className="flex flex-wrap items-center gap-2">
              <CoupangPlayAttachedPills title={title} />
              <button
                type="button"
                className={`${BUTTON.small} ml-auto`}
                disabled={writes.isWriting || !isReady}
                onClick={() => writes.refreshCoupangPlay.mutate(undefined)}
              >
                {COUPANG_PLAY_MESSAGES.refresh}
              </button>
            </div>
          )}
          <CoupangPlaySource
            title={title}
            preview={preview}
            writes={writes}
            extension={extension}
          />
          {phase === 'error' && previewVariables !== undefined && (
            <CoupangPlayPreviewError
              error={preview.preview.error}
              onRetry={() => preview.preview.mutate(previewVariables)}
            />
          )}
          {(phase === 'ready' || phase === 'attaching') &&
            previewData !== undefined && (
              <CoupangPlayPreviewTable
                title={title}
                result={previewData}
                writes={writes}
                isReady={isReady}
                onRepick={preview.reset}
              />
            )}
        </>
      ) : (
        <CoupangPlayAttachedTitles
          title={title}
          writes={writes}
          isReady={isReady}
          onFindMore={preview.startFinding}
        />
      )}

      <CoupangPlayEpisodeTable
        title={title}
        writes={writes}
        isReady={isReady}
      />
    </>
  )
}
