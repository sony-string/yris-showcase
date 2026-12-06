import { useSuspenseQuery } from '@tanstack/react-query'
import {
  createFileRoute,
  ErrorComponent,
  notFound,
  useLocation,
  useRouter,
} from '@tanstack/react-router'
import { useEffect, useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { z } from 'zod'
import { displayEpisodesQueryOptions } from '@/api/episodes'
import { guideQueryOptions } from '@/api/guide'
import { AnonymousNoticeBanner } from '@/components/AnonymousNoticeBanner'
import { BlockToc } from '@/components/BlockToc'
import { ChatInputBar } from '@/components/chat/ChatInputBar'
import { ChatNudge } from '@/components/chat/ChatNudge'
import { ChatPanel } from '@/components/chat/ChatPanel'
import { EpisodePager } from '@/components/EpisodePager'
import { GuideHeader } from '@/components/GuideHeader'
import { GuideNotReady } from '@/components/GuideNotReady'
import { ProgressDeclareButton } from '@/components/ProgressDeclareButton'
import { TrendingRanking } from '@/components/trending/TrendingRanking'
import { BlockContainer } from '@/blocks/BlockContainer'
import { CurrentAnimeContext } from '@/blocks/current-anime'
import { BLOCK_RENDERERS, type BlockType } from '@/blocks/registry'
import { GuideReportModal } from '@/components/inquiry/GuideReportModal'
import { NoticeSnackbarBand } from '@/components/notice-snackbar/NoticeSnackbarBand'
import { SelectionReportChip } from '@/components/inquiry/SelectionReportChip'
import { track } from '@/lib/analytics'
import {
  isGuideEntryClearLoad,
  readGuideEntry,
  takeGuideEntry,
} from '@/lib/guide-entry'
import { currentLanguage, i18n } from '@/lib/i18n'
import { useChatNudge } from '@/hooks/use-chat-nudge'
import { useConsumedGuideEntry } from '@/hooks/use-consumed-guide-entry'
import { useDisplayEpisode } from '@/hooks/use-display-episode'
import { useGuideScrollLogin } from '@/hooks/use-guide-scroll-login'
import { useLanguage } from '@/hooks/use-language'
import { useNoticeSnackbarMode } from '@/hooks/use-notice-snackbar'
import { readingHistoryAdapter } from '@/lib/reading-history'
import { useAuthStore } from '@/stores/auth-store'
import { useChatPanelStore } from '@/stores/chat-panel-store'
import type { ReportIntent } from '@/components/inquiry/report-intent'
import type { GuideBlock } from '@/schemas/guide'
import { useDocumentHead } from '@/hooks/use-document-head'

/**
 * 경로 파라미터 검증 — 형식 위반 URL은 서버에 보내지 않고 존재하지 않는 페이지 취급(케이스 11).
 * parse에서 던지면 라우터가 매치 오류(errorComponent)로 다루므로, 판정은 beforeLoad에서
 * `notFound()`로 던져 루트 404 화면으로 보낸다.
 */
const positiveInt = z.coerce.number().int().positive()
const guideParams = z.object({
  animeId: positiveInt,
  season: positiveInt,
  episode: positiveInt,
})

/**
 * 가이드 본체 — 페이지는 조합만이다(frontend/conventions.md §4).
 *
 * loader가 `ensureQueryData`로 프리페치하고 페이지는 `useSuspenseQuery`로 읽는다(§6 표준 흐름).
 * 조회 실패(4xx·5xx·Zod)는 이 라우트의 errorComponent가 본문 영역에 그리고 공통 셸(__root)은
 * 생존한다(NFR-3 — 전송 실패의 격리 단위 = 페이지).
 *
 * 마우스 올림 미리 불러오기는 끈다(`preload: false`) — 열지 않은 회차를 조회로 세게 되고, 실제로
 * 눌렀을 때는 캐시가 받아 둔 응답을 써 요청이 없어 들어온 방법을 싣지 못한다. 대가로 링크를 누른 뒤
 * 응답을 기다린다.
 */
export const Route = createFileRoute('/anime/$animeId/guide/$season/$episode')({
  params: {
    parse: (raw) => ({
      animeId: Number(raw.animeId),
      season: Number(raw.season),
      episode: Number(raw.episode),
    }),
    stringify: (params) => ({
      animeId: String(params.animeId),
      season: String(params.season),
      episode: String(params.episode),
    }),
  },
  beforeLoad: ({ params }) => {
    if (!guideParams.safeParse(params).success) throw notFound()
  },
  // 링크의 미리 받기(라우터 `defaultPreload: 'intent'` — 마우스를 올리거나 손가락이 닿을 때)에서는
  // loader를 돌리지 않는다. 로그인 사용자의 가이드 조회는 서버가 최근 조회로 기록하므로
  // (SPEC-FDH-7-serving), 페이저의 다음 화를 스치기만 해도 들어가지 않은 회차가 다음 착지가 된다.
  preload: false,
  // 들어온 방법은 이 기록 항목에서 처음 돌 때만 싣는다 — 「다시 시도」로 loader가 다시 돌면 싣지 않는다.
  loader: async ({ context, params, location }) => {
    const entry = takeGuideEntry(location)
    const options = guideQueryOptions(
      currentLanguage(),
      params.animeId,
      params.season,
      params.episode,
      entry,
    )
    // 오류 화면이 들어온 방법을 지우는 교체 이동도 이 loader를 다시 돌린다 — 그때는 다시 묻지 않고 받아 둔
    // 오류를 그대로 낸다(오류 화면이 요청을 한 번 더 내지 않게).
    const cached = context.queryClient.getQueryState(options.queryKey)
    if (
      isGuideEntryClearLoad(location) &&
      cached?.status === 'error' &&
      cached.data === undefined
    ) {
      throw cached.error
    }
    // 들어온 방법이 있는 이동은 캐시가 낡았으면 다시 묻는다 — 보던 회차를 모달에서 다시 고른 경우처럼 화면이
    // 그대로 남아 마운트 재조회가 없을 때도 그 이동을 요청으로 남긴다. 기다리지는 않는다(낡은 응답을 먼저 그린다).
    // 회차 목록은 함께 받아 첫 화면부터 표시 번호로 적는다(SPEC-FDH-371-core-web). 모달과 다른 키라 모달은
    // 처음 열 때 연 곳을 실어 따로 묻는다. 실패는 삼키고 시즌 안 번호로 적는다 — 가이드를 막지 않는다.
    await Promise.all([
      context.queryClient.ensureQueryData({
        ...options,
        revalidateIfStale: entry !== undefined,
      }),
      context.queryClient.prefetchQuery(
        displayEpisodesQueryOptions(params.animeId, currentLanguage()),
      ),
    ])
  },
  errorComponent: GuideError,
  component: GuideRoute,
})

/**
 * 작품 id 컨텍스트는 페이지 전체에 건다 — 블록·챗봇 부품이 props 없이 이 작품의 표시 회차 번호를 읽는다
 * (SPEC-FDH-371-core-web).
 */
function GuideRoute() {
  const { animeId } = Route.useParams()
  return (
    <CurrentAnimeContext value={animeId}>
      <GuidePage />
    </CurrentAnimeContext>
  )
}

function GuidePage() {
  const { t } = useTranslation()
  const { animeId, season, episode } = Route.useParams()
  const language = useLanguage()
  // 캐시가 낡아 화면이 마운트하며 다시 물을 때도 들어온 방법을 싣는다. 값은 아래에서 곧 지워지므로 그 뒤의
  // 재조회(탭 복귀·언어 전환)에는 실리지 않는다.
  const guideEntry = useLocation({
    select: (location) => readGuideEntry(location.state),
  })
  const { data } = useSuspenseQuery(
    guideQueryOptions(language, animeId, season, episode, guideEntry),
  )
  const toDisplay = useDisplayEpisode(animeId)
  const isAnonymous = useAuthStore(
    (state) => state.isSessionResolved && state.accessToken === null,
  )
  const isChatOpen = useChatPanelStore((state) => state.openAnimeId === animeId)
  /** 신고 모달은 주소를 남기지 않는다 — 새로고침에 복원하지 않는 것이 계약이다. */
  const [report, setReport] = useState<{ prefill?: ReportIntent } | null>(null)
  // 선택 칩의 감시 범위 — 블록 본문만이다. 히어로·목차·페이저의 선택에는 칩이 뜨지 않는다.
  const blocksRef = useRef<HTMLDivElement>(null)

  // 랜딩 챗봇 데모의 끝 갈래로 넘어온 사람은 처음 연 가이드에서 챗봇 패널을 연다. 걸어 둔 열기는 처음
  // 렌더에서 이 작품 몫으로 읽어 둔다 — 개발 모드(StrictMode)가 effect를 다시 돌리면 그 사이 `ChatPanel`의
  // 정리가 닫으므로 다시 연다. 같은 화면에서 다른 작품으로 옮기면 열지 않는다.
  const [armedAnimeId] = useState(() =>
    useChatPanelStore.getState().isOpenOnNextGuide ? animeId : null,
  )
  const isArmedOpenTracked = useRef(false)
  useEffect(() => {
    if (armedAnimeId !== animeId) return
    useChatPanelStore.getState().openArmed(animeId)
    if (isArmedOpenTracked.current) return
    isArmedOpenTracked.current = true
    track('chat_open', {
      chat_type: 'guide',
      anime_id: animeId,
      open_method: 'landing_demo',
    })
  }, [armedAnimeId, animeId])
  // 비로그인 조회 성공 콜백 — 로컬 최근 조회 갱신(ARCH-FDH-28 §6 D-7의 FE측 배선 1줄).
  // 갱신 로직은 어댑터 소유이고 이 페이지는 성공 시점만 안다. 로그인은 서버 부수효과가 대신한다.
  useEffect(() => {
    if (isAnonymous)
      readingHistoryAdapter.recordRecentView(animeId, { season, episode })
  }, [isAnonymous, animeId, season, episode])
  // 비회원이 페이지의 35%까지 내려 읽으면 로그인 창을 한 번 띄운다. 닫으면 이 회차에서는 다시 뜨지
  // 않는다.
  const pageKey = `${animeId}-${season}-${episode}`
  useGuideScrollLogin(pageKey)
  useConsumedGuideEntry()
  // 가이드를 처음 읽는 사람에게 챗봇 입력바를 한 번 강조한다(SPEC-FDH-306).
  const nudge = useChatNudge({ animeId, pageKey, blocks: data.blocks })

  useTrackGuideView({
    animeId,
    season,
    episode,
    animeTitle: data.anime.title,
    isReady: data.blocks.length > 0,
  })
  // 검색 제목은 사람들이 치는 말(작품명·회차·가이드)로 만든다. 회차 제목은 쓰지 않는다(스포일러).
  // 준비 안 된 회차는 내용 없는 화면이라 검색에서 뺀다 — 게시되면 같은 주소가 본문을 낸다.
  // 회차 번호는 표시 번호다(주소는 시즌 안 번호 그대로).
  const shown = toDisplay({ season, episode })
  const episodeLabel =
    season > 1
      ? t('meta.guide.seasonEpisodeLabel', shown)
      : t('meta.guide.episodeLabel', shown)
  // 공유 시트 제목도 이 문구다 — 회차 제목이 없어 스포일러를 싣지 않는다.
  const pageTitle = t('meta.guide.title', {
    title: data.anime.title,
    label: episodeLabel,
  })
  useDocumentHead({
    title: pageTitle,
    description: t('meta.guide.description', {
      title: data.anime.title,
      label: episodeLabel,
    }),
    isIndexable: data.blocks.length > 0,
  })

  /**
   * 신고 진입 — 히어로 버튼과 본문 선택 칩이 함께 쓴다.
   *
   * 로그인 여부를 보지 않는다. 가이드는 공개 문서라 오류를 발견하는 것도 대개 로그인하지 않은
   * 독자이고, 그 자리에서 로그인을 요구하면 제보를 잃는다.
   */
  function handleReport(prefill?: ReportIntent) {
    setReport({ prefill })
  }

  // 챗봇 패널이 열려 있으면 목차는 본문 위에 그대로 선다 — 화면 폭과 상관없이 본문이 좁아진다.
  const isTocButtonAllowed = !isChatOpen && data.blocks.length > 0

  return (
    // STUB(FDH-7): 챗봇 패널이 열린 동안 `lg` 이상에서 패널 폭만큼 오른쪽을 비운다 — 2단 레이아웃은 가이드 셸 소유인데 아직 없어 여백 하나로 대신한다. · 회수조건: 가이드 셸이 2단 레이아웃을 내면 이 여백과 아래 두 마운트를 그 자리로 옮긴다.
    // 본문은 패널을 뺀 나머지 폭의 가운데에 최대 폭까지 선다 — 여백을 지는 바깥 틀과 가운데 정렬을 지는
    // 안쪽 틀을 나눈 이유다(한 틀에 둘을 같이 걸면 오른쪽 여백이 가운데 정렬을 덮는다).
    // 넓은 화면(`xl`)에서 챗봇 패널이 닫혀 있으면 메인·가이드 목록과 같은 창 오른쪽 끝 자리에 지금 많이 보는
    // 가이드가 선다(SPEC-FDH-401 §7) — 패널이 열리면 패널이 그 자리를 덮으므로 그리지 않는다. 목차는 본문 위에 서고, 넓은 화면에서는 스크롤을
    // 따라오는 버튼으로 접힌다(BlockToc).
    <div data-page="guide" className="lg:mr-(--chat-panel-width)">
      <div className="mx-auto flex w-full max-w-360 items-start gap-8">
        <div className="flex min-w-0 flex-1 flex-col gap-8">
          {/* 설문 공지(#237)는 히어로 위 띠로 선다 — 화면 아래는 챗봇 입력바·첫 강조 말풍선·상담 버튼 자리라 떠 있는
              카드를 두지 않는다(셸 카드는 이 화면에서 숨는다). 폭은 본문 폭이고, 공지가 없으면 띠도 간격도 없다. */}
          <div className="flex flex-col gap-4">
            <NoticeSnackbarBand className="rounded-(--radius-element)" />
            <GuideHeader
              animeId={animeId}
              anime={data.anime}
              episode={data.episode}
              shareTitle={pageTitle}
              onReport={() => handleReport()}
            />
          </div>
          {isAnonymous ? (
            <AnonymousNoticeBanner
              animeId={animeId}
              title={data.anime.title}
              coverAssetUrl={data.anime.coverAssetUrl}
              current={{ season, episode }}
            />
          ) : null}
          <div className="flex flex-col gap-8">
            <BlockToc
              blocks={data.blocks}
              isButtonAllowed={isTocButtonAllowed}
            />
            <div className="flex min-w-0 flex-col gap-8">
              {data.blocks.length === 0 ? (
                <GuideNotReady />
              ) : (
                <div ref={blocksRef}>
                  <BlockContainer
                    blocks={data.blocks}
                    episodeBadge={t('guide.header.episodeBasis', shown)}
                  />
                </div>
              )}
              {/* "준비 중"에도 노출 — 봤다는 선언은 게시본 유무와 무관(SPEC-FDH-7-progress §8).
          key로 회차 전환 시 안내가 자연 소멸한다(§8 — 선언은 회차 귀속). */}
              <ProgressDeclareButton
                key={`${season}-${episode}`}
                animeId={animeId}
                seasonNumber={season}
                episodeNumber={episode}
              />
              <EpisodePager
                animeId={animeId}
                anime={data.anime}
                episode={data.episode}
              />
            </div>
          </div>
          {/* 가이드 챗봇(FDH-12) — 하단 입력바가 진입점이고, 패널은 열릴 때만 그려진다. */}
          <ChatInputBar
            animeId={animeId}
            current={{ season, episode }}
            isHighlighted={nudge.prompt !== null}
          >
            {nudge.prompt === null ? null : (
              <ChatNudge
                animeId={animeId}
                prompt={nudge.prompt}
                onDismiss={nudge.dismiss}
              />
            )}
          </ChatInputBar>
        </div>
        {isChatOpen ? null : (
          <TrendingRanking
            variant="column"
            currentAnimeId={animeId}
            openFrom="trending_guide"
          />
        )}
      </div>
      <ChatPanel animeId={animeId} current={{ season, episode }} />

      {/* 모달이 열려 있는 동안에는 칩을 두지 않는다 — 모달 뒤에서 본문을 긁는 일은 없다. */}
      {report === null && (
        <SelectionReportChip
          containerRef={blocksRef}
          blockTypes={reportableBlockTypes(data.blocks)}
          onReport={(intent) => handleReport(intent)}
        />
      )}

      {report !== null && (
        <GuideReportModal
          anime={{ animeId, title: data.anime.title }}
          episode={{ seasonNumber: season, episodeNumber: episode }}
          blockTypes={reportableBlockTypes(data.blocks)}
          prefill={report.prefill}
          onClose={() => setReport(null)}
        />
      )}
    </div>
  )
}

/**
 * 신고 화면의 목차 선택지가 될 블록 — **이 페이지에 실제로 그려진 것**만이다.
 *
 * 서버는 블록 어휘 전량을 선택지로 내려 주지만, 사용자가 방금 본 화면에 없던 블록을 고를 일은
 * 없다. 그리는 렌더러가 있고 이름도 아는 타입만 남긴다 — 목차 탭은 이름만 보므로 두 목록이 늘
 * 같지는 않다. 렌더러가 아직 없는 타입은 목차에는 서지만 신고 선택지에는 오르지 않는다: 고를 수는
 * 있는데 그 자리를 화면에서 볼 수 없는 상태를 만들지 않는다.
 */
function reportableBlockTypes(blocks: GuideBlock[]): string[] {
  return blocks
    .filter(
      (block) =>
        BLOCK_RENDERERS[block.type as BlockType] !== undefined &&
        i18n.exists(`guide.block.${block.type}`),
    )
    .map((block) => block.type)
}

/**
 * 가이드 열람 — 회차 하나에 한 번 센다. 언어를 바꿔 같은 회차를 다시 받아도 세지 않는다(작품명은
 * 표시 언어로 실리므로 값이 바뀌어도 같은 열람이다). 블록이 하나도 없으면 「준비 중」 화면이다.
 */
function useTrackGuideView(view: {
  animeId: number
  season: number
  episode: number
  animeTitle: string
  isReady: boolean
}) {
  const trackedRef = useRef<string | null>(null)
  const { animeId, season, episode, animeTitle, isReady } = view
  useEffect(() => {
    const key = `${animeId}/${season}/${episode}`
    if (trackedRef.current === key) return
    trackedRef.current = key
    track('guide_view', {
      anime_id: animeId,
      anime_title: animeTitle,
      season,
      episode,
      guide_state: isReady ? 'ready' : 'not_ready',
    })
  }, [animeId, season, episode, animeTitle, isReady])
}

/** 본문만 오류로 바뀌고 셸은 생존한다 — 재시도는 라우터 invalidate(loader 재실행)다. */
function GuideError({ error }: { error: unknown }) {
  const { t } = useTranslation()
  useDocumentHead({ title: t('meta.error.title'), isIndexable: false })
  useConsumedGuideEntry()
  // 오류 화면에는 챗봇 입력바도 띠 자리(히어로)도 없다 — 설문 공지는 다른 화면처럼 왼쪽 아래 카드로 띄운다.
  useNoticeSnackbarMode({ mode: 'floating' })
  const router = useRouter()
  return (
    <section
      className="flex flex-col items-center gap-4 py-16"
      aria-live="polite"
    >
      <p className="text-primary font-heading text-xl">
        {t('error.boundary.title')}
      </p>
      <Button
        label={t('common.retry')}
        variant="secondary"
        onClick={() => {
          void router.invalidate()
        }}
      />
      <ErrorComponent error={error} />
    </section>
  )
}
