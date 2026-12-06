import { Link } from '@tanstack/react-router'
import { providerLabel } from '@/lib/cowatch-links'
import type { CowatchTitle } from '@/schemas/cowatch-titles'
import { CoupangPlayStepPanel } from './CoupangPlayStepPanel'
import type { OttTab } from './display'
import { COWATCH_MESSAGES } from './messages'
import { NetflixStepPanel, netflixActionNote } from './NetflixStepPanel'
import { StepLink } from './StepLink'
import { TvingStepPanel } from './TvingStepPanel'
import { StepActions, StepCard } from './ui'
import type { CoupangPlayPreviewState } from './use-coupang-play-preview'
import type { NetflixExtension } from './use-netflix-extension'
import type { NetflixPreviewState } from './use-netflix-preview'
import type { TitleWrites } from './use-title-writes'
import type { TvingPreviewState } from './use-tving-preview'

/** 단계 설명(Figma 409.A1A head). */
const DESCRIPTION =
  'OTT마다 회차를 통산 순서로 끼운다. 넷플릭스는 Wikidata 짝이나 주소로, TVING은 검색해서 묶음 안 작품을 골라, 쿠팡플레이는 작품 주소나 ID로 붙인다. 탭 이름에 그 OTT의 링크 수, 붙은 작품이 없으면 「없음」'

const TABS: {
  tab: OttTab
  provider: 'NETFLIX' | 'TVING' | 'COUPANG_PLAY'
}[] = [
  { tab: 'netflix', provider: 'NETFLIX' },
  { tab: 'tving', provider: 'TVING' },
  { tab: 'coupang-play', provider: 'COUPANG_PLAY' },
]

/** 탭 이름 옆 수 — 「24/47」, 붙은 작품이 없으면 「없음」(§3.11). */
export function ottTabCount(title: CowatchTitle, provider: string): string {
  const status = title.ottStatus.find((row) => row.provider === provider)
  if (status === undefined || status.titleCount === 0) {
    return COWATCH_MESSAGES.none
  }
  return `${status.linkCount}/${title.episodes.length}`
}

/**
 * TVING·쿠팡플레이 탭 바닥 줄 — 「링크 넷플릭스 24 / 47 · TVING 47 / 47 · 쿠팡플레이 없음 · ③은 건너뛰어도
 * 된다」(Figma 409.A2*).
 */
function ottActionNote(title: CowatchTitle): string {
  const total = title.episodes.length
  const parts = title.ottStatus.map((row) =>
    row.titleCount === 0
      ? `${providerLabel(row.provider)} ${COWATCH_MESSAGES.none}`
      : `${providerLabel(row.provider)} ${row.linkCount} / ${total}`,
  )
  return `링크 ${parts.join(' · ')} · ③은 건너뛰어도 된다`
}

interface OttStepPanelProps {
  title: CowatchTitle
  /** 주소 `?ott=` — 모르는 값·없음은 넷플릭스. */
  ott: OttTab
  writes: TitleWrites
  preview: NetflixPreviewState
  tvingPreview: TvingPreviewState
  coupangPlayPreview: CoupangPlayPreviewState
  extension: NetflixExtension
}

/**
 * ② OTT 링크(SPEC-FDH-409-admin §3.11 · Figma 409.A1A~C) — [넷플릭스 | TVING | 쿠팡플레이] 탭. 넷플릭스
 * 탭은 지금 ② 구성 그대로, TVING 탭은 검색 → 묶음 → 미리보기 → 붙이기, 쿠팡플레이 탭은 작품 주소 →
 * 미리보기 → 붙이기(cowatch-extension#66). 영화 작품도 TVING·쿠팡플레이 탭이 있고 직접 넣기만 한다(SD-40,
 * W28, 계약서 §14). 탭 이동은 주소만 바꾼다(쓰기 없음). 미리보기는 라우트가 들고 있어 탭을 옮겨도 남는다.
 */
export function OttStepPanel({
  title,
  ott,
  writes,
  preview,
  tvingPreview,
  coupangPlayPreview,
  extension,
}: OttStepPanelProps) {
  const current: OttTab = ott

  return (
    <>
      <StepCard title="② OTT 링크" description={DESCRIPTION}>
        <div
          role="tablist"
          aria-label="OTT"
          className="border-border flex items-end gap-6 border-b"
        >
          {TABS.map(({ tab, provider }) => {
            const selected = tab === current
            const count = ottTabCount(title, provider)
            return (
              <Link
                key={tab}
                role="tab"
                aria-selected={selected}
                to="/cowatch/titles/$cowatchTitleId"
                params={{ cowatchTitleId: String(title.cowatchTitleId) }}
                search={{ step: 2, ott: tab }}
                className={`-mb-px flex items-baseline gap-1.5 border-b-2 px-0.5 pb-2 text-[13px] font-bold ${
                  selected
                    ? 'border-brand-coral text-primary'
                    : 'text-secondary/70 border-transparent'
                }`}
              >
                <span>{providerLabel(provider)}</span>{' '}
                <span
                  className={`text-[11px] ${selected ? 'text-brand-coral' : ''}`}
                >
                  {count}
                </span>
              </Link>
            )
          })}
        </div>
        {current === 'netflix' && (
          <NetflixStepPanel
            title={title}
            writes={writes}
            preview={preview}
            extension={extension}
          />
        )}
        {current === 'tving' && (
          <TvingStepPanel
            title={title}
            writes={writes}
            preview={tvingPreview}
            extension={extension}
          />
        )}
        {current === 'coupang-play' && (
          <CoupangPlayStepPanel
            title={title}
            writes={writes}
            preview={coupangPlayPreview}
            extension={extension}
          />
        )}
      </StepCard>
      <StepActions
        note={
          current === 'netflix'
            ? netflixActionNote(title)
            : ottActionNote(title)
        }
      >
        <StepLink title={title} step={1} label="이전" />
        <StepLink title={title} step={3} label="③단계로" isPrimary />
      </StepActions>
    </>
  )
}
