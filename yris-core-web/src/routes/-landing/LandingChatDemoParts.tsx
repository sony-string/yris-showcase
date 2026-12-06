import { useNavigate } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { AnimeCover } from '@/components/AnimeCover'
import { CurationCarousel } from '@/components/CurationCarousel'
import { ChatTurnItem } from '@/components/chat/ChatTurnItem'
import {
  DotsIcon,
  LockIcon,
  SearchIcon,
  SparkleIcon,
} from '@/components/chat/ChatIcons'
import { useLanguage } from '@/hooks/use-language'
import { track } from '@/lib/analytics'
import { useChatPanelStore } from '@/stores/chat-panel-store'
import { DEMO_BASIS, useLandingDemo, type LandingDemo } from './landing-demo'
import { demoChoices } from './pick-landing-demo'
import { useLandingPosters } from './use-landing-posters'
import type { ChatDemo } from './use-chat-demo'

/** 작품 검색 — 가이드 목록 검색 칸에 초점을 주고, 거기서 연 첫 가이드에서 챗봇 패널이 열리게 걸어 둔다. */
function useFindAnime() {
  const navigate = useNavigate()
  return () => {
    useChatPanelStore.getState().armOpenOnNextGuide()
    void navigate({ to: '/anime', state: { focusSearch: true } })
  }
}

/** 저장 답은 끊기거나 못 보내는 일이 없어 「다시 질문」 · 「다시 보내기」를 쓰지 않는다. */
function ignore() {}

const ACTION =
  'flex min-h-12 w-full items-center gap-2 rounded-md px-4 py-3 text-left text-base font-bold transition duration-(--duration-fast) focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-brand-violet-ink motion-reduce:transition-none'
const ACTION_COLOR = {
  primary: 'bg-brand-violet-ink text-on-accent hover:opacity-90',
  outline:
    'border border-brand-violet-ink text-brand-violet-ink hover:bg-brand-violet/10',
  ghost: 'border border-border text-primary font-medium hover:bg-muted',
} as const

function ActionButton({
  label,
  tone,
  hasArrow = false,
  onClick,
}: {
  label: string
  tone: keyof typeof ACTION_COLOR
  hasArrow?: boolean
  onClick: () => void
}) {
  return (
    <button
      type="button"
      onClick={onClick}
      className={`${ACTION} ${ACTION_COLOR[tone]}`}
    >
      <span className="min-w-0 flex-1 break-keep">{label}</span>
      {hasArrow && <span aria-hidden>→</span>}
    </button>
  )
}

/** 머리 — 제목 · 기준 배지(기준을 정한 뒤) · 고른 작품의 포스터와 이름. */
export function DemoPanelHeader({
  work,
  hasBasis,
}: {
  work: LandingDemo | null
  hasBasis: boolean
}) {
  const { t } = useTranslation()
  const language = useLanguage()
  const posters = useLandingPosters()
  const anime = work === null ? undefined : posters.byId(work.animeId)
  const animeTitle = anime?.title ?? work?.title[language] ?? ''

  return (
    <div className="border-border bg-surface flex h-17 shrink-0 items-center gap-3 border-b px-5">
      <SparkleIcon className="text-primary size-5 shrink-0" />
      <div className="flex min-w-0 flex-1 items-center gap-2">
        <p className="text-primary text-lg leading-6 font-medium whitespace-nowrap">
          {t('chat.title')}
        </p>
        {hasBasis && (
          <span className="bg-body text-secondary rounded-full px-2 py-1 text-sm leading-5 font-medium whitespace-nowrap">
            {t('chat.header.basisBadge', DEMO_BASIS)}
          </span>
        )}
      </div>
      {work !== null && (
        <div className="flex min-w-0 shrink items-center gap-2">
          {anime?.coverAssetUrl ? (
            <AnimeCover
              url={anime.coverAssetUrl}
              animeTitle={animeTitle}
              isDecorative
              className="h-8.25 w-5.5 shrink-0 rounded-[3px]"
            />
          ) : null}
          <span className="text-secondary truncate text-sm leading-5 font-medium">
            {animeTitle}
          </span>
        </div>
      )}
    </div>
  )
}

/** 대화 — 챗봇 말(왼쪽 말풍선) · 내 말(오른쪽 말풍선) · 저장 문답 턴(근거 칩은 그 작품 가이드의 블록으로) · 1화 뒤 막힘 안내. */
export function DemoEntries({ demo }: { demo: ChatDemo }) {
  const { t } = useTranslation()

  return demo.entries.map((entry) => {
    if (entry.kind === 'me') {
      return (
        <div key={entry.key} className="flex w-full justify-end">
          <p className="bg-body text-primary max-w-4/5 rounded-lg px-3.5 py-2.5 text-base leading-5 font-medium break-words">
            {entry.text}
          </p>
        </div>
      )
    }
    if (entry.kind === 'bot') {
      // 챗봇이 건네는 말은 왼쪽 말풍선(왼쪽 위 모서리만 덜 둥근) — 쓰는 중이면 그 안에 점 셋.
      return (
        <div key={entry.key} className="flex w-full justify-start">
          <p className="bg-body text-primary max-w-4/5 rounded-lg rounded-tl-sm px-3.5 py-2.5 text-base leading-5 font-medium break-keep">
            {entry.text === '' ? (
              <DotsIcon className="text-primary block h-3.5 w-7.5" />
            ) : (
              entry.text
            )}
          </p>
        </div>
      )
    }
    if (entry.kind === 'guard') {
      return (
        <p
          key={entry.key}
          className="bg-brand-violet/10 text-brand-violet-ink flex gap-2.5 rounded-md px-3.5 py-3 text-sm leading-5 font-bold break-keep"
        >
          <LockIcon className="mt-0.5 size-3.5 shrink-0" />
          {t('landing.guide.chat.flow.guard', { n: DEMO_BASIS.episode })}
        </p>
      )
    }
    return (
      <ChatTurnItem
        key={entry.key}
        turn={entry.turn}
        current={DEMO_BASIS}
        isLocked
        evidenceLink={
          demo.work === null
            ? undefined
            : {
                animeId: demo.work.animeId,
                onClick: () =>
                  track('landing_cta_click', { cta_id: 'chat_evidence' }),
              }
        }
        onAskAgain={ignore}
        onResend={ignore}
      />
    )
  })
}

/**
 * 작품 고르기 — 메인 큐레이션과 같은 캐러셀(가장자리 흐림 · 꺾쇠)에 포스터 카드 넷과 맨 끝 「다른 작품도
 * 찾아보기」. 카드는 가이드 목록 작품 카드에서 포스터와 그 위 제목만 남긴 모양이다.
 */
export function DemoWorkCarousel({
  onPick,
}: {
  onPick: (work: LandingDemo) => void
}) {
  const { t } = useTranslation()
  const language = useLanguage()
  const picked = useLandingDemo()
  const posters = useLandingPosters()
  const findAnime = useFindAnime()
  const card =
    'relative aspect-2/3 w-24 shrink-0 overflow-hidden rounded-md sm:w-36 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-brand-violet-ink'

  return (
    <CurationCarousel aria-label={t('landing.guide.chat.flow.carouselLabel')}>
      {demoChoices(picked).map((work, index) => {
        const anime = posters.byId(work.animeId)
        const title = anime?.title ?? work.title[language]
        return (
          // 위 여백 — 튀어 오르는 카드가 캐러셀 스크롤 영역 위에서 잘리지 않게(튀는 높이 12px).
          <div key={work.slug} className="shrink-0 pt-3">
            <button
              type="button"
              onClick={() => {
                track('landing_cta_click', { cta_id: `chat_pick_${work.slug}` })
                onPick(work)
              }}
              // 첫 카드는 회차 띠의 「N화도 봤어요?」 칸처럼 통통 튀어 누를 곳임을 보인다.
              className={`${card} bg-muted shadow-sm ${index === 0 ? 'motion-safe:animate-landing-hop' : ''}`}
            >
              <AnimeCover
                url={anime?.coverAssetUrl ?? null}
                animeTitle={title}
                isDecorative
                className="absolute inset-0 size-full"
              />
              <span
                aria-hidden
                className="from-cover-veil/85 via-cover-veil/35 absolute inset-0 bg-linear-to-t via-35% to-transparent to-60%"
              />
              <span className="text-on-cover-under-text absolute inset-x-0 bottom-0 line-clamp-2 p-2.5 text-left text-sm font-semibold break-keep sm:p-3 sm:text-base">
                {title}
              </span>
            </button>
          </div>
        )
      })}
      <div className="shrink-0 pt-3">
        <button
          type="button"
          onClick={() => {
            track('landing_cta_click', { cta_id: 'chat_pick_more' })
            findAnime()
          }}
          className={`${card} border-border-strong bg-body text-primary hover:text-brand-violet-ink flex flex-col items-center justify-center gap-2 border border-dashed p-2 text-center`}
        >
          <span className="bg-surface grid size-10 place-items-center rounded-full shadow-sm">
            <SearchIcon className="size-4" />
          </span>
          <span className="text-sm font-bold break-keep">
            {t('landing.guide.chat.flow.more')}
          </span>
        </button>
      </div>
    </CurationCarousel>
  )
}

/** 아래 칸 — 단계마다 누를 단추 1~3개. */
export function DemoActions({ demo }: { demo: ChatDemo }) {
  const { t } = useTranslation()
  const language = useLanguage()
  const navigate = useNavigate()
  const findAnime = useFindAnime()
  const { work } = demo
  const n = DEMO_BASIS.episode
  if (work === null) return null
  const question = (key: 'who' | 'spoiler') =>
    work.questions.find((item) => item.key === key)?.question[language] ?? ''
  const label = (text: string) => (
    <p className="text-secondary px-0.5 text-sm font-medium">{text}</p>
  )

  if (demo.step === 'confirm') {
    return (
      <>
        <ActionButton
          tone="primary"
          label={t('landing.guide.chat.flow.yes', { n })}
          onClick={() => demo.confirm(true)}
        />
        <ActionButton
          tone="ghost"
          label={t('landing.guide.chat.flow.notYet')}
          onClick={() => demo.confirm(false)}
        />
      </>
    )
  }
  if (demo.step === 'question') {
    return (
      <>
        {label(t('landing.guide.chat.flow.askLabel'))}
        <ActionButton
          tone="primary"
          hasArrow
          label={question('who')}
          onClick={() => demo.ask('who')}
        />
        {demo.isNotYet && (
          <ActionButton
            tone="ghost"
            label={t('landing.guide.chat.flow.pickAnother')}
            onClick={demo.restart}
          />
        )}
      </>
    )
  }
  if (demo.step === 'spoiler') {
    return (
      <>
        {label(t('landing.guide.chat.flow.spoilerLabel', { n }))}
        <ActionButton
          tone="primary"
          hasArrow
          label={question('spoiler')}
          onClick={() => demo.ask('spoiler')}
        />
      </>
    )
  }
  return (
    <>
      <ActionButton
        tone="primary"
        hasArrow
        label={t('landing.guide.chat.flow.moreEpisodes', {
          short: work.shortTitle[language],
        })}
        onClick={() => {
          track('landing_cta_click', { cta_id: 'chat_more_episodes' })
          useChatPanelStore.getState().armOpenOnNextGuide()
          void navigate({
            to: '/anime/$animeId/guide',
            params: { animeId: String(work.animeId) },
          })
        }}
      />
      <ActionButton
        tone="outline"
        hasArrow
        label={t('landing.guide.chat.flow.findAnime')}
        onClick={() => {
          track('landing_cta_click', { cta_id: 'chat_find_anime' })
          findAnime()
        }}
      />
      <button
        type="button"
        onClick={demo.restart}
        className="text-secondary hover:text-primary self-center px-2 py-1 text-sm underline underline-offset-4"
      >
        {t('landing.guide.chat.flow.restart')}
      </button>
    </>
  )
}
