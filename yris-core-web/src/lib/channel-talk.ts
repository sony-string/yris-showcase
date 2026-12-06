import * as ChannelService from '@channel.io/channel-web-sdk-loader'
import type { AnyRouter } from '@tanstack/react-router'
import { track } from '@/lib/analytics'
import { currentLanguage, i18n } from '@/lib/i18n'
import { isNoTrackTimeZone } from '@/lib/no-track'
import { cleanPageLocation, pageTypeOf } from '@/lib/page-view'
import { useChannelTalkStore } from '@/stores/channel-talk-store'

/** 미뤄 둔 부팅 — 유럽 방문자가 상담 버튼을 처음 누를 때 한 번 부른다. */
let deferredBoot: (() => void) | null = null

/**
 * 채널톡(상담 채팅) 적재 — 플러그인 키가 있는 빌드에서 앱이 뜰 때 한 번 부른다(`main.tsx`).
 *
 * 채널톡 기본 버튼은 숨기고(`hideChannelButtonOnBoot`) 버튼은 `ChannelTalkLauncher`가 그린다. 기본 버튼의
 * 자리는 데스크 설정으로 고정이고 SDK에 옮기는 방법이 없어서, 가이드에서 챗봇 패널·시트가 열릴 때 함께
 * 비켜서지 못한다. 기본 버튼을 숨기면 안 읽은 표시도 사라지므로 그 수를 받아 스토어에 옮긴다.
 *
 * 유럽 방문자(브라우저 시간대가 EU·영국·스위스)는 페이지를 열 때 싣지 않는다. 채널톡은 부팅하는 순간 방문자를
 * 다시 알아보는 값(`ch-veil-id` 쿠키 등)을 남기고 페이지 조회를 보내는데, 이 사이트는 그 지역에서 동의 없이
 * 식별 값을 남기지 않는다(GA 동의 기본값 · 기록 거부 표시와 같은 판정). 버튼은 그대로 서고, 처음 누를 때 싣고
 * 메신저를 연다.
 *
 * 회원 연결(`memberId`)은 하지 않는다 — 모두 익명 방문자로 부팅한다. 회원 ID를 넘기려면 서버가 만든
 * `memberHash`가 함께 가야 남의 ID로 부팅해 그 사람의 상담 내역을 여는 일을 막을 수 있다.
 */
export function startChannelTalk(
  pluginKey: string,
  router: AnyRouter,
): () => void {
  const { setStatus, setBadge, setMessengerOpen } =
    useChannelTalkStore.getState()
  let isLoaded = false
  /** 지금 페이지 — 쿼리를 걷은 주소다. 싣기 전에 지나간 이동은 이 값으로 부팅 때 알린다. */
  let currentPage: string | null = null

  // 단일 페이지 앱이라 SDK가 주소 변화를 스스로 알지 못한다 — 경로가 바뀔 때마다 지금 페이지를 알리고 조회를
  // 남긴다(채널톡 개발 문서의 SPA 안내). 상담 화면에서 상담원이 고객이 보던 페이지를 보는 값이 이것이다.
  // 주소는 GA와 같은 규칙으로 쿼리를 걷어 싣는다 — 검색어가 채널톡에 남지 않는다.
  function reportPage() {
    if (!isLoaded || currentPage === null) return
    ChannelService.setPage(currentPage)
    ChannelService.track('PageView')
  }

  function boot(onBooted?: () => void) {
    isLoaded = true
    ChannelService.loadScript()
    ChannelService.boot(
      {
        pluginKey,
        hideChannelButtonOnBoot: true,
        // 새 사용자에게만 적용된다 — 이미 있는 사용자는 아래 `updateUser`가 맞춘다.
        language: currentLanguage(),
        // 페이지 조회는 `reportPage`가 보낸다. 부팅도 보내게 두면 첫 페이지가 두 번 잡힌다.
        trackDefaultEvent: false,
        // 유입 경로(광고 꼬리표·직전 사이트 주소)는 상담에 쓰지 않으므로 보내지 않는다.
        trackUtmSource: false,
      },
      (error) => {
        if (error !== null) {
          setStatus('off')
          return
        }
        setStatus('booted')
        onBooted?.()
      },
    )
    ChannelService.onBadgeChanged(setBadge)
    // 방문 분석에는 연 화면만 싣는다 — 어느 화면에서 상담을 찾나. 상담 내용은 채널톡에만 남는다.
    ChannelService.onShowMessenger(() => {
      setMessengerOpen(true)
      track('support_chat_open', { page_type: pageTypeOf(router) })
    })
    ChannelService.onHideMessenger(() => setMessengerOpen(false))
    ChannelService.onChatCreated(() => {
      track('support_chat_start', { page_type: pageTypeOf(router) })
    })
    // SDK는 본체가 오기 전에 부른 명령을 쌓아 뒀다가 순서대로 처리한다 — 부팅 다음에 지금 페이지가 간다.
    reportPage()
  }

  if (isNoTrackTimeZone()) {
    setStatus('deferred')
    deferredBoot = () => {
      setStatus('booting')
      boot(ChannelService.showMessenger)
    }
  } else {
    // 부팅에 성공할 때까지 버튼을 세우지 않는다 — 스크립트가 막히면 눌러도 아무 일이 없는 버튼이 남는다.
    boot()
  }

  function syncLanguage() {
    if (isLoaded) ChannelService.updateUser({ language: currentLanguage() })
  }
  i18n.on('languageChanged', syncLanguage)

  let lastPathname: string | null = null
  const unsubscribeRouter = router.subscribe('onResolved', ({ toLocation }) => {
    if (toLocation.pathname === lastPathname) return
    lastPathname = toLocation.pathname
    currentPage = cleanPageLocation(
      new URL(toLocation.href, window.location.origin).href,
    )
    reportPage()
  })

  return () => {
    deferredBoot = null
    i18n.off('languageChanged', syncLanguage)
    unsubscribeRouter()
  }
}

/**
 * 상담 버튼 — 미뤄 둔 부팅이면 싣고 메신저를 열고, 부팅돼 있으면 바로 연다. 닫기는 채널톡 자기 버튼이 한다
 * (메신저가 열린 동안 상담 버튼은 물러선다).
 */
export function openChannelMessenger(): void {
  const { status } = useChannelTalkStore.getState()
  if (status === 'deferred') {
    const run = deferredBoot
    deferredBoot = null
    run?.()
    return
  }
  if (status === 'booted') ChannelService.showMessenger()
}
