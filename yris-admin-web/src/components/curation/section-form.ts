import type { CurationSectionRequest } from '@/api/curation'
import type { CurationItem, CurationSection } from '@/schemas/curation'
import { CURATION_MESSAGES } from './messages'

/**
 * 섹션 편집 폼의 모델·검증·변경 판정.
 *
 * 검증은 서버 규칙의 선반영이다 — 같은 상한을 화면이 먼저 걸어 저장 왕복 없이 알려 주되,
 * 최종 판정은 서버가 한다. 상한이 언어별로 갈리는 이유는 한글 한 글자가 영문 두 글자쯤의
 * 폭을 차지해 같은 카드 폭을 채우는 글자 수가 다르기 때문이다.
 */

export const TEXT_LIMITS = {
  titleKo: 30,
  titleEn: 60,
  subtitleKo: 60,
  subtitleEn: 120,
  reasonKo: 50,
  reasonEn: 100,
}

export const MAX_SECTIONS = 20
export const MAX_ITEMS = 20
export const SLUG_MAX_LENGTH = 60
const SLUG_PATTERN = /^[a-z0-9]+(-[a-z0-9]+)*$/

export interface SectionFormItem {
  animeId: number
  displayTitle: string
  coverUrl: string | null
  genreCode: string | null
  totalEpisodes: number | null
  isOpened: boolean
  reasonKo: string
  reasonEn: string
}

export interface SectionForm {
  slug: string
  titleKo: string
  titleEn: string
  subtitleKo: string
  subtitleEn: string
  items: SectionFormItem[]
}

export interface SectionFormErrors {
  slug?: string
  titleKo?: string
  titleEn?: string
  subtitleKo?: string
  subtitleEn?: string
  /** 작품 행의 추천 이유 오류 — 키는 `animeId`다. */
  items: Record<number, string>
}

function toItemForm(item: CurationItem): SectionFormItem {
  return {
    animeId: item.animeId,
    displayTitle: item.displayTitle,
    coverUrl: item.coverUrl,
    genreCode: item.genreCode,
    totalEpisodes: item.totalEpisodes,
    isOpened: item.isOpened,
    reasonKo: item.recommendationReason.ko ?? '',
    reasonEn: item.recommendationReason.en ?? '',
  }
}

export function toSectionForm(section: CurationSection): SectionForm {
  return {
    slug: section.slug,
    titleKo: section.title.ko,
    titleEn: section.title.en ?? '',
    subtitleKo: section.subtitle.ko ?? '',
    subtitleEn: section.subtitle.en ?? '',
    items: section.items.map(toItemForm),
  }
}

function trimmedOrNull(value: string) {
  const trimmed = value.trim()
  return trimmed.length > 0 ? trimmed : null
}

export function toSectionRequest(form: SectionForm): CurationSectionRequest {
  return {
    slug: form.slug.trim(),
    title: { ko: form.titleKo.trim(), en: trimmedOrNull(form.titleEn) },
    subtitle: {
      ko: trimmedOrNull(form.subtitleKo),
      en: trimmedOrNull(form.subtitleEn),
    },
    items: form.items.map((item) => ({
      animeId: item.animeId,
      recommendationReason: {
        ko: trimmedOrNull(item.reasonKo),
        en: trimmedOrNull(item.reasonEn),
      },
    })),
  }
}

/**
 * 저장 전 편집 상태를 미리보기가 읽는 섹션 모양으로 되돌린다.
 *
 * 미리보기는 "저장하면 이렇게 나간다"를 보이는 자리라, 아직 폼에만 있는 순서·추가·제거·추천
 * 이유가 그대로 실려야 한다. 저장 본문이 싣지 않는 값(표지·장르·공개 여부)은 폼이 들고 있던
 * 것을 그대로 쓴다 — 그 값들은 편집 대상이 아니라 작품 축에서 따라온 것이다.
 */
export function toPreviewSection(
  section: CurationSection,
  form: SectionForm,
): CurationSection {
  return {
    ...section,
    slug: form.slug,
    title: { ko: form.titleKo, en: trimmedOrNull(form.titleEn) },
    subtitle: {
      ko: trimmedOrNull(form.subtitleKo),
      en: trimmedOrNull(form.subtitleEn),
    },
    items: form.items.map((item, index) => ({
      animeId: item.animeId,
      displayTitle: item.displayTitle,
      coverUrl: item.coverUrl,
      genreCode: item.genreCode,
      totalEpisodes: item.totalEpisodes,
      isOpened: item.isOpened,
      displayOrder: index + 1,
      recommendationReason: {
        ko: trimmedOrNull(item.reasonKo),
        en: trimmedOrNull(item.reasonEn),
      },
    })),
  }
}

/**
 * 다시 읽은 섹션의 작품 축 값(표시명·표지·장르·총 회차·공개 여부)을 폼 항목에 덮는다.
 *
 * 그 값들은 편집 대상이 아니라 서버가 작품 표에서 조립해 내려 주는 것이라, 저장 뒤 재조회가 가져온
 * 값이 폼에 들고 있던 값보다 정확하다 — 검색에서 추가해 표지 없이 들어간 항목도 저장하면 채워진다.
 * 편집 대상(순서·추천 이유·추가·제거)은 건드리지 않고, 섹션에 아직 없는 항목(저장 전 추가)은 그대로
 * 둔다. 바뀐 것이 없으면 같은 폼을 돌려준다.
 */
export function withServerItemValues(
  form: SectionForm,
  section: CurationSection,
): SectionForm {
  const fromServer = new Map(section.items.map((item) => [item.animeId, item]))
  let changed = false
  const items = form.items.map((item) => {
    const server = fromServer.get(item.animeId)
    if (
      !server ||
      (server.displayTitle === item.displayTitle &&
        server.coverUrl === item.coverUrl &&
        server.genreCode === item.genreCode &&
        server.totalEpisodes === item.totalEpisodes &&
        server.isOpened === item.isOpened)
    ) {
      return item
    }
    changed = true
    return {
      ...item,
      displayTitle: server.displayTitle,
      coverUrl: server.coverUrl,
      genreCode: server.genreCode,
      totalEpisodes: server.totalEpisodes,
      isOpened: server.isOpened,
    }
  })
  return changed ? { ...form, items } : form
}

/** 마지막 저장 기준과 다르면 저장하지 않은 편집이 있는 것이다. */
export function isFormDirty(form: SectionForm, baseline: SectionForm) {
  return (
    JSON.stringify(toSectionRequest(form)) !==
    JSON.stringify(toSectionRequest(baseline))
  )
}

function overLimit(label: string, limit: number) {
  return `${label} 길이 상한을 넘었습니다 — ${limit}자 이내로 줄이세요`
}

export function validateSectionForm(form: SectionForm): SectionFormErrors {
  const errors: SectionFormErrors = { items: {} }
  const slug = form.slug.trim()

  if (slug.length === 0) {
    errors.slug = '슬러그를 입력하세요'
  } else if (!SLUG_PATTERN.test(slug)) {
    errors.slug = '슬러그는 소문자·숫자·하이픈만 쓸 수 있습니다'
  } else if (slug.length > SLUG_MAX_LENGTH) {
    errors.slug = overLimit('슬러그', SLUG_MAX_LENGTH)
  }

  if (form.titleKo.trim().length === 0) {
    errors.titleKo = '제목(한국어)을 입력하세요'
  } else if (form.titleKo.length > TEXT_LIMITS.titleKo) {
    errors.titleKo = overLimit('제목(한국어)', TEXT_LIMITS.titleKo)
  }
  if (form.titleEn.length > TEXT_LIMITS.titleEn) {
    errors.titleEn = overLimit('제목(영문)', TEXT_LIMITS.titleEn)
  }
  if (form.subtitleKo.length > TEXT_LIMITS.subtitleKo) {
    errors.subtitleKo = overLimit('보조 문구(한국어)', TEXT_LIMITS.subtitleKo)
  }
  if (form.subtitleEn.length > TEXT_LIMITS.subtitleEn) {
    errors.subtitleEn = overLimit('보조 문구(영문)', TEXT_LIMITS.subtitleEn)
  }

  for (const item of form.items) {
    if (item.reasonKo.length > TEXT_LIMITS.reasonKo) {
      errors.items[item.animeId] = overLimit(
        '추천 이유(한국어)',
        TEXT_LIMITS.reasonKo,
      )
    } else if (item.reasonEn.length > TEXT_LIMITS.reasonEn) {
      errors.items[item.animeId] = overLimit(
        '추천 이유(영문)',
        TEXT_LIMITS.reasonEn,
      )
    }
  }

  return errors
}

export function hasFormError(errors: SectionFormErrors) {
  return (
    Boolean(
      errors.slug ??
      errors.titleKo ??
      errors.titleEn ??
      errors.subtitleKo ??
      errors.subtitleEn,
    ) || Object.keys(errors.items).length > 0
  )
}

export interface AddItemResult {
  items: SectionFormItem[]
  /** 거부 사유 — 값이 있으면 목록은 그대로다. */
  error: string | null
}

/** 같은 작품 재추가와 상한 초과는 거부한다 — 서버가 400으로 거절하는 것과 같은 규칙이다. */
export function addItem(
  items: SectionFormItem[],
  candidate: {
    animeId: number
    displayTitle: string
    isOpened: boolean
    coverUrl: string | null
  },
): AddItemResult {
  if (items.some((item) => item.animeId === candidate.animeId)) {
    return { items, error: CURATION_MESSAGES.duplicateItem }
  }
  if (items.length >= MAX_ITEMS) {
    return { items, error: CURATION_MESSAGES.itemLimit }
  }
  return {
    items: [
      ...items,
      {
        animeId: candidate.animeId,
        displayTitle: candidate.displayTitle,
        coverUrl: candidate.coverUrl,
        genreCode: null,
        totalEpisodes: null,
        isOpened: candidate.isOpened,
        reasonKo: '',
        reasonEn: '',
      },
    ],
    error: null,
  }
}

/** 항목 순서 이동 — 저장에 실어 보내는 배열 순서가 곧 메인 카드 순서다. */
export function moveItem(
  items: SectionFormItem[],
  animeId: number,
  direction: 'up' | 'down',
) {
  const index = items.findIndex((item) => item.animeId === animeId)
  const target = direction === 'up' ? index - 1 : index + 1
  if (index < 0 || target < 0 || target >= items.length) return items

  const next = [...items]
  const [moved] = next.splice(index, 1)
  next.splice(target, 0, moved)
  return next
}

/** 드래그로 놓은 자리에 행을 꽂는다 — 키보드 한 칸 이동과 같은 배열을 만든다. */
export function placeItemAt(
  items: SectionFormItem[],
  animeId: number,
  index: number,
) {
  const without = items.filter((item) => item.animeId !== animeId)
  const moved = items.find((item) => item.animeId === animeId)
  if (!moved) return items

  const position = Math.max(0, Math.min(index, without.length))
  return [...without.slice(0, position), moved, ...without.slice(position)]
}
