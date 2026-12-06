import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { Icon } from '@astryxdesign/core/Icon'
import { AnimeCover } from '@/components/AnimeCover'
import { GuideRequestButton } from '@/components/GuideRequestButton'
import { PreparingCover } from '@/components/PreparingCover'
import type { GuideRequests } from '@/hooks/use-guide-requests'
import { ArrowRightIcon } from '@/components/ArrowRightIcon'
import { BookOpenIcon } from '@/components/BookOpenIcon'
import { track } from '@/lib/analytics'
import { useOpenGuidePicker } from '@/hooks/use-open-guide-picker'
import type { CurationItem } from '@/schemas/curation-sections'

/**
 * 큐레이션 카드 — 큐레이션 영역이 쓰는 **유일한** 카드다(SPEC-FDH-26-curation §3 FE 레이아웃).
 * 커버가 카드 왼쪽 변을 여백 없이 채우고(포스터 비율 2:3) 오른쪽이 세로 스택이다. 섹션마다
 * 가로 캐러셀 한 줄에 놓이므로(`CurationArea`) 폭이 고정이다.
 *
 * 파생 카드도 판별자도 없다: 큐레이션은 전 섹션 단일 레이아웃이라 내릴 변량이 0이다. `AnimeCard`는
 * 이 슬라이스가 그리지 않는다.
 *
 * **nullable 3개는 degrade지 카드 소거가 아니다** — 값이 없는 필드만 빠지고 제목·커버·'가이드 보기'는
 * 그대로 남는다. 특히 추천 이유가 없으면 그 행을 **DOM에서 지운다**(빈 줄·예약 높이를 남기지 않는다).
 *
 * CTA가 `<Link>`가 아니라 버튼인 이유: 누르면 이동이 아니라 **회차 선택 모달**이 열린다
 * (FDH-100 소유 — ED-i가 배선을 이 카드까지 끌어왔다. 확정 회차의 정규형 navigate는 여기 몫).
 */

interface CurationCardProps {
  item: CurationItem
  /** 가이드 준비 중 카드의 요청 상태 — 영역 전체가 하나를 나눠 쓴다. */
  guideRequests: GuideRequests
  /** 섹션 줄에서 몇 번째 카드인가 — 1부터. 방문 분석만 쓴다. */
  position: number
}

export function CurationCard({
  item,
  guideRequests,
  position,
}: CurationCardProps) {
  const { t, i18n } = useTranslation()
  const openGuidePicker = useOpenGuidePicker()

  /**
   * '가이드 보기' = 회차 선택 모달(SPEC-FDH-27-entry E-f · FDH-100 ED-i). 초기 문맥은
   * 비로그인이면 로컬 최근 조회, 로그인이면 1화 하한이다 — 큐레이션 응답엔 판정값(recentView)이
   * 없고 로그인 중 로컬은 스테일이라 읽지 않는다(D-40). picker 미등록이면 착지 리다이렉트 폴백.
   */
  function handleViewGuide() {
    track('home_card_click', {
      card_type: 'curation',
      anime_id: item.animeId,
      position,
    })
    openGuidePicker({
      animeId: item.animeId,
      title: item.title,
      coverAssetUrl: item.coverAssetUrl,
      openFrom: 'home',
    })
  }

  // 장르 값 집합의 소유자는 어드민이라 코드가 늘어나는 것이 정상 운영이다 — 번들에 없는 코드를
  // 그대로 그리면 화면에 `genre.romance` 같은 i18n 키가 노출된다. 미지 코드는 배지를 생략한다.
  // STUB(FDH-26): 미지 장르 코드의 표시 규칙(생략 vs 코드 원문)이 PRD 미결 ·
  // 회수조건: 장르 값 집합·표시 문구가 PRD에 확정되면 그 결정대로 바꾼다.
  const genreKey = item.genreCode === null ? null : `genre.${item.genreCode}`
  const genreLabel =
    genreKey !== null && i18n.exists(genreKey) ? t(genreKey) : null

  return (
    // 폭 512는 추천 이유 상한(ko 50자 · en 100자 — 어드민이 막는다)이 2줄에 들어오는 값이다. 창이
    // 그보다 좁으면 페이지 좌우 여백(16 × 2)과 다음 카드가 걸쳐 보일 40px을 뺀 창 폭까지 줄어든다 —
    // 걸친 카드가 옆에 더 있다는 단서다(PRD-FDH-351 FR-3).
    <article className="border-border bg-surface flex w-128 max-w-[calc(100vw-4.5rem)] overflow-hidden rounded-md border">
      {/* 커버는 **슬롯 상자 안에** 넣는다. 상자가 크기를 쥐므로 커버가 없거나 불러오지 못해도 카드
          형태가 그대로 서고, 그 두 경우의 자리표시는 AnimeCover가 그린다. URL은 서버가 조립한
          절대값을 그대로 쓴다 — FE는 asset base를 붙이지 않는다(D-42).

          **카드 높이는 이 상자가 정한다** — 폭 144에 포스터 비율(2:3)이라 216이다. 제목과 추천
          이유가 각각 2줄에서 접히므로 내용은 선택 필드가 다 차도 213을 넘지 않는다 — 한 줄에 선
          카드의 높이가 전부 같고 그림이 잘리지 않는다.
          `sm` 미만은 폭 128(높이 192)이다 — 글 자리를 넓힌다. 이 폭에서는 선택 필드가 다 찬 2줄
          제목 카드만 내용이 포스터보다 길어(213), 상자가 그 높이까지 늘고 그림 좌우가 조금 잘린다.
          모서리는 카드의 `overflow-hidden`이 깎는다. */}
      {item.hasViewableGuide ? (
        <AnimeCover
          url={item.coverAssetUrl}
          animeTitle={item.title}
          className="aspect-2/3 w-32 shrink-0 sm:w-36"
          isLazy
        />
      ) : (
        <PreparingCover
          url={item.coverAssetUrl}
          animeTitle={item.title}
          className="aspect-2/3 w-32 shrink-0 sm:w-36"
          isLazy
        />
      )}

      {/* gap 6px는 스페이싱 스케일 밖 값이지만 의도된 값이다 — 4나 8로 스냅하면 선택 필드가 다 찬
          카드의 내용 높이가 달라진다. */}
      <div className="flex min-w-0 flex-1 flex-col gap-1.5 p-4">
        {genreLabel !== null && (
          <p className="text-secondary text-sm">{genreLabel}</p>
        )}

        {/* 제목은 2줄에서 말줄임한다 — 줄 수에 상한이 없으면 긴 제목 한 장이 카드 높이를 밀어 올린다.
            잘린 제목은 `title`로 전문을 읽는다. wrap-anywhere는 절단점 없는 긴 단어가 옆으로 넘치지
            않게 단어 안 절단을 연다(RecentGuideCard와 같은 이유). */}
        <h3
          className="text-primary line-clamp-2 text-lg font-medium wrap-anywhere"
          title={item.title}
        >
          {item.title}
        </h3>

        {/* `line-clamp` 2줄은 카드 높이의 전제다 — 상한 이내의 글은 기본 폭에서 2줄에 들어오고,
            좁은 창에서 넘치는 글만 여기서 접힌다. 문자 수를 재거나 잘라내는 것은 FE 몫이 아니다
            (원천 차단은 어드민의 길이 상한). */}
        {item.recommendationReason !== null && (
          <p className="text-primary line-clamp-2 min-h-10 text-base">
            {item.recommendationReason}
          </p>
        )}

        {item.totalEpisodes !== null && (
          <p className="text-secondary flex items-center gap-1 text-sm">
            <Icon icon={BookOpenIcon} size="sm" color="secondary" />
            {t('curation.card.totalEpisodes', { episodes: item.totalEpisodes })}
          </p>
        )}

        {/* 시안의 `magazine-link`는 **테두리 필**(투명 배경 · 완전 둥근 모서리)이라 Astryx
            `secondary`의 채워진 사각 버튼과 모양이 다르다. 컴포넌트를 갈아치우는 대신 스킨만
            덮는다 — 포커스 링·프레스 거동·접근 가능 이름은 Astryx 것을 그대로 쓴다.
            유틸리티가 `astryx-*` 레이어보다 뒤라 덮어쓰기가 성립한다(styles.css 레이어 순서).
            `hover:` 를 함께 지정하는 이유: 배경을 덮으면 Astryx의 hover 배경까지 같이 죽는다.
            `self-start`가 없으면 세로 스택의 stretch에 걸려 버튼이 카드 폭을 꽉 채운다.

            `mt-auto`는 **degrade 대응**이다. 선택 필드가 빈 카드는 내용이 짧아 CTA가 카드 중간에
            뜬다 — 남은 공간을 위쪽 여백으로 밀어 CTA를 바닥에 붙인다. 한 줄에 선 카드들은 높이가
            같아 CTA의 y가 맞는다. */}
        {/* 볼 수 있는 가이드가 없는 작품은 회차 선택을 열지 않는다 — 열면 고른 회차의 가이드가 없어
            가이드 화면이 오류로 끝난다. 그 자리에 작품 목록과 같은 가이드 요청 버튼을 둔다. */}
        {item.hasViewableGuide ? (
          <Button
            label={t('curation.card.viewGuide')}
            variant="secondary"
            size="sm"
            endContent={<Icon icon={ArrowRightIcon} size="sm" />}
            onClick={handleViewGuide}
            className="border-border bg-surface text-primary hover:bg-overlay-hover mt-auto self-start rounded-full border px-4 py-2 text-sm leading-[1.429]"
          />
        ) : (
          <div className="mt-auto self-start">
            <GuideRequestButton
              isRequested={guideRequests.requestedIds.has(item.animeId)}
              disabled={guideRequests.isLoading}
              isBusy={guideRequests.pendingIds.has(item.animeId)}
              onToggle={() =>
                guideRequests.submit(
                  item.animeId,
                  item.title,
                  guideRequests.requestedIds.has(item.animeId)
                    ? 'cancel'
                    : 'request',
                )
              }
            />
          </div>
        )}
      </div>
    </article>
  )
}
