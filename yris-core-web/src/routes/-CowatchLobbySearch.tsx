import { useEffect, useState, type RefObject } from 'react'
import { useTranslation } from 'react-i18next'
import { Icon } from '@astryxdesign/core/Icon'
import { IconButton } from '@astryxdesign/core/IconButton'
import { Spinner } from '@astryxdesign/core/Spinner'
import { TextInput } from '@astryxdesign/core/TextInput'
import {
  isLobbyTitleTooLong,
  normalizeLobbyTitle,
} from './-cowatch-lobby-search'

const DEBOUNCE_MS = 300

/** 입력칸 안 오른쪽에 겹친 조작(지우기·진행 표시) 수에 따른 입력 틀의 오른쪽 여백. */
const TRAILING_PADDING = ['pr-4', 'pr-10', 'pr-15'] as const

interface CowatchLobbySearchProps {
  /** 주소의 확정 검색어 — 조건의 원천이다. */
  urlTitle: string | undefined
  /** 검색어만 바뀌어 이전 결과를 둔 채 새 결과를 기다리는 중인가. */
  isSearching: boolean
  /** 확정 검색어를 주소에 반영한다(히스토리 교체). 빈 값이면 `undefined`. */
  onTitleCommit: (title: string | undefined) => void
  /** 입력칸 — 검색 결과 없음 화면의 「검색 지우기」가 포커스를 돌려보낸다. */
  inputRef: RefObject<HTMLInputElement | null>
}

/**
 * 로비 방 검색 — 작품 목록 검색(`routes/anime.index.tsx`)의 버퍼·디바운스·IME 규칙을 따른다.
 *
 * 입력칸은 로컬 버퍼를 그리고, 확정 검색어의 원천은 주소다. 입력이 300ms 멈추면 정규화한 값(앞뒤
 * 공백 걷기 → NFC)을 주소에 올린다. 선례와 다른 점: 비교는 정규화한 값으로 하고, 50자를 넘으면
 * 올리지 않고 길이 안내를 보이며, 주소가 밖에서 바뀔 때만 버퍼를 맞춰 치는 중의 뒤 공백을 지우지
 * 않는다.
 */
export function CowatchLobbySearch({
  urlTitle,
  isSearching,
  onTitleCommit,
  inputRef,
}: CowatchLobbySearchProps) {
  const { t } = useTranslation()
  const committed = urlTitle ?? ''
  const [buffer, setBuffer] = useState(committed)
  const [composing, setComposing] = useState(false)

  const normalized = normalizeLobbyTitle(buffer)
  const isTooLong = isLobbyTitleTooLong(normalized)

  // 주소가 밖에서 바뀌면(뒤로 가기·조건 초기화) 버퍼를 맞춘다 — 렌더 중 조정 패턴. 방금 올린 값이면
  // 정규화한 버퍼와 같아 그대로 두므로 치는 중의 뒤 공백이 남는다.
  const [prevCommitted, setPrevCommitted] = useState(committed)
  if (committed !== prevCommitted) {
    setPrevCommitted(committed)
    if (committed !== normalized) setBuffer(committed)
  }

  // IME 조합 중에는 올리지 않는다 — 조합 중간값의 낱자모가 주소와 요청에 남는다.
  useEffect(() => {
    if (composing || isTooLong || normalized === committed) return
    const timer = setTimeout(() => {
      onTitleCommit(normalized === '' ? undefined : normalized)
    }, DEBOUNCE_MS)
    return () => clearTimeout(timer)
  }, [composing, isTooLong, normalized, committed, onTitleCommit])

  function handleSearchClear() {
    setBuffer('')
    onTitleCommit(undefined)
    inputRef.current?.focus()
  }

  const hasClear = buffer !== ''
  const trailingPadding =
    TRAILING_PADDING[Number(hasClear) + Number(isSearching)]

  return (
    <search className="flex w-full items-center md:w-90">
      {/* 조합 이벤트는 입력에서 올라온다 — Astryx 입력이 조합 핸들러를 받지 않아 감싼 상자에서 듣는다. */}
      <div
        className="relative min-w-0 flex-1"
        onCompositionStart={() => setComposing(true)}
        onCompositionEnd={() => setComposing(false)}
      >
        <TextInput
          ref={inputRef}
          label={t('cowatch.lobby.search.label')}
          // 시안 돋보기는 20 상자(글리프 16) — 입력의 기본 아이콘 크기(16 상자)보다 한 단계 크다.
          startIcon={<Icon icon="search" size="md" color="secondary" />}
          className={`bg-surface border-border h-11 rounded-sm px-4 ${trailingPadding} [&_input]:text-lg [&_input]:font-medium`}
          isLabelHidden
          value={buffer}
          onChange={(value) => setBuffer(value)}
          placeholder={t('cowatch.lobby.search.placeholder')}
          status={
            isTooLong
              ? { type: 'error', message: t('cowatch.lobby.search.tooLong') }
              : undefined
          }
        />
        {/* 지우기·진행 표시는 입력칸 테두리 안 오른쪽에 겹쳐 둔다 — 흐름에 끼우면 글자를 칠 때마다 입력칸
            폭이 줄었다 늘었다 한다. 그 자리만큼 입력 틀의 오른쪽 여백을 늘려 글자와 겹치지 않게 한다. */}
        {(hasClear || isSearching) && (
          <span className="absolute top-0 right-1.5 flex h-11 items-center gap-1">
            {isSearching && (
              <span aria-hidden className="flex">
                <Spinner size="sm" />
              </span>
            )}
            {hasClear && (
              <IconButton
                label={t('cowatch.lobby.search.clear')}
                variant="ghost"
                size="sm"
                icon={<Icon icon="close" size="sm" />}
                onClick={handleSearchClear}
              />
            )}
          </span>
        )}
      </div>
      {/* 알림 영역은 늘 두고 문구만 바꾼다 — 영역이 문구와 함께 생기면 스크린리더가 읽지 않는 경우가 많다. */}
      <span role="status" className="sr-only">
        {isSearching ? t('cowatch.lobby.search.updating') : ''}
      </span>
    </search>
  )
}
