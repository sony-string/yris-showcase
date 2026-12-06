import { useContext, type ReactNode } from 'react'
import { CurrentAnimeContext } from '@/blocks/current-anime'
import type { LinkKind, Provider } from '@/blocks/music-links'
import { track } from '@/lib/analytics'

/**
 * 삽입곡 외부 링크 버튼의 공통 래퍼 (SPEC-FDH-149-web §3 · ARCH-FDH-149 §6 D-3).
 *
 * 두 버튼(Spotify·YouTube)에 같은 것만 여기 있다 — 새 탭 앵커(FR-8), 완성된 접근성 이름(FR-9),
 * 검색 URL 로고 토글(FR-10), 최소 크기·여백을 담는 테두리·배경(FR-6·FR-11). 로고·문구·목적지는
 * 각 버튼이 넘긴다. 앱에서 열리는 것은 OS 앱 링크 몫이다(ARCH §6 D-6) — 클릭 핸들러는 방문 분석의
 * 클릭 기록만 하고 이동을 막거나 바꾸지 않는다. 가운데 버튼 클릭(새 탭)도 세려고 `onAuxClick`을 함께 단다.
 *
 * 여백: 상하 12px(py-3)·좌우 16px(px-4)·로고-문구 사이 12px(gap-3) — Spotify 아이콘 높이(24px)의 절반과 YouTube 아이콘 안
 * 삼각형 크기를 함께 넘는다. 높이 44px 이상(min-h-11)은 터치 표적.
 */

/**
 * 검색 URL 버튼의 로고 표시 스위치 (FR-10 · ARCH-FDH-149 §6 D-5 · 장부 SD-2 회수 수단).
 *
 * 각 사가 검색 결과 페이지로 가는 버튼의 로고 사용을 고쳐 달라고 요청하면 이 값을 `false`로 바꾸는
 * 커밋 하나로 대응한다 — 승인 링크 버튼은 영향받지 않는다. 한 사만 요청해도 두 검색 URL 버튼의
 * 로고를 함께 끈다(두 버튼이 같은 모양을 유지한다 — SD-2).
 */
export const SEARCH_LINK_LOGO_ENABLED = true

interface MusicLinkButtonProps {
  provider: Provider
  /** 계약 URL 그대로 — 승인 링크 또는 fallback 검색 URL. */
  href: string
  linkKind: LinkKind
  /** 완성된 접근성 이름 — 플랫폼 동사구 + 곡명(NFR-1). */
  ariaLabel: string
  /** `<img alt="">` — 검색 URL이고 스위치가 꺼져 있으면 그리지 않는다. */
  logo: ReactNode
  /** 가시 문구. */
  children: ReactNode
  /** 테스트가 꺼진 분기를 단언하기 위한 자리 — 운영 코드는 넘기지 않는다. */
  searchLogoEnabled?: boolean
}

export function MusicLinkButton({
  provider,
  href,
  linkKind,
  ariaLabel,
  logo,
  children,
  searchLogoEnabled = SEARCH_LINK_LOGO_ENABLED,
}: MusicLinkButtonProps) {
  const animeId = useContext(CurrentAnimeContext)
  const showLogo = linkKind === 'approved' || searchLogoEnabled

  function handleLinkOpen() {
    track('song_link_click', {
      anime_id: animeId ?? undefined,
      link_provider: provider,
      link_kind: linkKind,
    })
  }

  return (
    <a
      href={href}
      target="_blank"
      rel="noopener noreferrer"
      aria-label={ariaLabel}
      onClick={handleLinkOpen}
      onAuxClick={handleLinkOpen}
      className="border-border bg-surface text-primary hover:bg-overlay-hover inline-flex min-h-11 items-center gap-3 rounded-xl border px-4 py-3 text-sm font-bold"
    >
      {showLogo ? logo : null}
      <span>{children}</span>
    </a>
  )
}
