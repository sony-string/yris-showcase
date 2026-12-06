import { useEffect, useId, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { Icon } from '@astryxdesign/core/Icon'
import { Spinner } from '@astryxdesign/core/Spinner'
import { animeListQueryOptions, currentAuthScope } from '@/api/anime'
import { episodesQueryOptions } from '@/api/episodes'
import {
  itemDisplayNumber,
  useDisplayEpisode,
} from '@/hooks/use-display-episode'
import { useLanguage } from '@/hooks/use-language'
import {
  EMPTY_EPISODE,
  type EpisodeValue,
} from '@/components/inquiry/form-schema'

/**
 * 회차 한 칸 — 작품·시즌·회차 세 값을 고른다.
 *
 * 두 모습이 있다. 가이드에서 열린 신고 모달은 **이미 그 회차를 보고 있으므로** 세 값이 잠긴
 * 읽기 전용 칸이고, 고객센터 페이지에서는 사용자가 작품부터 찾는다. 잠금 쪽이 기본이 아닌
 * 이유는 페이지 경로가 더 넓기 때문이다 — 잠금은 부른 쪽이 값을 줄 때만 선다.
 *
 * **회차는 번호만 보인다.** 회차 제목은 그 자체로 전개를 흘리므로 선택 화면에 띄우지 않는다 —
 * 회차 선택 모달과 같은 규칙이다. 글은 표시 번호, 값은 시즌 안 번호다(SPEC-FDH-371-core-web).
 */

const DEBOUNCE_MS = 300

/** 잠긴 회차 — 표시할 작품 이름까지 부른 쪽이 준다(식별자만으로는 이름을 그릴 수 없다). */
export interface LockedEpisode {
  animeId: number
  animeTitle: string
  seasonNumber: number
  episodeNumber: number
}

interface EpisodeFieldProps {
  value?: EpisodeValue
  locked?: LockedEpisode
  error?: string
  onChange: (value: EpisodeValue) => void
}

export function EpisodeField({
  value = EMPTY_EPISODE,
  locked,
  error,
  onChange,
}: EpisodeFieldProps) {
  const { t } = useTranslation()
  const language = useLanguage()
  const errorId = useId()
  const [search, setSearch] = useState('')
  const [debounced, setDebounced] = useState('')
  // 고른 작품의 이름은 사용자의 선택이지 서버 캐시의 사본이 아니다 — 검색어를 바꿔도 남아야
  // 하므로 목록 응답에서 다시 찾지 않고 고른 순간의 값을 든다.
  const [pickedTitle, setPickedTitle] = useState<string | null>(null)

  useEffect(() => {
    if (search === debounced) return
    const timer = setTimeout(() => setDebounced(search), DEBOUNCE_MS)
    return () => clearTimeout(timer)
  }, [search, debounced])

  const animeQuery = useQuery({
    ...animeListQueryOptions(
      language,
      currentAuthScope(),
      debounced,
      'inquiry_lookup',
    ),
    enabled: locked === undefined && debounced.trim() !== '',
  })
  const episodeQuery = useQuery({
    ...episodesQueryOptions(value.animeId ?? 0, language),
    enabled: locked === undefined && value.animeId !== null,
  })
  // 잠긴 칸의 회차 번호만 쓴다 — 가이드 화면이 이미 받아 둔 회차 목록이다.
  const toDisplay = useDisplayEpisode(locked?.animeId ?? null)

  const seasons = episodeQuery.data?.seasons ?? []
  const episodes =
    seasons.find((season) => season.seasonNumber === value.seasonNumber)
      ?.episodes ?? []

  function handlePickAnime(animeId: number, title: string) {
    setPickedTitle(title)
    // 작품을 바꾸면 시즌·회차는 그 작품의 값이 아니다 — 함께 비운다.
    onChange({ animeId, seasonNumber: null, episodeNumber: null })
  }

  if (locked !== undefined) {
    return (
      <div className="flex flex-col gap-3">
        <ReadOnlyBox
          label={t('support.field.anime')}
          value={locked.animeTitle}
        />
        <div className="grid grid-cols-2 gap-3">
          <ReadOnlyBox
            label={t('episodeDialog.seasonLabel')}
            value={t('episodeDialog.season', { n: locked.seasonNumber })}
          />
          <ReadOnlyBox
            label={t('episodeDialog.episodeLabel')}
            value={t('episodeDialog.episode', {
              n: toDisplay({
                season: locked.seasonNumber,
                episode: locked.episodeNumber,
              }).episode,
            })}
          />
        </div>
      </div>
    )
  }

  return (
    <div className="flex flex-col gap-3">
      <label className="flex flex-col gap-1.5">
        <span className="text-primary text-sm font-medium">
          {t('support.field.anime')}
        </span>
        <span className="relative block">
          <input
            type="search"
            name="animeSearch"
            value={pickedTitle ?? search}
            aria-label={t('support.episode.animeSearch')}
            aria-invalid={error !== undefined}
            aria-describedby={error === undefined ? undefined : errorId}
            onChange={(event) => {
              // 다시 검색하는 순간 이전 선택은 무효다 — 이름만 남고 식별자가 다른 상태를 막는다.
              setPickedTitle(null)
              if (value.animeId !== null) onChange(EMPTY_EPISODE)
              setSearch(event.target.value)
            }}
            className="border-border bg-body text-primary placeholder:text-secondary aria-[invalid=true]:border-error h-11 w-full rounded-xl border px-3 text-sm outline-none"
          />
          {animeQuery.isFetching && (
            <span className="absolute top-1/2 right-3 -translate-y-1/2">
              <Spinner />
            </span>
          )}
        </span>
      </label>

      {/* 0건이면 빈 테두리만 남기지 않는다 — 「아직 찾는 중」과 「없다」가 같은 모양이면 사용자는
          오타를 쳐 놓고도 기다린다. 목록 자리에 같은 크기로 이유를 세운다. */}
      {pickedTitle === null &&
        animeQuery.data !== undefined &&
        (animeQuery.data.items.length === 0 ? (
          <p
            role="status"
            className="border-border text-secondary rounded-xl border px-3 py-2 text-sm"
          >
            {t('support.episode.animeEmpty', { q: debounced.trim() })}
          </p>
        ) : (
          <ul className="border-border max-h-56 list-none overflow-y-auto rounded-xl border p-0">
            {animeQuery.data.items.map((anime) => (
              <li key={anime.animeId}>
                <button
                  type="button"
                  onClick={() => handlePickAnime(anime.animeId, anime.title)}
                  className="text-primary hover:bg-overlay-hover w-full px-3 py-2 text-left text-sm"
                >
                  {anime.title}
                </button>
              </li>
            ))}
          </ul>
        ))}

      {value.animeId !== null && (
        <div className="grid grid-cols-2 gap-3">
          <NumberSelect
            label={t('episodeDialog.seasonLabel')}
            name="seasonNumber"
            value={value.seasonNumber}
            options={seasons.map((season) => ({
              value: season.seasonNumber,
              label: t('episodeDialog.season', { n: season.seasonNumber }),
            }))}
            onChange={(next) =>
              onChange({ ...value, seasonNumber: next, episodeNumber: null })
            }
          />
          <NumberSelect
            label={t('episodeDialog.episodeLabel')}
            name="episodeNumber"
            value={value.episodeNumber}
            options={episodes.map((episode) => ({
              value: episode.episodeNumber,
              label: t('episodeDialog.episode', {
                n: itemDisplayNumber(episode),
              }),
            }))}
            onChange={(next) => onChange({ ...value, episodeNumber: next })}
          />
        </div>
      )}

      {error !== undefined && (
        <p id={errorId} className="text-error text-xs">
          {error}
        </p>
      )}
    </div>
  )
}

/** 회신 이메일 칸과 같은 모양의 읽기 전용 상자 — 값은 보이되 고칠 수 없다. */
function ReadOnlyBox({ label, value }: { label: string; value: string }) {
  const id = useId()
  return (
    <div className="flex flex-col gap-1.5">
      <label htmlFor={id} className="text-primary text-sm font-medium">
        {label}
      </label>
      <input
        id={id}
        readOnly
        value={value}
        className="border-border bg-muted text-secondary h-11 w-full rounded-xl border px-3 text-sm"
      />
    </div>
  )
}

function NumberSelect({
  label,
  name,
  value,
  options,
  onChange,
}: {
  label: string
  name: string
  value: number | null
  options: { value: number; label: string }[]
  onChange: (value: number | null) => void
}) {
  const id = useId()
  return (
    <div className="flex flex-col gap-1.5">
      <label htmlFor={id} className="text-primary text-sm font-medium">
        {label}
      </label>
      <span className="relative block">
        <select
          id={id}
          name={name}
          value={value ?? ''}
          onChange={(event) =>
            onChange(
              event.target.value === '' ? null : Number(event.target.value),
            )
          }
          className="border-border bg-body text-primary h-11 w-full appearance-none rounded-xl border px-3 pr-9 text-sm outline-none"
        >
          <option value="" />
          {options.map((option) => (
            <option key={option.value} value={option.value}>
              {option.label}
            </option>
          ))}
        </select>
        <span className="pointer-events-none absolute top-1/2 right-3 -translate-y-1/2">
          <Icon icon="chevronDown" size="xsm" color="secondary" />
        </span>
      </span>
    </div>
  )
}
