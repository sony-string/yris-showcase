import { Suspense } from 'react'
import type { ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import {
  QueryErrorResetBoundary,
  useQueryClient,
  useSuspenseQuery,
} from '@tanstack/react-query'
import { curationSectionItemsQueryOptions } from '@/api/curation-sections'
import { CurationCard } from '@/components/CurationCard'
import { CurationCarousel } from '@/components/CurationCarousel'
import { Snackbar } from '@/components/Snackbar'
import { useGuideRequests } from '@/hooks/use-guide-requests'
import { useInView } from '@/hooks/use-in-view'
import type { GuideRequests } from '@/hooks/use-guide-requests'
import { useAuthStore } from '@/stores/auth-store'
import { ErrorBoundary } from '@/components/ErrorBoundary'
import { InlineFailure } from '@/components/InlineFailure'
import { ANIME_GUIDE_ANCHOR_ID } from '@/lib/anchors'
import type { Language } from '@/lib/i18n'
import type { GuideSection } from '@/schemas/main-page'

/**
 * 메인 큐레이션 영역 (SPEC-FDH-26-curation §7 태스크 11). Figma `Section / …`(node `542:5792`) 정합.
 *
 * **정렬 코드가 없는 것이 계약이다** — 섹션도 항목도 서버가 정렬해 내리고 응답 배열 순서가 곧 렌더
 * 순서다. `displayOrder`는 렌더 분기에 쓰이지 않는다(0-base·1-base·gap 어느 형태든 결과가 같아야 한다).
 *
 * **격리 단위는 섹션**이다 — 섹션마다 자기 items를 발사하고 자기 경계를 갖는다. 한 섹션이 5xx여도
 * 나머지 섹션·이어보기·셸은 살아 있고 그 섹션만 재시도한다.
 *
 * **카드는 화면 가까이 온 섹션만 부른다.** 앞의 {@link EAGER_SECTION_COUNT}개는 바로 부르고, 나머지는
 * 섹션 자리가 화면 위아래 {@link LOOKAHEAD_MARGIN} 안에 들어올 때 한 번 부른다. 이미 받아 둔 섹션(가이드에서
 * 뒤로 돌아온 경우 등)은 바로 그린다. 섹션이 늘어도 요청 수가 섹션 수가 아니라 방문자가 내려 본 만큼만
 * 는다(메인 방문자 절반 가까이가 네 번째 섹션 앞에서 멈춘다).
 */

/**
 * 처음부터 카드를 부르는 섹션 수 — 첫 화면에는 휴대폰·PC 모두 섹션 하나가 온전히 보이고 둘째가 조금
 * 걸친다. 거기에 바로 아래 하나를 더해, 스크롤을 시작하자마자 빈 자리가 보이지 않게 한다.
 */
const EAGER_SECTION_COUNT = 3

/**
 * 섹션 자리가 화면 위아래 이만큼 안에 들어오면 카드를 부른다 — 섹션 하나 높이(휴대폰 약 310px·PC 약
 * 340px)보다 조금 넉넉히. 위쪽도 넓히는 것은 스크롤이 아래에서 복원된 뒤 위로 올라갈 때를 위해서다.
 */
const LOOKAHEAD_MARGIN = '400px 0px 400px 0px'

interface CurationAreaProps {
  sections: GuideSection[]
  lang: Language
}

export function CurationArea({ sections, lang }: CurationAreaProps) {
  const { t } = useTranslation()
  // 가이드 준비 중 카드의 요청 상태는 영역 전체가 하나를 나눠 쓴다 — 섹션마다 따로 두면 같은 조회가
  // 섹션 수만큼 나가고 실패 알림도 여러 개가 겹친다.
  const isMember = useAuthStore(
    (state) => state.isSessionResolved && state.accessToken !== null,
  )
  const guideRequests = useGuideRequests(isMember ? 'member' : 'anon')

  return (
    // 앵커 id는 셸이 export한 상수를 쓴다 — 리터럴을 두 벌 두면 네비와 타깃이 조용히 어긋난다.
    // 게시 섹션이 0개여도 이 영역 자체는 남긴다: 없애면 셸 네비 '애니 가이드'가 가리킬 타깃이 사라진다.
    <section
      id={ANIME_GUIDE_ANCHOR_ID}
      aria-label={t('curation.regionLabel')}
      className="flex flex-col gap-12"
    >
      {sections
        // itemCount 0은 안내 없이 생략한다. 화면에서 숨기기만 하고 요청은 내보내면 1+N의 N이
        // 헛되이 늘고, 서버는 어차피 빈 배열을 준다.
        .filter((section) => section.itemCount > 0)
        .map((section, index) => (
          <CurationSection
            key={section.slug}
            section={section}
            lang={lang}
            guideRequests={guideRequests}
            isEager={index < EAGER_SECTION_COUNT}
          />
        ))}
      <Snackbar
        message={guideRequests.snackbar}
        onDismiss={guideRequests.dismissSnackbar}
      />
    </section>
  )
}

function CurationSection({
  section,
  lang,
  guideRequests,
  isEager,
}: {
  section: GuideSection
  lang: Language
  guideRequests: GuideRequests
  /** 처음부터 카드를 부르는가 — 아니면 화면 가까이 올 때까지 자리만 잡아 둔다. */
  isEager: boolean
}) {
  const { t } = useTranslation()
  const queryClient = useQueryClient()
  // 한 번 가까이 오면 다시 멀어져도 부른 카드를 그대로 둔다.
  const { ref, isInView } = useInView<HTMLDivElement>({
    once: true,
    rootMargin: LOOKAHEAD_MARGIN,
  })
  // 이미 받아 둔 카드가 있으면 기다리지 않는다 — 뒤로 돌아와 홈이 다시 그려지거나 섹션 순서가 바뀌어
  // 바로 부르는 범위 밖으로 밀린 섹션이 자리표시로 되돌아가지 않게.
  const isCached =
    queryClient.getQueryData(
      curationSectionItemsQueryOptions(lang, section.slug).queryKey,
    ) !== undefined

  if (!isEager && !isCached && !isInView) {
    return (
      <div ref={ref}>
        <SectionShell section={section}>
          <CardsPlaceholder />
        </SectionShell>
      </div>
    )
  }

  return (
    <QueryErrorResetBoundary>
      {({ reset }) => (
        <ErrorBoundary
          onReset={reset}
          fallback={(retry) => (
            <SectionShell section={section}>
              <InlineFailure
                message={t('curation.section.error.message')}
                retryLabel={t('curation.section.error.retry')}
                onRetry={retry}
              />
            </SectionShell>
          )}
        >
          {/* 카드가 오기 전에는 헤더와 카드 한 줄 높이의 빈 자리를 세운다 — 헤더까지 늦추면 도착
              시점에 섹션이 통째로 끼어들고, 높이를 비워 두면 카드가 도착할 때 아래 섹션들이 밀린다. */}
          <Suspense
            fallback={
              <SectionShell section={section}>
                <CardsPlaceholder />
              </SectionShell>
            }
          >
            <SectionCards
              section={section}
              lang={lang}
              guideRequests={guideRequests}
            />
          </Suspense>
        </ErrorBoundary>
      )}
    </QueryErrorResetBoundary>
  )
}

/**
 * 섹션 카드 목록.
 *
 * 성공했는데 카드가 0장이면 **섹션을 통째로 생략**한다. 그래서 헤더를 이 안쪽에서 그린다 — 바깥에
 * 두면 카드 없는 헤더만 덩그러니 남는다. 대신 실패·로딩 경로에서도 같은 헤더가 나오도록
 * {@link SectionShell}을 세 자리(성공·로딩·실패)가 공유한다.
 */
function SectionCards({
  section,
  lang,
  guideRequests,
}: {
  section: GuideSection
  lang: Language
  guideRequests: GuideRequests
}) {
  const { t } = useTranslation()
  const { data } = useSuspenseQuery(
    curationSectionItemsQueryOptions(lang, section.slug),
  )

  if (data.items.length === 0) {
    return null
  }

  return (
    <SectionShell section={section}>
      {/* 한 섹션 = 가로 한 줄. 카드가 몇 장이든 섹션 높이가 같고, 넘치는 카드는 옆으로 넘긴다
          (이전·다음 버튼 · 스와이프 · Shift+휠 — Astryx `Carousel`). 넘친 쪽 가장자리는 흐린다. */}
      <CurationCarousel
        aria-label={t('curation.section.carouselLabel', {
          title: section.title,
        })}
      >
        {data.items.map((item, index) => (
          <CurationCard
            key={item.animeId}
            item={item}
            guideRequests={guideRequests}
            position={index + 1}
          />
        ))}
      </CurationCarousel>
    </SectionShell>
  )
}

/**
 * 카드가 오기 전 자리 — 카드 한 줄 높이를 미리 잡는다. 화면 가까이 와서야 카드를 부르므로, 높이를 잡아
 * 두지 않으면 스크롤하는 중에 아래 내용이 밀린다. 높이는 카드와 같은 상자(테두리 + 포스터 칸)로 낸다 —
 * 숫자로 적으면 카드 테두리·포스터 폭이 바뀔 때 어긋난다.
 */
function CardsPlaceholder() {
  return (
    <div aria-hidden="true" className="w-fit border border-transparent">
      <div className="aspect-2/3 w-32 sm:w-36" />
    </div>
  )
}

/**
 * 섹션 골격 — 헤더 + 본문 슬롯.
 *
 * 부제가 없으면 **부제 노드를 렌더하지 않는다**. 빈 노드를 남기고 텍스트만 비우면 head-copy의 gap이
 * 그대로 남아 헤더 높이가 어긋난다(Figma 실측 h60 → h36) — 높이는 노드 유무로만 결정된다.
 *
 * 헤더 '더보기' 버튼은 1차 미렌더다(착지 URL 정본 부재).
 */
function SectionShell({
  section,
  children,
}: {
  section: GuideSection
  children?: ReactNode
}) {
  const headingId = `curation-section-${section.slug}`

  return (
    <section aria-labelledby={headingId} className="flex flex-col gap-4">
      {/* `<header>`가 아니라 `<div>`다 — 섹션 안에 두어도 접근성 트리 계산기에 따라 banner
          랜드마크로 잡혀, 셸의 진짜 banner와 구별되지 않는다. */}
      <div className="flex items-center justify-between">
        <div className="flex flex-col gap-1">
          {section.sectionSubtitle !== null && (
            <p className="text-secondary text-sm tracking-[0.18px]">
              {section.sectionSubtitle}
            </p>
          )}
          <h2 id={headingId} className="text-primary text-3xl">
            {section.title}
          </h2>
        </div>
      </div>
      {children}
    </section>
  )
}
