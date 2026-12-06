import { useLayoutEffect } from 'react'
import { useRouterState } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { SUPPORTED_LANGUAGES, normalizeLanguage } from '@/lib/i18n'

/**
 * 화면의 문서 머리 — 제목·설명·검색 노출 표시를 화면마다 정한다.
 *
 * 검색에 내보내는 화면이면 대표 주소(canonical)와 언어판 주소(hreflang `ko`·`en`·`x-default`)를 단다.
 * 언어판은 주소의 `?lang=`이다(첫 진입 주소의 `lang`이 그 탭의 표시 언어가 된다). 검색에서 빼는
 * 화면은 `noindex`만 단다 — 대표 주소를 달면 검색엔진이 그 주소를 따로 찾아가 볼 이유가 생긴다.
 *
 * 레이아웃 효과로 거는 이유: 방문 분석의 페이지 조회가 라우터의 렌더 완료(레이아웃 효과)에서 나가고
 * 그때 문서 제목을 싣는다. 일반 효과로 걸면 조회에 앞 화면의 제목이 실린다.
 *
 * 제목 꼬리의 사이트 이름은 표시 언어를 따른다 — 한국어는 「Yris(이리스)」다. 검색어는 페이지에 실제로
 * 적힌 단어로 연결되므로, 한글 이름으로 찾는 사람에게도 걸리도록 모든 한국어 화면 제목에 싣는다.
 */
export interface DocumentHead {
  /** 화면 제목 — 뒤에 「 | 사이트 이름」이 붙는다. 비우면 사이트 기본 제목이다. */
  title?: string
  /** 비우면 사이트 기본 설명이다. */
  description?: string
  /** 검색에 내보내는 화면인가. */
  isIndexable: boolean
  /** 대표 주소의 경로 — 비우면 지금 경로다. 같은 화면이 여러 경로로 열릴 때만 준다. */
  canonicalPath?: string
  /** 검색엔진용 구조화 데이터(JSON-LD) — 검색에 내보내는 화면에만 싣는다. */
  structuredData?: Record<string, unknown>
}

/** 문서 머리에서 이 훅이 관리하는 요소의 표시 — 화면이 바뀌면 이 표시가 붙은 것만 걷는다. */
const MANAGED_ATTRIBUTE = 'data-yris-head'

export function useDocumentHead(head: DocumentHead | null): void {
  const { t } = useTranslation()
  const currentPathname = useRouterState({
    select: (state) => state.location.pathname,
  })
  const searchStr = useRouterState({
    select: (state) => state.location.searchStr,
  })
  const pathname = head?.canonicalPath ?? currentPathname
  const urlLanguage = normalizeLanguage(
    new URLSearchParams(searchStr).get('lang'),
  )
  const title = head === null ? null : (head.title ?? null)
  const description = head?.description ?? t('meta.siteDescription')
  const siteTitle = t('meta.siteTitle')
  const siteName = t('meta.siteName')
  const structuredData =
    head?.structuredData === undefined
      ? null
      : JSON.stringify(head.structuredData)
  const isIndexable = head?.isIndexable ?? false
  const isActive = head !== null

  useLayoutEffect(() => {
    if (!isActive) return
    document.title = title === null ? siteTitle : `${title} | ${siteName}`
    setMeta('description', description)
    removeManaged()
    if (!isIndexable) {
      appendManaged('meta', { name: 'robots', content: 'noindex' })
      return
    }
    const base = `${window.location.origin}${pathname}`
    appendManaged('link', {
      rel: 'canonical',
      href: urlLanguage === null ? base : `${base}?lang=${urlLanguage}`,
    })
    for (const language of SUPPORTED_LANGUAGES) {
      appendManaged('link', {
        rel: 'alternate',
        hreflang: language,
        href: `${base}?lang=${language}`,
      })
    }
    appendManaged('link', {
      rel: 'alternate',
      hreflang: 'x-default',
      href: base,
    })
    if (structuredData !== null) {
      appendManaged('script', { type: 'application/ld+json' }).textContent =
        structuredData
    }
  }, [
    isActive,
    title,
    siteTitle,
    siteName,
    structuredData,
    description,
    isIndexable,
    pathname,
    urlLanguage,
  ])
}

function setMeta(name: string, content: string) {
  let element = document.head.querySelector<HTMLMetaElement>(
    `meta[name="${name}"]`,
  )
  if (element === null) {
    element = document.createElement('meta')
    element.name = name
    document.head.appendChild(element)
  }
  element.content = content
}

function removeManaged() {
  document.head
    .querySelectorAll(`[${MANAGED_ATTRIBUTE}]`)
    .forEach((element) => element.remove())
}

function appendManaged(
  tag: 'meta' | 'link' | 'script',
  attributes: Record<string, string>,
): HTMLElement {
  const element = document.createElement(tag)
  for (const [name, value] of Object.entries(attributes)) {
    element.setAttribute(name, value)
  }
  element.setAttribute(MANAGED_ATTRIBUTE, '')
  document.head.appendChild(element)
  return element
}
