import { useState } from 'react'
import type { CowatchTitle } from '@/schemas/cowatch-titles'
import { DetachDialog } from './DetachDialog'
import { insertedCount, netflixTitleUrl, titleName } from './display'
import { foundByLabel } from './messages'
import { BUTTON, Pill } from './ui'
import type { TitleWrites } from './use-title-writes'

interface AttachedTitlesProps {
  title: CowatchTitle
  writes: TitleWrites
}

/** 「이 넷플릭스 작품 떼기」 — 시안 btn 글자색(#8e2600 = flag-text). 제목이 다르면 테두리도 빨갛다(시안 2E). */
function detachButtonClass(titleMismatch: boolean) {
  const base = BUTTON.small.replace('text-primary', 'text-flag-text')
  return titleMismatch ? base.replace('border-border', 'border-red-ring') : base
}

/** 넷플릭스 작품 페이지를 새 탭으로 여는 회색 알약 「↗」(시안 2A pill/↗). */
export function NetflixTitleLink({
  netflixTitleId,
}: {
  netflixTitleId: number
}) {
  return (
    <a
      href={netflixTitleUrl(netflixTitleId)}
      target="_blank"
      rel="noopener noreferrer"
      aria-label={`넷플릭스 ${netflixTitleId} 새 탭으로 열기`}
      className="bg-muted text-secondary inline-flex items-center rounded-full px-[9px] py-[3px] text-[10px] leading-[15px] font-bold"
    >
      ↗
    </a>
  )
}

/**
 * 붙은 넷플릭스 작품 줄(시안 2B·2E source-row) — 작품마다 알약 한 줄과 「이 넷플릭스 작품 떼기」.
 * 넷플릭스 작품 이름은 저장하지 않는 값이라 알약에서 뺀다(LD-3).
 */
export function AttachedTitles({ title, writes }: AttachedTitlesProps) {
  const [detaching, setDetaching] = useState<number | null>(null)

  if (title.netflixTitles.length === 0) return null
  const detachingTitle = title.netflixTitles.find(
    (attached) => attached.netflixTitleId === detaching,
  )

  return (
    <>
      <ul
        aria-label="붙은 넷플릭스 작품"
        className="flex min-w-0 flex-1 flex-col gap-2"
      >
        {title.netflixTitles.map((attached) => (
          <li
            key={attached.netflixTitleId}
            className="flex flex-wrap items-center gap-1.5"
          >
            <Pill tone={attached.titleMismatch ? 'orange' : 'green'}>
              {`넷플릭스 ${attached.netflixTitleId} · ${insertedCount(title.episodes, 'NETFLIX', String(attached.netflixTitleId))}화 끼움 · ${foundByLabel(attached.foundBy)}`}
            </Pill>
            <NetflixTitleLink netflixTitleId={attached.netflixTitleId} />
            {attached.titleMismatch && (
              <Pill tone="red">{`제목 다름 — TMDB는 「${titleName(title)}」`}</Pill>
            )}
            {attached.leftoverVideoIds.length > 0 && (
              <Pill tone="orange">
                {`넷플릭스 회차 ${attached.leftoverVideoIds.length}개가 남는다. TMDB 작품이 맞는지 본다`}
              </Pill>
            )}
            <button
              type="button"
              aria-label={`넷플릭스 ${attached.netflixTitleId} 떼기`}
              className={detachButtonClass(attached.titleMismatch)}
              disabled={writes.isWriting}
              onClick={() => setDetaching(attached.netflixTitleId)}
            >
              이 넷플릭스 작품 떼기
            </button>
          </li>
        ))}
      </ul>

      {detachingTitle !== undefined && (
        <DetachDialog
          netflixTitleId={detachingTitle.netflixTitleId}
          foundBy={detachingTitle.foundBy}
          episodes={title.episodes}
          isSubmitting={writes.detachNetflix.isPending}
          onClose={() => setDetaching(null)}
          onConfirm={() => {
            const netflixTitleId = detachingTitle.netflixTitleId
            setDetaching(null)
            writes.detachNetflix.mutate(netflixTitleId)
          }}
        />
      )}
    </>
  )
}
