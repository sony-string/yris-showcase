import { useEffect } from 'react'
import { hasPlayableLink } from '@/lib/cowatch-links'
import type { CowatchTitle } from '@/schemas/cowatch-titles'
import { formatRanges, linkChips } from './display'
import { ExtensionBanner } from './ExtensionBanner'
import { COWATCH_MESSAGES } from './messages'
import { NetflixEpisodeTable } from './NetflixEpisodeTable'
import { NetflixSource } from './NetflixSource'
import { Banner } from './ui'
import type { NetflixExtension } from './use-netflix-extension'
import type { NetflixPreviewState } from './use-netflix-preview'
import type { TitleWrites, WriteFeedback, WriteKind } from './use-title-writes'

/** 이 단계 머리의 요약 줄에 모으는 쓰기 — 행 단위 문구는 그 행에 붙는다. */
const SUMMARY_KINDS: WriteKind[] = [
  'netflix-attach',
  'netflix-refresh',
  'netflix-detach',
]

/** 당겨짐 배너 본문(시안 2D banner/bad) — 시안의 가정 예시 번호(26~35화 등)는 뺐다. */
const PULL_GUIDE =
  '끼우기는 화수를 보지 않고 순서로 채운다. 제목이 어긋난 회차의 링크를 떼고, 그 자리에 맞는 넷플릭스 회차를 직접 넣은 뒤 「넷플릭스 다시 수집」을 누르면 그 뒤 회차부터 제자리에 끼워진다. 못 찾은 회차는 빈 채 「누락」으로 남는다'

/** 그 밖의 예외 배너 본문(시안 2D banner/warn). */
const OTHER_EXCEPTIONS =
  '넷플릭스가 TMDB보다 많으면 남는 회차는 끼우지 않고 적어 둔다 → 「TMDB 작품이 맞는지 본다」 경고 · 제목이 다르면 「≠ 제목 다름 — 같은 작품인지 본다」 칩만 뜨고 끼우기는 된다 · 다시 수집에서 사라진 회차는 「넷플릭스에서 사라짐」으로 남고 링크만 빈다'

/** 요약 줄 색 — 결과는 파랑(banner/info), 실패는 빨강(banner/bad). */
const FEEDBACK_TONES: Record<WriteFeedback['tone'], string> = {
  info: 'bg-blue-subtle text-blue-vivid',
  error: 'bg-red-subtle text-red-vivid',
}

interface NetflixStepPanelProps {
  title: CowatchTitle
  writes: TitleWrites
  preview: NetflixPreviewState
  extension: NetflixExtension
}

/**
 * 넷플릭스 탭의 바닥 줄 왼쪽 안내 — 상태마다 시안 ActionRow 문구(2A·2B·2D·2E). 「③단계로」는 늘
 * 켠다(SPEC §3.7).
 */
export function netflixActionNote(title: CowatchTitle): string {
  const empty = linkChips(title.episodes, 'NETFLIX').empty
  const total = title.episodes.length
  const linked = total - empty
  if (title.netflixTitles.length === 0)
    return '링크를 끼우지 않아도 ③으로 갈 수 있다'
  if (title.netflixTitles.some((attached) => attached.titleMismatch)) {
    return `링크 ${linked} / ${total} · 제목이 다른 넷플릭스 작품이 붙어 있다 — 떼고 맞는 주소를 붙인다`
  }
  if (empty > 0) {
    return '빈 회차가 있어도 ③으로 갈 수 있다 · 어긋난 링크는 공개하면 그대로 나가니 먼저 고친다'
  }
  return `링크 ${linked} / ${total} · ③은 건너뛰어도 된다 — 우리 회차 연결은 공개·조회 조건이 아니다`
}

/**
 * ② OTT 링크의 넷플릭스 탭 — 찾기·끼우기·다시 수집·행별 넣기와 떼기(US-2·US-3, 시안 230.2A~2E). 지금
 * ② 구성 그대로다(SPEC-FDH-409-admin §3.11). 카드·탭·바닥 줄은 `OttStepPanel`이 둔다.
 * 넷플릭스는 관리자 크롬의 어드민 확장이 읽는다 — ②에 처음 들어설 때 확장 설치를 확인한다(US-8).
 */
export function NetflixStepPanel({
  title,
  writes,
  preview,
  extension,
}: NetflixStepPanelProps) {
  const { ensureChecked } = extension
  useEffect(() => ensureChecked(), [ensureChecked])
  const hasAttached = title.netflixTitles.length > 0
  const empty = linkChips(title.episodes, 'NETFLIX').empty
  // 당겨짐 배너는 시안 2D 상태(붙은 작품 · 빈 회차)에만 — 제목이 다른 작품이 붙은 2E는 떼기가 먼저다.
  const showPullBanners =
    hasAttached &&
    empty > 0 &&
    !title.netflixTitles.some((attached) => attached.titleMismatch)
  const feedback = writes.feedback
  // 끼우기 실패는 미리 모은 결과 카드에 붙는다 — 거기가 누른 자리다.
  const summary =
    feedback !== null &&
    SUMMARY_KINDS.includes(feedback.kind) &&
    !(feedback.kind === 'netflix-attach' && feedback.tone === 'error')
      ? feedback
      : null

  return (
    <>
      <ExtensionBanner extension={extension} />
      <NetflixSource
        title={title}
        preview={preview}
        writes={writes}
        extension={extension}
        notice={
          summary !== null && (
            <p
              role={summary.tone === 'error' ? 'alert' : 'status'}
              className={`rounded-[10px] px-4 py-[11px] text-[12px] font-bold ${FEEDBACK_TONES[summary.tone]}`}
            >
              {summary.text}
            </p>
          )
        }
      />
      {showPullBanners && (
        <>
          <Banner tone="error" title={COWATCH_MESSAGES.pullNotice}>
            {`빈 회차 ${formatRanges(
              title.episodes
                .filter((episode) => !hasPlayableLink(episode, 'NETFLIX'))
                .map((episode) => episode.cumulativeNumber),
            )} · ${PULL_GUIDE}`}
          </Banner>
          <Banner tone="warn" title="그 밖의 예외">
            {OTHER_EXCEPTIONS}
          </Banner>
        </>
      )}
      <NetflixEpisodeTable
        title={title}
        writes={writes}
        extension={extension}
      />
    </>
  )
}
