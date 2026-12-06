import {
  BLOCK_KINDS,
  MUSIC_RELEASES_BLOCK,
  MUSIC_SOURCES,
} from '@/schemas/anime'
import type {
  AnilistMediaId,
  AnimeRegistrationRequest,
  PlotBasisEpisode,
  RegistrationPrefill,
  SourceToggles,
  SubtitleBasis,
} from '@/schemas/anime'

/**
 * 폼 값과 저장 전 검증 (SPEC-FDH-135-form §3.2).
 *
 * 검증을 컴포넌트에서 떼어 둔 것은 규칙이 렌더와 무관하기 때문이다 — 규칙만 따로 검사할 수 있으면
 * «어느 항목이 왜 막혔나»를 화면을 그리지 않고도 고정할 수 있다.
 *
 * **서버 선검증과 규칙이 같다**(FDH-171 §3.1). 그런데도 여기서 한 번 더 보는 것은 왕복을 아끼려는
 * 것이 아니라 **어느 항목이 틀렸는지를 그 자리에 붙이기** 위해서다(PRD US-1.2).
 */

export interface RegistrationFormValues {
  wikiEntrypoint: string
  anilistMediaIds: AnilistMediaId[]
  /** 입력 중에는 비어 있을 수 있어 문자열로 든다 — 숫자로 강제하면 지우는 동안 값이 튄다. */
  tmdbSeriesId: string
  blockSelection: string[]
  musicSource: string
  sourceToggles: SourceToggles
  /** 「얇은 회차는 자막으로 줄거리 만들기」(자막 보충, FR-12). */
  useSubtitle: boolean
  /** 수집 전 회차의 자막 지정. 자막 보충을 꺼도 지우지 않는다(SD-19). */
  subtitleBasis: SubtitleBasis
}

/** 폼 항목 이름 → 사유. 항목 옆에 붙일 자리를 이름으로 찾는다. */
export type RegistrationFormErrors = Partial<
  Record<keyof RegistrationFormValues, string>
>

/** 등록 모드의 시작값. 삽입곡 원천 기본이 «위키 목록 있음»인 것은 opt-out 구조라서다(SD-5). */
export function emptyFormValues(): RegistrationFormValues {
  return {
    wikiEntrypoint: '',
    anilistMediaIds: [],
    tmdbSeriesId: '',
    blockSelection: [],
    musicSource: 'wiki_catalog',
    sourceToggles: { subs: true, anilistImage: true },
    useSubtitle: false,
    subtitleBasis: { ordinals: [], fromOrdinal: null },
  }
}

/**
 * 프리필 응답을 폼 값으로 옮긴다.
 *
 * 뷰의 값이 폼 필수 검증을 통과하지 못할 수 있다(과거에 빈 채로 저장된 행) — **그대로 그리고
 * 저장 시 검증으로 막는다**(SPEC §8). 조회가 검증을 대신하지 않는다.
 */
export function toFormValues(
  prefill: RegistrationPrefill,
  episodes: readonly PlotBasisEpisode[],
): RegistrationFormValues {
  return {
    wikiEntrypoint: prefill.wikiEntrypoint ?? '',
    anilistMediaIds: prefill.anilistMediaIds,
    tmdbSeriesId:
      prefill.tmdbSeriesId === null ? '' : String(prefill.tmdbSeriesId),
    // 어휘 밖 값이 섞여 있어도 버리지 않는다 — 버리면 저장 시 그 블록이 조용히 사라진다.
    blockSelection: prefill.blockSelection,
    musicSource: prefill.musicSource,
    sourceToggles: {
      subs: prefill.sourceToggles.subs ?? false,
      anilistImage: prefill.sourceToggles.anilistImage ?? false,
    },
    useSubtitle: prefill.useSubtitle ?? false,
    subtitleBasis: normalizeSubtitleBasis(
      prefill.subtitleBasis ?? { ordinals: [], fromOrdinal: null },
      episodes,
    ),
  }
}

/**
 * 회차 지정을 화면이 다루는 꼴로 맞춘다(SPEC-FDH-135-plot-basis-ui §2 지정 값 정규화).
 *
 * 저장한 뒤 목록에 새 회차가 생기면 「121화 이후」 같은 지정이 목록 안 회차까지 덮는다. 그 상태로는
 * 칸 하나를 「자동」으로 돌릴 때 `fromOrdinal`을 쪼개야 하므로, 목록 안으로 들어온 수집 전 회차를 칸
 * 지정(`ordinals`)으로 옮기고 끝 줄을 마지막 회차 다음으로 민다. 뜻은 그대로다 — 이미 원천이 정해진
 * 회차는 지정이 닿지 않으므로 옮기지 않는다.
 *
 * 편집 화면은 이 값을 초기값과 현재값 둘 다로 쓴다 — 그래야 열기만 해서는 «변경됨»이 되지 않는다.
 */
export function normalizeSubtitleBasis(
  basis: SubtitleBasis,
  episodes: readonly PlotBasisEpisode[],
): SubtitleBasis {
  const last = episodes.at(-1)?.episodeOrdinal ?? 0
  const { fromOrdinal } = basis
  if (fromOrdinal === null || fromOrdinal > last) {
    return { ordinals: sortedOrdinals(basis.ordinals), fromOrdinal }
  }
  const covered = episodes
    .filter(
      (episode) =>
        episode.state === 'pending' && episode.episodeOrdinal >= fromOrdinal,
    )
    .map((episode) => episode.episodeOrdinal)
  return {
    ordinals: sortedOrdinals([...basis.ordinals, ...covered]),
    fromOrdinal: last + 1,
  }
}

/** 오름차순 · 중복 없이 — `isUnchanged`가 JSON 문자열을 비교하므로 순서가 곧 같음이다. */
export function sortedOrdinals(ordinals: readonly number[]): number[] {
  return [...new Set(ordinals)].toSorted((a, b) => a - b)
}

/** 저장 요청 본문. 제목도 등록자 이름도 실리지 않는다(PRD NFR-4·NFR-3). */
export function toRequestBody(
  values: RegistrationFormValues,
): AnimeRegistrationRequest {
  return {
    wikiEntrypoint: values.wikiEntrypoint.trim(),
    anilistMediaIds: values.anilistMediaIds,
    tmdbSeriesId: Number(values.tmdbSeriesId),
    blockSelection:
      values.blockSelection as AnimeRegistrationRequest['blockSelection'],
    musicSource: values.musicSource as AnimeRegistrationRequest['musicSource'],
    sourceToggles: values.sourceToggles,
    // 생략은 «저장값 유지»다 — 늘 실어야 화면 값이 그대로 저장된다(D-11).
    useSubtitle: values.useSubtitle,
    subtitleBasis: values.subtitleBasis,
  }
}

/** 초기값에서 바뀐 것이 없으면 저장을 막는다(US-3.1) — 같은 값을 다시 덮어쓸 이유가 없다. */
export function isUnchanged(
  values: RegistrationFormValues,
  initial: RegistrationFormValues,
): boolean {
  return JSON.stringify(values) === JSON.stringify(initial)
}

export function validate(
  values: RegistrationFormValues,
): RegistrationFormErrors {
  const errors: RegistrationFormErrors = {}

  const wikiEntrypoint = values.wikiEntrypoint.trim()
  if (wikiEntrypoint === '') {
    errors.wikiEntrypoint = '위키 진입점을 입력해 주세요.'
  } else if (/[/\s]/.test(wikiEntrypoint)) {
    // `https://`는 슬래시 때문에 자동으로 걸린다 — 스킴을 따로 검사할 필요가 없다.
    errors.wikiEntrypoint = '호스트만 입력해 주세요 (스킴·경로·공백 불가).'
  }

  if (values.anilistMediaIds.length === 0) {
    errors.anilistMediaIds = 'AniList 식별자를 하나 이상 골라 주세요.'
  } else if (
    values.anilistMediaIds.some((entry) => !isPositive(entry.season))
  ) {
    errors.anilistMediaIds = '각 후보에 시즌 번호를 넣어 주세요.'
  } else if (hasDuplicatePair(values.anilistMediaIds)) {
    // 한 시즌에 식별자 여럿은 정상이다(파트 분할 시즌 — SD-14). 계약이 거부하는 것은 같은 쌍의 중복뿐이다.
    errors.anilistMediaIds = '같은 시즌·미디어 ID 조합이 이미 있습니다.'
  }

  if (!isPositive(Number(values.tmdbSeriesId))) {
    errors.tmdbSeriesId = 'TMDB 식별자를 입력해 주세요.'
  }

  if (values.blockSelection.length === 0) {
    errors.blockSelection = '생성 블록을 하나 이상 골라 주세요.'
  }

  if (
    values.musicSource === 'none' &&
    values.blockSelection.includes(MUSIC_RELEASES_BLOCK)
  ) {
    // 원천 없이 삽입곡 블록을 고르면 잡은 완주하면서 그 블록만 빈 채로 남는다.
    errors.musicSource =
      '삽입곡 원천이 «없음»이면 삽입곡 블록을 고를 수 없습니다.'
  }

  if (values.useSubtitle && !values.sourceToggles.subs) {
    // 자막 없이 자막에서 줄거리를 만들기로 한 회차는 빈 채로 남는다(FR-2). 계약도 같은 조합을 거부한다(D-12).
    errors.useSubtitle = SUBTITLE_REQUIRES_SUBS
  }

  return errors
}

/** 화면 검증과 서버 슬러그가 같은 자리에 같은 문구를 쓴다(SPEC-FDH-135-plot-basis-ui §2). */
export const SUBTITLE_REQUIRES_SUBS =
  '자막으로 줄거리를 만들려면 자막 수집을 켜야 합니다.'

/** 서버가 낸 4xx 슬러그를 항목 이름으로 옮긴다 — 일반 배너로 뭉개지 않는다(SPEC §2). */
export function fieldForSlug(
  slug: string | null,
  detail: unknown,
): keyof RegistrationFormValues | null {
  switch (slug) {
    case 'invalid-wiki-entrypoint':
      return 'wikiEntrypoint'
    case 'invalid-anilist-media-ids':
      return 'anilistMediaIds'
    case 'music-source-block-conflict':
      return 'musicSource'
    case 'subtitle-basis-requires-subs':
      return 'useSubtitle'
    case 'invalid-subtitle-basis':
      return 'subtitleBasis'
    case 'missing-required-field':
      // 어느 항목인지는 `detail`이 이름 그대로 나른다(FDH-171 §3.1).
      return typeof detail === 'string' && detail in emptyFormValues()
        ? (detail as keyof RegistrationFormValues)
        : null
    default:
      return null
  }
}

function isPositive(value: number): boolean {
  return Number.isInteger(value) && value > 0
}

function hasDuplicatePair(entries: AnilistMediaId[]): boolean {
  return (
    new Set(entries.map((entry) => `${entry.season}:${entry.mediaId}`)).size !==
    entries.length
  )
}

/** 폼이 어휘를 갖는 유일한 층이라, 목록도 여기서 한 번 좁혀 둔다(§3.2). */
export const SELECTABLE_BLOCKS = BLOCK_KINDS
export const SELECTABLE_MUSIC_SOURCES = MUSIC_SOURCES

/**
 * 편집 저장 전 경고 대상 — 프리필에 있던 AniList (시즌, 식별자) 쌍이 빠졌거나 TMDB가 바뀐 것(SD-15).
 * 추가는 여기 잡히지 않는다 — 추가만 있으면 경고 없이 저장한다. 그 식별자로 이미 수집된 산출물은
 * 파이프라인이 자동으로 정리하지 않으므로, 빼거나 바꾸는 쪽만 사람이 한 번 더 본다.
 */
export function droppedIdentifiers(
  initial: RegistrationFormValues,
  values: RegistrationFormValues,
): string[] {
  const kept = new Set(
    values.anilistMediaIds.map((entry) => `${entry.season}:${entry.mediaId}`),
  )
  const dropped = initial.anilistMediaIds
    .filter((entry) => !kept.has(`${entry.season}:${entry.mediaId}`))
    .map((entry) => `AniList 시즌 ${entry.season} · 미디어 ${entry.mediaId}`)
  if (
    initial.tmdbSeriesId !== '' &&
    initial.tmdbSeriesId !== values.tmdbSeriesId
  ) {
    dropped.push(
      `TMDB ${initial.tmdbSeriesId} → ${values.tmdbSeriesId || '없음'}`,
    )
  }
  return dropped
}
