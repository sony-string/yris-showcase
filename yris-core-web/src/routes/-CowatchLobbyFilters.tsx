import { useTranslation } from 'react-i18next'
import { useMediaQuery } from '@astryxdesign/core/hooks'
import { LOBBY_SORTS, type LobbySort } from '@/api/cowatch-rooms'
import { useAnimeTitlePicker } from '@/lib/anime-title'
import type { LobbyPage } from '@/schemas/cowatch'
import { CowatchGuideTag } from '@/components/CowatchGuideTag'
import { CowatchDropdown } from '@/components/cowatch/CowatchDropdown'

/** 작품 선택의 「작품 전체」 값 — 주소에 작품이 없는 상태다. */
const ALL = 'all'

const SORT_LABEL_KEYS = {
  viewer_count_desc: 'cowatch.lobby.sort.viewersDesc',
  viewer_count_asc: 'cowatch.lobby.sort.viewersAsc',
  created_at_desc: 'cowatch.lobby.sort.latest',
} as const satisfies Record<LobbySort, string>

interface CowatchLobbyAnimeSelectProps {
  cowatchTitleId: number | undefined
  /** 작품 후보 — 받는 동안에는 직전에 받은 후보를 그대로 준다. 아직 없으면 `undefined`. */
  facets: LobbyPage['facets'] | undefined
  onAnimeChange: (cowatchTitleId: number | undefined) => void
}

/**
 * 작품 선택 드롭다운 — 「작품 전체」와 `facets` 순서의 후보, 후보마다 가이드 태그. 방 수는 보이지
 * 않는다. 목록 안 검색칸은 요청 없이 후보만 좁힌다.
 */
export function CowatchLobbyAnimeSelect({
  cowatchTitleId,
  facets,
  onAnimeChange,
}: CowatchLobbyAnimeSelectProps) {
  const { t } = useTranslation()
  const pickTitle = useAnimeTitlePicker()

  const animeOptions = (facets?.animes ?? []).map((anime) => ({
    value: String(anime.cowatchTitleId),
    label: pickTitle(anime.title),
    tag: <CowatchGuideTag hasGuide={anime.animeId !== null} />,
  }))
  const selected = animeOptions.find(
    (option) => option.value === String(cowatchTitleId),
  )
  // 주소의 작품이 후보에 없으면(방이 모두 끝난 작품 등) 필터는 그대로 두고 이름만 모른다고 보인다.
  const triggerText =
    cowatchTitleId === undefined
      ? t('cowatch.lobby.anime.all')
      : (selected?.label ?? t('cowatch.lobby.anime.selected'))

  return (
    <CowatchDropdown
      label={t('cowatch.lobby.anime.label')}
      triggerText={triggerText}
      options={[
        { value: ALL, label: t('cowatch.lobby.anime.all') },
        ...animeOptions,
      ]}
      value={cowatchTitleId === undefined ? ALL : String(cowatchTitleId)}
      onChange={(value) =>
        onAnimeChange(value === ALL ? undefined : Number(value))
      }
      search={{
        placeholder: t('cowatch.lobby.anime.find'),
        emptyText: t('cowatch.lobby.anime.findEmpty'),
        pinnedCount: 1,
      }}
      notice={t('cowatch.lobby.anime.notice')}
      listWidth={320}
    />
  )
}

interface CowatchLobbySortSelectProps {
  sort: LobbySort
  onSortChange: (sort: LobbySort) => void
}

/**
 * 정렬 드롭다운 — 시청자 많은 순·시청자 적은 순·최신순.
 *
 * 목록은 다른 드롭다운처럼 트리거 왼쪽 끝에 맞춰 연다. md 이상에서는 트리거가 줄 오른쪽 끝에 붙어
 * 있어 왼쪽에 맞추면 목록이 격자 밖으로 나가므로 오른쪽 끝에 맞춘다. md 미만에서는 트리거가 작품 선택
 * 옆에 있어, 오른쪽 끝에 맞추면 트리거보다 넓은 목록이 트리거 왼쪽 밖으로 삐져나간다.
 */
export function CowatchLobbySortSelect({
  sort,
  onSortChange,
}: CowatchLobbySortSelectProps) {
  const { t } = useTranslation()
  const isRowEnd = useMediaQuery('(min-width: 48rem)')

  return (
    <CowatchDropdown
      label={t('cowatch.lobby.sort.label')}
      triggerText={t(SORT_LABEL_KEYS[sort])}
      alignment={isRowEnd ? 'end' : 'start'}
      options={LOBBY_SORTS.map((value) => ({
        value,
        label: t(SORT_LABEL_KEYS[value]),
      }))}
      value={sort}
      onChange={(value) => {
        const next = LOBBY_SORTS.find((candidate) => candidate === value)
        if (next !== undefined) onSortChange(next)
      }}
    />
  )
}
