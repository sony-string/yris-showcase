import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { Dialog } from '@astryxdesign/core/Dialog'
import { Icon } from '@astryxdesign/core/Icon'
import { IconButton } from '@astryxdesign/core/IconButton'
import { Spinner } from '@astryxdesign/core/Spinner'
import { inquiryFormQueryOptions } from '@/api/inquiry'
import { InlineFailure } from '@/components/InlineFailure'
import { InquiryDone } from '@/components/inquiry/InquiryDone'
import { InquiryForm } from '@/components/inquiry/InquiryForm'
import { useLanguage } from '@/hooks/use-language'
import { useAuthStore } from '@/stores/auth-store'
import type { ReportIntent } from '@/components/inquiry/report-intent'
import { track } from '@/lib/analytics'

/**
 * 가이드 오류 신고 — 읽던 회차를 그대로 실어 보내는 창구.
 *
 * 고객센터 페이지를 거치지 않는다. **창구 목록을 부르지 않고** 신고 폼 정의 하나만 받는 것이
 * 요점이다 — 여기서 고를 것은 신고의 내용이지 어느 창구로 갈지가 아니다.
 *
 * 작품·시즌·회차는 지금 보고 있는 값이라 잠근다. 사용자가 그 값을 고칠 수 있으면 "방금 본
 * 화면의 오류"라는 맥락이 깨지고, 고객센터 페이지의 신고 폼과 같은 물건이 된다.
 *
 * 경로는 로그인 여부를 따라간다. 가이드는 로그인 없이 읽는 문서라 오류를 발견하는 사람도
 * 로그인하지 않은 쪽이 많고, 그 사람이 낼 수 있어야 신고가 들어온다.
 */

/** 신고 창구의 슬러그 — 이 모달이 여는 폼은 이것 하나다. */
const GUIDE_REPORT_SLUG = 'guide-error-report'

export function GuideReportModal({
  anime,
  episode,
  blockTypes,
  prefill,
  onClose,
}: {
  anime: { animeId: number; title: string }
  episode: { seasonNumber: number; episodeNumber: number }
  /** 그 페이지에 실제로 그려진 블록 — 목차 선택지가 이것과의 교집합이 된다. */
  blockTypes: string[]
  /** 본문 선택 칩에서 열렸을 때의 맥락 — 시작 블록과 인용문. */
  prefill?: ReportIntent
  onClose: () => void
}) {
  const { t } = useTranslation()
  const language = useLanguage()
  const isMember = useAuthStore(
    (state) => state.isSessionResolved && state.accessToken !== null,
  )
  const scope = isMember ? 'member' : 'visitor'
  const [isDone, setIsDone] = useState(false)
  const form = useQuery(
    inquiryFormQueryOptions(language, scope, GUIDE_REPORT_SLUG),
  )

  return (
    <Dialog
      isOpen
      aria-label={t('guide.report.title')}
      onOpenChange={(open) => {
        if (!open) onClose()
      }}
      width="min(560px, calc(100vw - 2rem))"
    >
      <div className="relative flex max-h-[80vh] flex-col gap-4 overflow-y-auto p-2">
        <h2 className="text-primary font-heading text-xl font-bold">
          {t('guide.report.title')}
        </h2>

        {isDone ? (
          <InquiryDone variant="modal" onClose={onClose} />
        ) : form.isError ? (
          <InlineFailure
            message={t('common.error.temporary')}
            retryLabel={t('common.retry')}
            onRetry={() => void form.refetch()}
          />
        ) : form.data === undefined ? (
          <div
            role="status"
            aria-label={t('common.loading')}
            className="flex min-h-40 items-center justify-center"
          >
            <Spinner />
          </div>
        ) : (
          <InquiryForm
            definition={form.data}
            scope={scope}
            slug={GUIDE_REPORT_SLUG}
            locked={{
              episode: {
                animeId: anime.animeId,
                animeTitle: anime.title,
                seasonNumber: episode.seasonNumber,
                episodeNumber: episode.episodeNumber,
              },
            }}
            blockTypes={blockTypes}
            initial={initialFromPrefill(prefill, (quote) =>
              t('support.report.quotePrefix', { quote }),
            )}
            onSubmitted={(body) => {
              setIsDone(true)
              track('guide_report_submit', {
                anime_id: anime.animeId,
                season: episode.seasonNumber,
                episode: episode.episodeNumber,
                block_type:
                  typeof body.blockType === 'string'
                    ? body.blockType
                    : undefined,
              })
            }}
          />
        )}

        {/* 닫기 칩은 DOM 에서 맨 뒤다 — 앞에 두면 모달이 열리며 초점이 닫기에 잡힌다. */}
        <span className="absolute top-0 right-0">
          <IconButton
            label={t('common.close')}
            variant="secondary"
            size="sm"
            icon={<Icon icon="close" size="sm" />}
            onClick={onClose}
          />
        </span>
      </div>
    </Dialog>
  )
}

/**
 * 선택 칩이 준 맥락을 첫 값으로 옮긴다.
 *
 * 인용문은 **내용 칸의 첫 줄**이 되고 그 아래는 비워 둔다 — 사용자가 이어서 쓸 자리다. 목차와
 * 인용문 모두 고칠 수 있다: 칩이 짚은 블록이 사용자가 말하려던 블록이 아닐 수 있다.
 */
function initialFromPrefill(
  prefill: ReportIntent | undefined,
  quoteLine: (quote: string) => string,
): Record<string, unknown> | undefined {
  if (prefill === undefined) return undefined
  const initial: Record<string, unknown> = {}
  if (prefill.blockType !== null) initial.blockType = prefill.blockType
  if (prefill.quote !== null) initial.content = `${quoteLine(prefill.quote)}\n`
  return Object.keys(initial).length === 0 ? undefined : initial
}
