import { useState } from 'react'
import { Link } from '@tanstack/react-router'
import { formatTimestamp } from '@/lib/format-timestamp'
import type { CowatchTitle } from '@/schemas/cowatch-titles'
import {
  attachedOttStatus,
  failureLine,
  isMovie,
  stepChip,
  titleName,
} from './display'
import type { StepState } from './display'
import { COWATCH_MESSAGES } from './messages'
import type { PosterKind } from '@/components/poster/poster-export'
import { PosterSlot } from './PosterSlot'
import { Banner, CountChip, PageHeading, Pill } from './ui'
import type { AutoPoster } from './use-auto-poster'
import { UNCHANGED } from '@/components/poster/use-poster-crop'
import type { PosterNotice } from '@/components/poster/use-poster-crop'
import type { TitleWrites } from './use-title-writes'

interface TitleHeaderProps {
  title: CowatchTitle
  currentState: StepState
  writes: TitleWrites
  /** 작품 추가 직후의 기본 포스터(SD-34) — 진행은 두 칸에, 안내는 머리 아래 배너로. */
  autoPoster?: Pick<AutoPoster, 'isRunning' | 'notice' | 'dismiss'>
}

/**
 * 서버가 포스터 쓰기(올리기·지우기)를 거절했을 때의 안내 — 머리 배너와 그 칸이 같은 값을 쓴다.
 * 서버 검사(내용 바이트)는 화면 검사보다 엄격해 화면을 지난 파일도 거절될 수 있다.
 */
function posterFailureNotice(writes: TitleWrites): PosterNotice | null {
  const failure = writes.feedback
  if (failure === null || failure.tone !== 'error') return null
  if (failure.kind !== 'cover' && failure.kind !== 'banner') return null
  return {
    kind: failure.kind,
    title: failure.text,
    detail: UNCHANGED,
    short: '올리지 못함 — 지금 포스터 그대로',
  }
}

/**
 * 작품 화면 머리(시안 1D~4 PageTitle) — 빵부스러기(「같이보기 작품 › {이름}」), 제목 「같이보기 회차
 * 수집」과 설명, 오른쪽에 포스터 칸 두 개(목록 포스터·메인 배너)와 지금 단계 칩. 포스터를 못
 * 올렸으면 머리 아래 빨간 배너(시안 230.6)를 펴고 그 칸에 짧은 줄을 붙인다. 마지막 수집이
 * 실패했으면 단계·사유·시각을 편다.
 *
 * 「이 작품 변경 이력」은 시안에 없지만 작품별 이력 진입점이라 빵부스러기 줄 오른쪽에 둔다. 영화
 * 작품은 이름 옆에 「영화」 칩을 단다(SD-32).
 *
 * 기본 포스터(SD-34)가 멈췄으면 그 안내(§3.4)를 포스터 배너 자리에 한 번 편다 — 그 한 번의 올리기
 * 실패도 서버 문구가 아니라 기본 포스터 안내로 보인다. 포스터 칸에서 다른 일을 시작하면 거둔다.
 */
export function TitleHeader({
  title,
  currentState,
  writes,
  autoPoster,
}: TitleHeaderProps) {
  const name = titleName(title)
  const [posterNotice, setPosterNotice] = useState<PosterNotice | null>(null)
  /** 고른 파일을 화면이 거절했거나(요청 전) 서버가 거절했다 — 어느 쪽이든 같은 배너다. */
  const shownPosterNotice = posterNotice ?? posterFailureNotice(writes)
  const autoNotice = posterNotice === null ? (autoPoster?.notice ?? null) : null
  const isAutoPosterRunning = autoPoster?.isRunning ?? false

  function noticeFor(kind: PosterKind) {
    return shownPosterNotice?.kind === kind ? shownPosterNotice : null
  }

  function handleNotice(notice: PosterNotice | null) {
    autoPoster?.dismiss()
    setPosterNotice(notice)
  }

  return (
    <header className="flex flex-col gap-2">
      <div className="flex items-center justify-between gap-3">
        <nav
          aria-label="빵부스러기"
          className="text-secondary/70 text-[11px] font-medium"
        >
          <Link
            to="/cowatch/titles"
            search={{ page: 1 }}
            className="hover:underline"
          >
            같이보기 작품
          </Link>
          <span aria-hidden>{'  ›  '}</span>
          <span>{name}</span>
          {isMovie(title) && (
            <span className="ml-1.5 inline-flex align-middle">
              <Pill tone="blue">{COWATCH_MESSAGES.movie}</Pill>
            </span>
          )}
        </nav>
        <Link
          to="/cowatch/titles/history"
          search={{ titleId: title.cowatchTitleId, page: 1 }}
          className="text-secondary/70 text-[11px] font-medium hover:underline"
        >
          이 작품 변경 이력
        </Link>
      </div>

      <PageHeading
        title={COWATCH_MESSAGES.titlePageTitle}
        description={COWATCH_MESSAGES.titlePageDescription}
        aside={
          <>
            <div className="flex flex-wrap items-start gap-2">
              <PosterSlot
                kind="cover"
                cowatchTitleId={title.cowatchTitleId}
                assetUrl={title.coverAssetUrl}
                writes={writes}
                isAutoPosterRunning={isAutoPosterRunning}
                notice={noticeFor('cover')}
                onNotice={handleNotice}
              />
              <PosterSlot
                kind="banner"
                cowatchTitleId={title.cowatchTitleId}
                assetUrl={title.bannerAssetUrl}
                writes={writes}
                isAutoPosterRunning={isAutoPosterRunning}
                notice={noticeFor('banner')}
                onNotice={handleNotice}
              />
            </div>
            <CountChip>{stepChip(currentState)}</CountChip>
          </>
        }
      />

      {autoNotice !== null ? (
        <div className="mt-3">
          <Banner
            tone={autoNotice.tone}
            role={autoNotice.tone === 'error' ? 'alert' : 'status'}
            title={autoNotice.title}
          >
            {autoNotice.detail}
          </Banner>
        </div>
      ) : (
        shownPosterNotice !== null && (
          <div className="mt-3">
            <Banner tone="error" role="alert" title={shownPosterNotice.title}>
              {shownPosterNotice.detail}
            </Banner>
          </div>
        )
      )}

      {/* TMDB 실패(작품 칸)와 붙은 OTT의 실패(상태 행)를 따로 보인다 — 서로 지우지 않는다(SD-14). */}
      {[
        ...(title.lastError === null ? [] : [title.lastError]),
        ...attachedOttStatus(title).flatMap((row) =>
          row.lastError === null ? [] : [row.lastError],
        ),
      ].map((failure) => (
        <div key={failure.stage} className="mt-3">
          <Banner
            tone="error"
            role="alert"
            title={`마지막 수집 실패 · ${failureLine(failure)} · ${formatTimestamp(failure.at)}`}
          >
            {COWATCH_MESSAGES.unchangedByFailure}
          </Banner>
        </div>
      ))}
    </header>
  )
}
