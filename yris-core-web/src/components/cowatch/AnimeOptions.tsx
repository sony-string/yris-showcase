import { useEffect, useState } from 'react'
import type {
  InfiniteData,
  UseInfiniteQueryResult,
} from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { Icon } from '@astryxdesign/core/Icon'
import { Spinner } from '@astryxdesign/core/Spinner'
import { CowatchGuideTag } from '@/components/CowatchGuideTag'
import { useAnimeTitlePicker } from '@/lib/anime-title'
import type { CowatchTitlePage, CowatchTitleSummary } from '@/schemas/cowatch'

interface AnimeOptionsProps {
  listId: string
  search: UseInfiniteQueryResult<InfiniteData<CowatchTitlePage>, unknown>
  items: CowatchTitleSummary[]
  activeIndex: number
  pickedId: number | null
  onPick: (item: CowatchTitleSummary) => void
  /** 실패 줄의 다시 시도 — 누른 버튼은 불러오는 중 표시로 바뀌며 사라지므로 부른 쪽이 포커스를 옮긴다. */
  onRetry: () => void
}

/**
 * 작품 목록 안 — 불러오는 중·실패·0건·항목과 끝 감시 요소. 항목 오른쪽에 가이드 태그를 두고, 고른
 * 작품에 체크 표시를 둔다. 목록 끝이 보이면 다음 페이지를 부른다.
 */
export function AnimeOptions({
  listId,
  search,
  items,
  activeIndex,
  pickedId,
  onPick,
  onRetry,
}: AnimeOptionsProps) {
  const { t } = useTranslation()
  const pickTitle = useAnimeTitlePicker()
  const [sentinel, setSentinel] = useState<HTMLLIElement | null>(null)
  const { hasNextPage, isFetchingNextPage, fetchNextPage } = search

  useEffect(() => {
    if (sentinel === null || !hasNextPage) return
    const observer = new IntersectionObserver((entries) => {
      if (
        entries.some((entry) => entry.isIntersecting) &&
        !isFetchingNextPage
      ) {
        void fetchNextPage()
      }
    })
    observer.observe(sentinel)
    return () => observer.disconnect()
  }, [sentinel, hasNextPage, isFetchingNextPage, fetchNextPage])

  if (search.isPending) {
    return (
      <div className="flex justify-center p-3">
        <Spinner />
      </div>
    )
  }
  if (search.isError) {
    return (
      <div className="flex items-center justify-between gap-2 px-3 py-2.5 text-base">
        <span className="text-primary">{t('cowatch.create.anime.error')}</span>
        <Button
          type="button"
          size="sm"
          variant="secondary"
          label={t('common.retry')}
          onClick={onRetry}
        />
      </div>
    )
  }
  if (items.length === 0) {
    return (
      <p className="text-secondary px-3 py-2.5 text-base font-medium">
        {t('cowatch.create.anime.empty')}
      </p>
    )
  }
  return (
    <ul
      id={listId}
      role="listbox"
      aria-label={t('cowatch.create.anime.label')}
      className="m-0 flex max-h-64 list-none flex-col gap-0.5 overflow-y-auto p-0"
    >
      {items.map((item, index) => {
        const isPicked = item.cowatchTitleId === pickedId
        return (
          // 키보드 선택은 검색 입력이 aria-activedescendant로 받는다 — 여기 클릭은 마우스 선택 몫이다.
          // eslint-disable-next-line jsx-a11y/click-events-have-key-events -- 위 설명과 같다
          <li
            key={item.cowatchTitleId}
            id={`${listId}-${index}`}
            role="option"
            aria-selected={isPicked}
            data-active={index === activeIndex || undefined}
            onClick={() => onPick(item)}
            className={`text-primary hover:bg-overlay-hover data-active:bg-overlay-hover flex cursor-pointer items-center gap-2 rounded-sm px-3 py-2.5 text-base ${
              isPicked ? 'bg-body font-bold' : 'font-medium'
            }`}
          >
            <span className="min-w-0 flex-1 truncate">
              {pickTitle(item.title)}
            </span>
            {isPicked ? (
              <Icon icon="check" size="sm" />
            ) : (
              <CowatchGuideTag
                hasGuide={item.animeId !== null}
                text={t(
                  item.animeId === null
                    ? 'cowatch.create.anime.noGuide'
                    : 'cowatch.create.anime.guide',
                )}
              />
            )}
          </li>
        )
      })}
      <li ref={setSentinel} aria-hidden className="h-px" />
      {isFetchingNextPage && (
        <li aria-hidden className="flex justify-center p-2">
          <Spinner />
        </li>
      )}
    </ul>
  )
}
