import { useId, useRef } from 'react'
import type { KeyboardEvent, RefObject, SVGProps } from 'react'
import { useTranslation } from 'react-i18next'
import { CoachmarkRing } from '@/components/Coachmark'
import { RecallCoachmark } from '@/components/RecallCoachmark'

export type EpisodeDialogView = 'form' | 'panel'

/** 탭 하나 — 높이 36 · 좌우 12 · 아이콘–글 6(Figma `244/ModeTabs`). 고른 탭만 흰 면·그림자·굵은 글이다. */
const TAB =
  'relative flex h-9 min-w-0 items-center justify-center gap-1.5 rounded-full px-3 text-base leading-5 whitespace-nowrap'
const TAB_SELECTED = 'bg-surface shadow-element text-primary font-bold'
const TAB_IDLE = 'text-secondary hover:text-primary font-medium'

interface EpisodeModeTabsProps {
  view: EpisodeDialogView
  /** 두 탭이 가리키는 내용 칸의 id와 각 탭의 id — 내용 칸은 고른 탭을 이름으로 쓴다. */
  ids: { tabpanel: string; form: string; panel: string }
  /** 「회차 직접 고르기」 — 패널 안의 [직접 고르기]로 돌아오면 초점을 여기로 옮긴다. */
  formTabRef: RefObject<HTMLButtonElement | null>
  onChange: (view: EpisodeDialogView) => void
  /** 첫 방문 안내를 띄울지와 그 닫기. */
  coachmark: { isShown: boolean; onDismiss: () => void }
  /** 표시 언어 — 바뀌면 안내를 새 문구로 다시 잰다. */
  language: string
}

/**
 * 회차 선택 창 오른쪽 칸 맨 위 두 갈래 탭(core-web #244 · Figma S8 `244/ModeTabs`) — [회차 직접 고르기 | 장면으로 찾기].
 * 폼과 회차 찾기 패널 어느 쪽이든 같은 자리에 선다(PC 칸 위 8·왼쪽 32, 모바일 표지 아래 24·왼쪽 32). PC는 오른쪽에
 * 창 닫기 칩 자리(32 + 14 + 간격 16)를 비운다.
 *
 * 탭 의미(`tablist`/`tab`)를 쓴다 — Astryx `TabList`는 페이지 이동용 `nav`(`aria-current`)라 같은 창 안 내용 전환에
 * 맞지 않는다. 화살표·Home·End는 초점만 옮기고 Enter·Space가 고른다(수동 활성화) — 패널을 열면 입력창으로 초점이
 * 가고 열기 기록(`chat_open`)이 남아, 화살표로 지나가기만 해도 열리면 안 된다.
 *
 * 모바일은 폭(279) 때문에 첫 탭 글을 「직접 고르기」로 줄인다 — 화면 읽기 이름은 늘 「회차 직접 고르기」다(보이는
 * 글이 이름 안에 든다). 첫 방문 안내가 떠 있으면 「장면으로 찾기」에 링을 두르고 말풍선을 띄운다(`RecallCoachmark`).
 */
export function EpisodeModeTabs({
  view,
  ids,
  formTabRef,
  onChange,
  coachmark,
  language,
}: EpisodeModeTabsProps) {
  const { t } = useTranslation()
  const tablistRef = useRef<HTMLDivElement>(null)
  const sceneTabRef = useRef<HTMLButtonElement>(null)
  const coachmarkTitleId = useId()
  const coachmarkHintId = useId()
  const isForm = view === 'form'

  function handleKeyDown(event: KeyboardEvent<HTMLButtonElement>) {
    const tabs = [formTabRef.current, sceneTabRef.current]
    const index = tabs.indexOf(event.currentTarget)
    if (index < 0) return
    const next =
      event.key === 'ArrowRight' || event.key === 'ArrowLeft'
        ? 1 - index
        : event.key === 'Home'
          ? 0
          : event.key === 'End'
            ? 1
            : null
    if (next === null) return
    event.preventDefault()
    tabs[next]?.focus()
  }

  return (
    <div className="px-8 pt-6 sm:pt-2 sm:pr-15.5">
      <div
        ref={tablistRef}
        role="tablist"
        aria-label={t('episodeDialog.title')}
        className="bg-body flex h-11 gap-1 rounded-full p-1"
      >
        <button
          ref={formTabRef}
          id={ids.form}
          type="button"
          role="tab"
          aria-selected={isForm}
          aria-controls={ids.tabpanel}
          aria-label={t('recall.tab.pick')}
          tabIndex={isForm ? 0 : -1}
          onClick={() => onChange('form')}
          onKeyDown={handleKeyDown}
          className={`${TAB} shrink-0 sm:flex-1 ${isForm ? TAB_SELECTED : TAB_IDLE}`}
        >
          <span className="sm:hidden">{t('recall.tab.pickShort')}</span>
          <span className="max-sm:hidden">{t('recall.tab.pick')}</span>
        </button>
        <button
          ref={sceneTabRef}
          id={ids.panel}
          type="button"
          role="tab"
          aria-selected={!isForm}
          aria-controls={ids.tabpanel}
          aria-describedby={
            coachmark.isShown
              ? `${coachmarkTitleId} ${coachmarkHintId}`
              : undefined
          }
          tabIndex={isForm ? -1 : 0}
          onClick={() => onChange('panel')}
          onKeyDown={handleKeyDown}
          className={`${TAB} flex-1 ${isForm ? TAB_IDLE : TAB_SELECTED}`}
        >
          <HistoryIcon
            className={`size-4 shrink-0 ${isForm ? '' : 'text-brand-violet-ink'}`}
          />
          {t('recall.tab.scene')}
          {coachmark.isShown && (
            <CoachmarkRing className="-inset-1 rounded-full" />
          )}
        </button>
      </div>
      {coachmark.isShown && (
        <RecallCoachmark
          key={language}
          anchorRef={sceneTabRef}
          tablistRef={tablistRef}
          titleId={coachmarkTitleId}
          hintId={coachmarkHintId}
          onDismiss={coachmark.onDismiss}
        />
      )}
    </div>
  )
}

/**
 * 되감기 시계 — lucide(ISC) `history`의 path 그대로, 선 2(24 그리드). Astryx 아이콘 레지스트리에 없어 자체 아이콘으로
 * 둔다(`design-system.md` §4). 선은 `currentColor`라 탭 글자색을 따른다.
 */
function HistoryIcon(props: SVGProps<SVGSVGElement>) {
  return (
    <svg
      aria-hidden
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth={2}
      strokeLinecap="round"
      strokeLinejoin="round"
      {...props}
    >
      <path d="M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8" />
      <path d="M3 3v5h5" />
      <path d="M12 7v5l4 2" />
    </svg>
  )
}
