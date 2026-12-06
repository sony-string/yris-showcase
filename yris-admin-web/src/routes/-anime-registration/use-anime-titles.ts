import { useCallback, useEffect, useRef, useState } from 'react'
import { fetchExternalAnimeTitles } from '@/api/anime'
import type {
  AnilistMediaId,
  AnimePresentation,
  AnimeTitlesInput,
} from '@/schemas/anime'

/**
 * 작품 제목 두 칸의 상태 (SPEC-FDH-135-form §3.4, SD-17·18).
 *
 * 제목은 등록 설정과 **다른 요청으로 저장한다**(ARCH §6 D-10) — 그래서 폼 값에 섞지 않고 따로 든다.
 * 등록 본문(`toRequestBody`)에 제목이 새어 들어가는 길을 구조로 막는 셈이다.
 *
 * 언어마다 «어디서 온 값인가»를 같이 든다. 등록 모드에서 사람이 고친 칸은 늦게 온 불러오기 응답이
 * 덮지 않고, 편집 모드는 칸을 아예 바꾸지 않고 다름 안내만 띄운다(SD-18).
 */

export type TitleLang = 'ko' | 'en'

export const TITLE_LANGS: readonly TitleLang[] = ['ko', 'en']

/** 서버 상한과 같다(SPEC-FDH-135-anime-write §3.4). */
export const TITLE_MAX_LENGTH = 500

export interface TitleFieldState {
  value: string
  /** 등록 모드에서 사람이 입력한 칸 — 불러온 값이 덮지 않는다. */
  edited: boolean
  loading: boolean
  loadFailed: boolean
  /** 고른 작품에서 불러온 값이 칸과 다를 때만 있다 — 「이 제목으로 바꾸기」의 값이다. */
  suggestion: string | null
}

export type TitleValues = Record<TitleLang, string>

export type TitleErrors = Partial<Record<TitleLang, string>>

function field(value: string): TitleFieldState {
  return {
    value,
    edited: false,
    loading: false,
    loadFailed: false,
    suggestion: null,
  }
}

export function titlesFromPresentation(
  presentation: Pick<AnimePresentation, 'titleKo' | 'titleEn'>,
): TitleValues {
  return { ko: presentation.titleKo ?? '', en: presentation.titleEn ?? '' }
}

/**
 * 제목을 불러올 AniList 항목 — (시즌, 식별자) 오름차순 첫 항목.
 *
 * 파이프라인이 작품 제목을 읽는 항목과 같아야 한다(SD-17). 고른 순서를 따르면 시즌 2를 먼저 고른
 * 작품이 2기 제목을 들고 등록된다.
 */
export function firstAnilistMediaId(
  ids: readonly AnilistMediaId[],
): number | undefined {
  if (ids.length === 0) return undefined
  const [first] = [...ids].sort(
    (left, right) => left.season - right.season || left.mediaId - right.mediaId,
  )
  return first.mediaId
}

/** TMDB 칸이 양의 정수일 때만 불러온다 — 입력 중인 값으로 요청을 쏘지 않는다. */
export function tmdbSeriesIdForTitles(raw: string): number | undefined {
  if (!/^[1-9]\d*$/.test(raw.trim())) return undefined
  return Number(raw.trim())
}

export function validateTitles(values: TitleValues): TitleErrors {
  const errors: TitleErrors = {}
  for (const lang of TITLE_LANGS) {
    if (values[lang].trim().length > TITLE_MAX_LENGTH) {
      errors[lang] = `${String(TITLE_MAX_LENGTH)}자 이하로 적어 주세요.`
    }
  }
  return errors
}

/** 언어별로 바뀌었는지 — 앞뒤 공백만 다른 값은 같은 값이다(서버가 잘라 저장한다). */
function isDirty(value: string, baseline: string) {
  return value.trim() !== baseline.trim()
}

/** 제목 언어 ↔ 불러오는 공급자. AniList가 영어, TMDB가 한국어다(SD-17). */
const SOURCE_OF: Record<TitleLang, 'anilist' | 'tmdb'> = {
  en: 'anilist',
  ko: 'tmdb',
}

interface UseAnimeTitlesOptions {
  mode: 'create' | 'edit'
  /** 저장된 값. 등록 모드는 빈 값이다. */
  baseline: TitleValues
  /** 칸의 시작값이 저장된 값과 다를 때 — 등록 뒤 못 저장한 제목을 편집 화면이 들고 연다. */
  draft?: TitleValues
  /** 지금 폼의 불러올 식별자 — 「다시 불러오기」가 쓴다. 바뀌었을 때 부르는 것은 `syncSources`다. */
  anilistMediaId: number | undefined
  tmdbSeriesId: number | undefined
}

export function useAnimeTitles({
  mode,
  baseline: initialBaseline,
  draft,
  anilistMediaId,
  tmdbSeriesId,
}: UseAnimeTitlesOptions) {
  const [baseline, setBaseline] = useState(initialBaseline)
  const [fields, setFields] = useState<Record<TitleLang, TitleFieldState>>(
    () => ({
      ko: field(draft?.ko ?? initialBaseline.ko),
      en: field(draft?.en ?? initialBaseline.en),
    }),
  )
  const sequence = useRef<Record<TitleLang, number>>({ ko: 0, en: 0 })
  const inFlight = useRef<Record<TitleLang, AbortController | null>>({
    ko: null,
    en: null,
  })

  const update = useCallback(
    (lang: TitleLang, next: (current: TitleFieldState) => TitleFieldState) =>
      setFields((current) => ({ ...current, [lang]: next(current[lang]) })),
    [],
  )

  const load = useCallback(
    (lang: TitleLang, id: number) => {
      inFlight.current[lang]?.abort()
      const controller = new AbortController()
      inFlight.current[lang] = controller
      const ticket = ++sequence.current[lang]
      update(lang, (current) => ({
        ...current,
        loading: true,
        loadFailed: false,
      }))

      const ids =
        SOURCE_OF[lang] === 'anilist'
          ? { anilistMediaId: id }
          : { tmdbSeriesId: id }
      fetchExternalAnimeTitles(ids, controller.signal).then(
        (result) => {
          // 식별자를 연달아 바꾸면 앞 응답이 늦게 올 수 있다 — 마지막 요청의 응답만 칸에 닿는다.
          if (ticket !== sequence.current[lang]) return
          const block = lang === 'en' ? result.anilist : result.tmdb
          if (block === null || block.status === 'failed') {
            update(lang, (current) => ({
              ...current,
              loading: false,
              loadFailed: true,
            }))
            return
          }
          const fetched =
            lang === 'en' ? result.anilist?.titleEn : result.tmdb?.titleKo
          update(lang, (current) =>
            applyFetched(mode, current, fetched ?? null),
          )
        },
        () => {
          if (ticket !== sequence.current[lang]) return
          update(lang, (current) => ({
            ...current,
            loading: false,
            loadFailed: true,
          }))
        },
      )
    },
    [mode, update],
  )

  /** 고른 식별자가 없어지면 그 언어의 불러오기 흔적만 걷는다 — 제목은 그대로 둔다(§3.4). */
  const clearSource = useCallback(
    (lang: TitleLang) => {
      inFlight.current[lang]?.abort()
      sequence.current[lang] += 1
      update(lang, (current) => ({
        ...current,
        loading: false,
        loadFailed: false,
        suggestion: null,
      }))
    },
    [update],
  )

  // 식별자가 «바뀔 때만» 부른다 — 편집 화면을 열자마자 저장된 식별자로 다시 불러오지 않는다.
  const lastIds = useRef<Record<TitleLang, number | undefined>>({
    en: anilistMediaId,
    ko: tmdbSeriesId,
  })

  /**
   * 폼의 식별자가 바뀐 직후 부른다 — 바뀐 쪽만 불러온다(§3.4). 렌더 뒤 효과가 아니라 바꾼 동작에서
   * 부르는 것은, 불러오기가 «사람이 고른 일»의 결과이지 화면 상태를 맞추는 일이 아니라서다.
   */
  function syncSources(next: {
    anilistMediaId: number | undefined
    tmdbSeriesId: number | undefined
  }) {
    const current: Record<TitleLang, number | undefined> = {
      en: next.anilistMediaId,
      ko: next.tmdbSeriesId,
    }
    for (const lang of TITLE_LANGS) {
      if (current[lang] === lastIds.current[lang]) continue
      lastIds.current[lang] = current[lang]
      const id = current[lang]
      if (id === undefined) clearSource(lang)
      else load(lang, id)
    }
  }

  useEffect(
    () => () => {
      inFlight.current.ko?.abort()
      inFlight.current.en?.abort()
    },
    [],
  )

  function change(lang: TitleLang, value: string) {
    update(lang, (current) => ({
      ...current,
      value,
      edited: true,
      suggestion:
        current.suggestion !== null &&
        current.suggestion.trim() === value.trim()
          ? null
          : current.suggestion,
    }))
  }

  /** 「이 제목으로 바꾸기」 — 칸만 바꾼다. 서버는 부르지 않는다. */
  function adopt(lang: TitleLang) {
    update(lang, (current) =>
      current.suggestion === null
        ? current
        : {
            ...current,
            value: current.suggestion,
            edited: false,
            suggestion: null,
          },
    )
  }

  function reload(lang: TitleLang) {
    const id = lang === 'en' ? anilistMediaId : tmdbSeriesId
    if (id !== undefined) load(lang, id)
  }

  const values: TitleValues = { ko: fields.ko.value, en: fields.en.value }
  const dirty =
    isDirty(values.ko, baseline.ko) || isDirty(values.en, baseline.en)

  /**
   * 저장 요청 — 바뀐 언어만 싣고 나머지는 `null`이다(§3.4). 빈 칸은 «손대지 않음»이라 싣지 않는다.
   * 실을 것이 없으면 `null`이다.
   */
  function payload(): AnimeTitlesInput | null {
    const pick = (lang: TitleLang) => {
      const value = values[lang].trim()
      return value !== '' && isDirty(value, baseline[lang]) ? value : null
    }
    const input = { titleKo: pick('ko'), titleEn: pick('en') }
    return input.titleKo === null && input.titleEn === null ? null : input
  }

  /** 저장이 끝났다 — 서버가 돌려준 값이 칸과 기준값이 된다. */
  function commit(saved: Pick<AnimePresentation, 'titleKo' | 'titleEn'>) {
    const next = titlesFromPresentation(saved)
    setBaseline(next)
    setFields((current) => ({
      ko: settle(current.ko, next.ko),
      en: settle(current.en, next.en),
    }))
  }

  /**
   * 저장이 실패한 뒤 다시 읽은 저장값으로 기준만 옮긴다 — 칸은 고친 값 그대로다. 한국어만 저장되고
   * 영어가 실패했으면 한국어는 더 이상 «바뀐 칸»이 아니게 된다.
   */
  function rebase(saved: Pick<AnimePresentation, 'titleKo' | 'titleEn'>) {
    setBaseline(titlesFromPresentation(saved))
  }

  /** 빈 칸으로 저장해도 서버 값은 남는다(지우는 경로가 없다) — 칸을 저장값으로 되돌린다. */
  function revert() {
    setFields((current) => ({
      ko: settle(current.ko, baseline.ko),
      en: settle(current.en, baseline.en),
    }))
  }

  return {
    fields,
    values,
    dirty,
    canReload: {
      ko: tmdbSeriesId !== undefined,
      en: anilistMediaId !== undefined,
    } satisfies Record<TitleLang, boolean>,
    change,
    adopt,
    reload,
    syncSources,
    payload,
    commit,
    rebase,
    revert,
  }
}

function applyFetched(
  mode: 'create' | 'edit',
  current: TitleFieldState,
  fetched: string | null,
): TitleFieldState {
  const settled = { ...current, loading: false, loadFailed: false }
  // 등록 모드에서 사람이 고치지 않은 칸만 바로 적용한다 — 값이 없으면 빈 칸이다(US-5.1).
  if (mode === 'create' && !current.edited) {
    return { ...settled, value: fetched ?? '', suggestion: null }
  }
  const differs = fetched !== null && fetched.trim() !== current.value.trim()
  return { ...settled, suggestion: differs ? fetched : null }
}

function settle(current: TitleFieldState, value: string): TitleFieldState {
  return {
    ...current,
    value,
    edited: false,
    suggestion:
      current.suggestion !== null && current.suggestion.trim() !== value.trim()
        ? current.suggestion
        : null,
  }
}
