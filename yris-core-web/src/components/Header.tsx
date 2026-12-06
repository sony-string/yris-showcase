import { useState } from 'react'
import type { FormEvent, ReactNode } from 'react'
import { useQuery } from '@tanstack/react-query'
import { useNavigate, useRouterState } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { Icon } from '@astryxdesign/core/Icon'
import { discordQueryOptions } from '@/api/discord'
import { eventListQueryOptions } from '@/api/event-list'
import { AccountSlot } from '@/components/AccountSlot'
import { DiscordIcon } from '@/components/DiscordIcon'
import { LanguageSwitcher } from '@/components/LanguageSwitcher'
import { NavigationBar } from '@/components/NavigationBar'
import { Wordmark } from '@/components/Wordmark'
import { track } from '@/lib/analytics'
import { isCowatchEnabled } from '@/lib/cowatch-launch'
import { currentLanguage } from '@/lib/i18n'
import { markHeaderSearch } from '@/lib/search-analytics'
import { readStored, STORAGE_KEYS } from '@/lib/storage'

/**
 * 공통 헤더 — 워드마크·네비·검색 진입점·언어 전환·계정 슬롯 조립(SPEC-FDH-26-shell §3).
 * Figma `Header`(node `17:72`) 정합 — Desktop/Tablet/Mobile 세 변형을 CSS 하나로 잇는다.
 *
 * 시안 실측: 헤더 높이 68(375·768)/82(1440), 좌우 여백 16/48, 컨트롤 높이 44.
 * 네비는 375에서만 햄버거 뒤로 접히고, 검색은 1440에서만 입력 필드(SearchPill)로 펼쳐진다.
 * 시안 폭 375·768·1440은 디자인 타깃이고 CSS 경계는 Tailwind 기본(`md` 768 · `lg` 1024)이다(ARCH §3).
 *
 * 시안의 SearchPill은 클릭 트리거지만 여기서는 **진짜 `<input type="search">`**다
 * (결정 2026-07-25) — 겉모양만 필을 따르고 제출 시점에만 셸이 관여한다.
 */

interface HeaderProps {
  /** 계정 슬롯에 주입할 노드. 미주입이 기본이며 그래도 셸은 완성품이다(§1 FR-5 경계). */
  accountSlot?: ReactNode
}

export function Header({ accountSlot }: HeaderProps) {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const [isMenuOpen, setIsMenuOpen] = useState(false)
  // 로고는 랜딩을 아직 안 본 브라우저만 랜딩으로 보낸다. 경로가 바뀔 때마다 다시 그려 랜딩이 남긴 표시를 읽는다.
  const pathname = useRouterState({
    select: (state) => state.location.pathname,
  })
  const isLandingSeen =
    pathname === '/landing' || readStored(STORAGE_KEYS.landingSeen) !== null
  // 펼친 메뉴는 주소가 바뀌면 접는다 — 메뉴 항목·워드마크·검색·뒤로 가기 어느 길이든 새 페이지를 가리지 않게.
  const [menuPathname, setMenuPathname] = useState(pathname)
  // 렌더 중 갱신: 이전 값에서 파생한 상태.
  if (pathname !== menuPathname) {
    setMenuPathname(pathname)
    setIsMenuOpen(false)
  }
  // 이벤트 목록에 NEW 카드가 있으면 「이벤트」 칸에 N을 단다(#179). 조회 전·실패면 배지 없이 칸만 둔다 —
  // `/event` 목록 화면과 같은 조회라 그 화면에서도 요청은 한 번이다.
  const hasNewEvent = useQuery(eventListQueryOptions()).data?.hasNew === true
  // 디스코드 초대 링크(SPEC-FDH-404). 조회 중·실패·미설정이면 `null`이라 아이콘이 없다. cowatch-api 조회라
  // 같이보기 공개 스위치가 꺼진 배포에서는 묻지 않는다(그 배포는 같이보기 요청을 하나도 내지 않는다).
  const discordInviteUrl =
    useQuery({ ...discordQueryOptions(), enabled: isCowatchEnabled() }).data
      ?.inviteUrl ?? null
  // 접힌 햄버거에는 점을 단다. 펼치면 목록의 「이벤트」 줄이 N을 보이므로 점을 걷는다.
  const hasMenuDot = hasNewEvent && !isMenuOpen

  function handleMenuToggle() {
    setIsMenuOpen((isOpen) => !isOpen)
  }

  // 지금 보고 있는 페이지 항목을 눌러 주소가 그대로여도 접는다.
  function handleMenuItemClick() {
    setIsMenuOpen(false)
  }

  function handleDiscordClick() {
    track('discord_click', { click_from: 'header' })
  }

  function handleSearchSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    // FDH-27이 목록·검색 라우트(/anime)와 ?q= 스키마를 확정해 STUB을 회수했다 — 검색어를
    // 실어 보내고, 착지 화면의 검색 입력에 초점을 요청한다(state.focusSearch · SPEC #42).
    const value = new FormData(event.currentTarget).get('q')
    const q = typeof value === 'string' ? value.trim() : ''
    if (q !== '') markHeaderSearch(q)
    void navigate({
      to: '/anime',
      search: q === '' ? {} : { q },
      state: { focusSearch: true },
    })
  }

  return (
    <header className="border-border bg-surface relative border-b pointer-coarse:group-has-[[data-page=cowatch-chat]]/shell:hidden pointer-coarse:group-has-[[data-page=tier-board]]/shell:hidden">
      <div className="mx-auto flex h-17 max-w-360 items-center justify-between gap-4 px-4 lg:h-20.5 lg:px-12">
        {/* `min-w-0`가 없으면 이 그룹이 내용 폭 아래로 못 줄어들어, 넘치는 만큼 오른쪽 그룹을
            침범한다(flex 항목의 기본 `min-width:auto`). 워드마크 태그라인과 네비 문구는 언어마다
            길이가 달라 넘칠 수 있다 — 태그라인의 노출 경계는 Wordmark가 언어별로 잡는다. */}
        <div className="flex min-w-0 items-center gap-4 md:gap-8 md:[&:lang(en)]:gap-6 xl:[&:lang(en)]:gap-8">
          <button
            type="button"
            aria-label={hasMenuDot ? t('nav.menuNewEvents') : t('nav.menu')}
            aria-expanded={isMenuOpen}
            onClick={handleMenuToggle}
            className="text-primary relative flex size-5 shrink-0 items-center justify-center md:hidden"
          >
            <Icon icon="menu" size="sm" />
            {hasMenuDot && (
              <span
                aria-hidden="true"
                data-testid="menu-new-dot"
                className="bg-list-badge-new absolute -top-0.5 -right-0.5 size-1.75 rounded-full"
              />
            )}
          </button>

          <Wordmark to={isLandingSeen ? '/' : '/landing'} />

          <NavigationBar
            isOpen={isMenuOpen}
            hasNewEvent={hasNewEvent}
            onItemClick={handleMenuItemClick}
          />
        </div>

        {/* 오른쪽 그룹은 `shrink-0` — 검색·언어·계정은 줄어들 여지가 없는 컨트롤이라, 자리가
            모자라면 이쪽이 찌그러지는 대신 왼쪽 그룹이 줄어야 한다. */}
        <div className="flex shrink-0 items-center gap-2 lg:gap-4">
          <form
            role="search"
            onSubmit={handleSearchSubmit}
            className="lg:border-border flex items-center gap-2 lg:h-11 lg:rounded-md lg:border lg:px-4"
          >
            <button
              type="submit"
              aria-label={t('nav.searchSubmit')}
              className="text-primary lg:text-secondary flex size-5 shrink-0 items-center justify-center"
            >
              <Icon icon="search" size="sm" />
            </button>
            <input
              type="search"
              name="q"
              aria-label={t('nav.searchPlaceholder')}
              placeholder={t('nav.searchPlaceholder')}
              // 검색 입력이 펼쳐지는 1024 구간은 가로 예산이 가장 빠듯하다(워드마크 + 네비 +
              // 검색이 한 줄에 다 서야 한다). 시안 폭 176은 1280 이상에서만 주고 그 아래에서는
              // 좁혀 둔다 — 넓히면 네비를 밀어낸다.
              className="text-primary placeholder:text-secondary hidden bg-transparent text-lg outline-none lg:block lg:w-32 xl:w-44"
            />
          </form>

          {/* 디스코드는 사이트 밖 초대 링크라 새 탭으로 연다. 네비 칸이 아니라 아이콘인 것은 가로 예산 때문이고,
              영어에서 빼는 것도 같은 이유다 — 영어 칸 이름이 길어 아이콘 하나로도 1024·1440에서 검색 입력과 겹친다. */}
          {discordInviteUrl !== null && currentLanguage() === 'ko' && (
            <a
              href={discordInviteUrl}
              target="_blank"
              rel="noopener noreferrer"
              aria-label={t('nav.discord')}
              title={t('nav.discord')}
              onClick={handleDiscordClick}
              className="hover:bg-overlay-hover flex size-11 shrink-0 items-center justify-center rounded-lg"
            >
              <Icon icon={DiscordIcon} size="sm" color="primary" />
            </a>
          )}

          <LanguageSwitcher />

          <AccountSlot>{accountSlot}</AccountSlot>
        </div>
      </div>
    </header>
  )
}
