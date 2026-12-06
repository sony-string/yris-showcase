import { useEffect, useRef, useState } from 'react'
import { useInfiniteQuery } from '@tanstack/react-query'
import { Link } from '@tanstack/react-router'
import { Badge, Button, TextInput } from '@astryxdesign/core'
import { animeManagePageQueryOptions } from '@/api/anime'
import { AreaError } from '@/components/AreaError'
import { describeIncompleteReason } from '@/components/generate/incomplete-reasons'

/** 마지막 입력 뒤 이만큼 조용하면 목록을 처음부터 다시 받는다. */
const SEARCH_DEBOUNCE_MS = 300

/** 서버 검증 상한과 같다 — 넘는 입력은 칸이 받지 않는다. */
const QUERY_MAX_LENGTH = 100

/**
 * 작품 관리 목록 — 검색 · 행 · 이어 불러오기(SPEC-FDH-135-list-ui §2 · SD-16).
 *
 * 이어 불러오기는 목록 끝 표지가 화면에 들어오면 저절로, 또는 「더 불러오기」로 한다. 버튼을 함께
 * 두는 것은 키보드 사용자와 표지를 감지하지 못하는 환경 때문이다.
 */
export function AnimeManageList() {
  const [inputValue, setInputValue] = useState('')
  const [query, setQuery] = useState('')

  useEffect(() => {
    const timer = setTimeout(
      () => setQuery(inputValue.trim()),
      SEARCH_DEBOUNCE_MS,
    )
    return () => clearTimeout(timer)
  }, [inputValue])

  return (
    <section
      aria-label="작품 목록"
      className="border-border bg-surface flex flex-col gap-5 rounded-lg border px-6 py-6"
    >
      <div role="search" className="w-[320px]">
        <TextInput
          label="작품 검색"
          isLabelHidden
          placeholder="작품 검색 — 제목 · ID"
          width="100%"
          value={inputValue}
          // Astryx 입력이 `maxLength`를 받지 않아 자른다.
          onChange={(value) => setInputValue(value.slice(0, QUERY_MAX_LENGTH))}
        />
      </div>
      <AnimeManageRows query={query} />
    </section>
  )
}

function AnimeManageRows({ query }: { query: string }) {
  const {
    data,
    isPending,
    isError,
    refetch,
    fetchNextPage,
    hasNextPage,
    isFetchingNextPage,
    isFetchNextPageError,
  } = useInfiniteQuery(animeManagePageQueryOptions(query))
  const sentinelRef = useRef<HTMLDivElement>(null)

  // 표지가 보이면 다음 묶음을 받는다. 실패한 뒤에는 저절로 다시 부르지 않는다 — 「다시 시도」 몫이다.
  const canAutoLoad =
    hasNextPage && !isFetchingNextPage && !isFetchNextPageError
  useEffect(() => {
    const sentinel = sentinelRef.current
    if (
      !canAutoLoad ||
      !sentinel ||
      typeof IntersectionObserver === 'undefined'
    )
      return
    const observer = new IntersectionObserver((entries) => {
      if (entries.some((entry) => entry.isIntersecting)) void fetchNextPage()
    })
    observer.observe(sentinel)
    return () => observer.disconnect()
  }, [canAutoLoad, fetchNextPage])

  if (isPending) {
    return (
      <p className="text-secondary py-16 text-center text-[13px]">
        불러오는 중
      </p>
    )
  }

  // 첫 묶음 실패만 영역 오류다 — 이어 받기 실패는 붙은 행을 두고 끝자리에서 알린다.
  if (isError && !isFetchNextPageError) {
    return <AreaError area="작품 목록" onRetry={() => void refetch()} />
  }

  const rows = data.pages.flatMap((page) => page.items)

  if (rows.length === 0) {
    return query === '' ? (
      <div
        role="status"
        className="flex flex-col items-center gap-5 py-24 text-center"
      >
        <p className="text-secondary text-[13px]">등록된 작품이 없습니다</p>
        <Link
          to="/anime/manage/new"
          className="text-brand-coral text-[13px] underline"
        >
          작품 등록
        </Link>
      </div>
    ) : (
      <p role="status" className="text-secondary py-16 text-center text-[13px]">
        ‘{query}’에 맞는 작품이 없습니다
      </p>
    )
  }

  return (
    <div className="flex flex-col gap-4">
      <ul aria-label="등록된 작품">
        {rows.map((row) => (
          <li
            key={row.animeId}
            className="border-border relative flex items-center gap-3 border-b py-3.5"
          >
            {/* 링크의 덮개가 행 전체를 누를 자리로 만든다. */}
            <Link
              to="/anime/manage/$animeId"
              params={{ animeId: String(row.animeId) }}
              className="text-primary max-w-[420px] truncate text-[15px] font-bold after:absolute after:inset-0 after:content-['']"
              title={row.displayTitle}
            >
              {row.displayTitle}
            </Link>
            <span className="text-secondary text-[12px]">{row.animeId}</span>
            {row.withdrawn && <Badge variant="neutral" label="철회됨" />}
            {row.incompleteReasons.map((reason) => (
              <Badge
                key={reason}
                variant="orange"
                label={describeIncompleteReason(reason)}
              />
            ))}
          </li>
        ))}
      </ul>

      <div ref={sentinelRef} className="flex justify-center py-2">
        {isFetchNextPageError ? (
          <AreaError
            area="작품 목록 이어 불러오기"
            onRetry={() => void fetchNextPage()}
          />
        ) : hasNextPage ? (
          <Button
            type="button"
            variant="secondary"
            size="sm"
            label={isFetchingNextPage ? '불러오는 중' : '더 불러오기'}
            isDisabled={isFetchingNextPage}
            onClick={() => void fetchNextPage()}
          />
        ) : (
          <p className="text-secondary text-[13px]">마지막 작품입니다</p>
        )}
      </div>
    </div>
  )
}
