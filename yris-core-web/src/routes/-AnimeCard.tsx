import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import { AnimeCover } from '@/components/AnimeCover'
import { ArrowRightIcon } from '@/components/ArrowRightIcon'
import { CheckIcon, PlusIcon } from '@/components/GuideRequestButton'
import type { AnimeCard as AnimeCardData } from '@/schemas/anime'

/**
 * 포스터를 눌렀을 때 일어나는 일 — 볼 수 있는 가이드가 있으면 회차 선택(E-f), 없다고 확정된 작품이면
 * 가이드 요청 토글이다. 둘 다 클릭 시점 판정이 필요한 동작이라 `<Link>`가 아니라 버튼이다.
 */
export type AnimeCardAction =
  | {
      kind: 'viewGuide'
      /** auth 보류(SPEC-FDH-27-entry E-d) — 누를 수 없다. */
      disabled: boolean
      onClick: () => void
    }
  | {
      kind: 'requestGuide'
      isRequested: boolean
      /** 로그인 판정·요청 상태를 아직 모른다 — 누를 수 없다. */
      disabled: boolean
      /** 이 작품 요청이 오가는 중 — 초점을 잃지 않게 `disabled` 대신 누름만 막는다. */
      isBusy: boolean
      onToggle: () => void
    }

interface AnimeCardProps {
  anime: AnimeCardData
  action: AnimeCardAction
}

type ListBadge = NonNullable<AnimeCardData['listBadge']>

/** 목록 강조 탭의 문구와 색 — 구분은 글자가 하고 색은 거든다. 두 언어 모두 영문 대문자다. */
const LIST_BADGE_TAB = {
  new: {
    labelKey: 'anime.card.listBadge.new',
    colors: 'bg-list-badge-new text-on-list-badge-new',
  },
  update: {
    labelKey: 'anime.card.listBadge.update',
    colors: 'bg-list-badge-update text-on-list-badge-update',
  },
} as const satisfies Record<ListBadge, { labelKey: string; colors: string }>

/**
 * 작품 카드 — 사용처가 이 라우트뿐이라 인접에 둔다(conventions.md §2). `CurationCard`와 다른
 * 카드다: 검색 문맥(매칭 여부·축)을 받지 않고(ARCH LD-9), 추천 이유가 없으며, 세로 그리드용이다.
 *
 * **포스터가 곧 버튼이다.** 제목·장르·화수는 포스터 아래쪽 그라데이션 위에 얹고, 버튼은 카드 전체를
 * 덮는 투명 층이다. 제목을 버튼 안에 넣지 않는 이유: 버튼 안에는 제목 요소(h3)를 둘 수 없어 목록의
 * 제목 탐색이 사라진다. 버튼 이름은 동작 문구(「가이드 보기」·「가이드 요청」)이고 제목은 설명으로 잇는다.
 *
 * 높이는 폭에서 파생(포스터 비율 2:3)한다 — entry가 `recentView`를 가산해 응답이 2회 와도(ARCH LD-7)
 * 카드 크기가 내용과 무관해 CLS가 없다.
 */
export function AnimeCard({ anime, action }: AnimeCardProps) {
  const { t, i18n } = useTranslation()
  const titleId = useId()
  const labelId = useId()
  const badgeId = useId()

  // 미지 장르 코드는 배지를 생략한다 — CurationCard와 같은 규칙(STUB(FDH-26) 표시 규칙 미결).
  const genreKey = anime.genreCode === null ? null : `genre.${anime.genreCode}`
  const genreLabel =
    genreKey !== null && i18n.exists(genreKey) ? t(genreKey) : null
  // 누를 수 없는 동안은 hover 효과도 걸지 않는다 — `group`을 빼면 아래 group-hover가 전부 꺼진다.
  const hoverEffect = action.disabled
    ? ''
    : 'group hover:shadow-lg motion-safe:hover:-translate-y-1'
  // 서버가 준비 중 작품의 강조를 이미 비워 보내지만, 어긋난 응답이 와도 진입이 막힌 카드에는
  // 탭을 달지 않는다.
  const listBadge =
    anime.hasViewableGuide === false ? null : (anime.listBadge ?? null)
  // 탭 글자는 버튼 설명의 제목 앞에 잇는다(「UPDATE 단다단」). 이름에 붙이면 「UPDATE 가이드 보기」가
  // 되어 가이드를 갱신하는 동작으로 들리므로, 이름은 동작 문구 그대로 둔다.
  const describedBy = listBadge === null ? titleId : `${badgeId} ${titleId}`

  function handleClick() {
    if (action.kind === 'viewGuide') {
      action.onClick()
      return
    }
    if (action.isBusy) return
    action.onToggle()
  }

  return (
    <article
      className={`bg-muted has-[:focus-visible]:outline-accent relative aspect-2/3 overflow-hidden rounded-md shadow-sm transition duration-200 has-[:focus-visible]:outline-2 has-[:focus-visible]:outline-offset-2 motion-reduce:transition-none ${hoverEffect}`}
    >
      {/* 커버가 없거나 불러오지 못해도 슬롯 상자가 크기를 쥐어 카드 형태가 그대로다 — 그 두 경우의
          자리표시는 AnimeCover가 그린다(SPEC-FDH-27-list #56·#57). 확대는 감싼 상자에 건다 — 카드의
          `overflow-hidden`이 넘친 가장자리를 깎는다. 요청 카드는 정가운데에 「+」가 서므로 자리표시를
          위쪽으로 올리고 그림 틀 아이콘은 뺀다 — 문구만으로 두 경우가 갈리고, 아이콘까지 두면 「+」와 겹친다. */}
      <div
        className={`absolute inset-0 transition-transform duration-300 motion-safe:group-hover:scale-105 ${action.kind === 'requestGuide' ? '[&_p]:justify-start [&_p]:pt-10 [&_p_svg]:hidden' : ''}`}
      >
        <AnimeCover
          url={anime.coverAssetUrl}
          animeTitle={anime.title}
          className="size-full"
        />
      </div>
      {action.kind === 'requestGuide' && (
        <div
          aria-hidden
          className="bg-cover-veil/55 group-hover:bg-cover-veil/40 absolute inset-0 transition-colors duration-200"
        />
      )}
      {/* 아래쪽만 어둡게 눌러 흰 글씨를 얹는다 — 위쪽 그림은 그대로 보인다. 덮개 색은 모드와 무관한 고정값이다. */}
      <div
        aria-hidden
        className="from-cover-veil/85 via-cover-veil/35 absolute inset-0 bg-linear-to-t via-35% to-transparent to-60%"
      />
      {listBadge !== null && <ListBadgeTab id={badgeId} badge={listBadge} />}

      {action.kind === 'requestGuide' && (
        <>
          <span className="bg-cover-under-text text-on-cover-under-text absolute top-2 right-2 rounded-full px-2 py-1 text-[11px] leading-none font-bold">
            {t('anime.card.preparingBadge')}
          </span>
          <RequestMark labelId={labelId} isRequested={action.isRequested} />
        </>
      )}

      <div className="pointer-events-none absolute inset-x-0 bottom-0 flex flex-col gap-1 p-3">
        <h3
          id={titleId}
          className="text-on-cover-under-text line-clamp-2 text-base font-semibold"
          title={anime.title}
        >
          {anime.title}
        </h3>
        {/* 선택 필드 결측은 해당 필드만 생략 — 카드는 정상 렌더(degrade). */}
        {(genreLabel !== null || anime.totalEpisodes !== null) && (
          <p className="text-on-cover-under-text/75 flex gap-2 text-sm">
            {genreLabel !== null && <span>{genreLabel}</span>}
            {anime.totalEpisodes !== null && (
              <span>
                {t('anime.card.totalEpisodes', {
                  episodes: anime.totalEpisodes,
                })}
              </span>
            )}
          </p>
        )}
        {action.kind === 'viewGuide' && <ViewGuideCue labelId={labelId} />}
      </div>

      <button
        type="button"
        aria-labelledby={labelId}
        aria-describedby={describedBy}
        aria-pressed={
          action.kind === 'requestGuide' ? action.isRequested : undefined
        }
        aria-disabled={
          (action.kind === 'requestGuide' && action.isBusy) || undefined
        }
        disabled={action.disabled}
        onClick={handleClick}
        className="absolute inset-0 cursor-pointer outline-none disabled:cursor-default aria-disabled:cursor-progress"
      />
    </article>
  )
}

/**
 * 목록 강조 탭 — 포스터 윗변 왼쪽에 매달린 색 탭이다(위 모서리는 각지고 아래만 둥글다). 커버를 키우는
 * 층 밖에 있어 마우스를 올려도 포스터만 커지고 탭은 그대로다. 색은 포스터 위라 모드와 무관한 고정값이다.
 */
function ListBadgeTab({ id, badge }: { id: string; badge: ListBadge }) {
  const { t } = useTranslation()
  const { labelKey, colors } = LIST_BADGE_TAB[badge]

  return (
    <span
      id={id}
      className={`shadow-list-badge pointer-events-none absolute top-0 left-3 rounded-b-[6px] px-2 py-1.25 text-xs leading-none font-bold tracking-[0.08em] ${colors}`}
    >
      {t(labelKey)}
    </span>
  )
}

/**
 * 「가이드 보기 →」 알약 — 평소에는 접혀 있다가 마우스를 올리거나 키보드 초점이 오면 펼쳐져 포스터가
 * 버튼임을 알린다. 마우스가 없는 기기(hover: none)는 올릴 수 없으니 늘 펼쳐 둔다. 접힌 동안에도 문구는
 * DOM에 있다 — 버튼 이름이 이 문구다.
 */
function ViewGuideCue({ labelId }: { labelId: string }) {
  const { t } = useTranslation()

  return (
    <span className="grid grid-rows-[0fr] opacity-0 transition-[grid-template-rows,opacity] duration-200 group-hover:grid-rows-[1fr] group-hover:opacity-100 group-has-[:focus-visible]:grid-rows-[1fr] group-has-[:focus-visible]:opacity-100 motion-reduce:transition-none [@media(hover:none)]:grid-rows-[1fr] [@media(hover:none)]:opacity-100">
      <span className="block min-h-0 overflow-hidden">
        <span
          id={labelId}
          className="bg-on-cover-under-text text-cover-under-text mt-1.5 inline-flex items-center gap-1 rounded-full px-3 py-1 text-sm font-medium"
        >
          {t('anime.card.viewGuide')}
          <ArrowRightIcon aria-hidden className="size-3.5" />
        </span>
      </span>
    </span>
  )
}

/**
 * 가이드 준비 중 작품의 요청 표시 — 포스터 정가운데의 「+」 원과 문구(원과 문구 묶음의 가운데를 맞춘다).
 * 요청하면 원이 브랜드 보라로 차고 「✓ 요청함」이 된다. 다시 누르면 취소다(작품 목록·큐레이션의
 * `GuideRequestButton`과 같은 토글).
 */
function RequestMark({
  labelId,
  isRequested,
}: {
  labelId: string
  isRequested: boolean
}) {
  const { t } = useTranslation()
  const circle = isRequested
    ? 'border-brand-violet bg-brand-violet'
    : 'border-on-cover-under-text/70 bg-cover-under-text/40 group-hover:border-brand-violet group-hover:bg-brand-violet'

  return (
    <span className="pointer-events-none absolute inset-x-0 top-1/2 flex -translate-y-1/2 flex-col items-center gap-2">
      <span
        className={`text-on-cover-under-text flex size-12 items-center justify-center rounded-full border backdrop-blur-sm transition duration-200 motion-safe:group-hover:scale-110 motion-reduce:transition-none ${circle}`}
      >
        {isRequested ? (
          <CheckIcon aria-hidden className="size-5" />
        ) : (
          <PlusIcon aria-hidden className="size-5" />
        )}
      </span>
      <span
        id={labelId}
        className="text-on-cover-under-text text-sm font-semibold"
      >
        {t(isRequested ? 'anime.card.requested' : 'anime.card.requestGuide')}
      </span>
    </span>
  )
}
