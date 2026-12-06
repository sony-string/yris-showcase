/**
 * 카카오톡 공유 — 카카오 JavaScript SDK를 공유 버튼이 있는 화면에서만 싣고, 누르면 피드 메시지를 보낸다.
 *
 * 키(`__YRIS_KAKAO_JS_KEY__`)가 비면(목 dev·테스트·E2E) 아무것도 싣지 않고 버튼도 숨는다. 동작하려면 카카오 앱에
 * 두 가지가 등록돼 있어야 한다 — 이 페이지의 도메인은 「JavaScript SDK 도메인」에, 메시지 링크가 여는 도메인은
 * 「제품 링크 관리 > 웹 도메인」에.
 *
 * 스크립트는 고정한 버전을 무결성 값(SRI)과 함께 싣는다 — 카카오 CDN의 파일이 바뀌면 브라우저가 실행을 거부한다.
 * 버전을 올리면 카카오 디벨로퍼스 「JavaScript SDK 다운로드」의 SRI 값으로 함께 바꾼다.
 */
const SDK_SRC = 'https://t1.kakaocdn.net/kakao_js_sdk/2.8.3/kakao.min.js'
const SDK_INTEGRITY =
  'sha384-oroumrnFVE0xtgqyDZJARgERibXg2C28380uaUZz2kHDS5CR7tu20eGiOU6GkTpy'

interface KakaoLink {
  webUrl: string
  mobileWebUrl: string
}

/** 피드 메시지 — 그림 한 장, 제목·설명, 버튼(최대 둘). */
export interface KakaoFeed {
  objectType: 'feed'
  content: {
    title: string
    description: string
    imageUrl: string
    imageWidth: number
    imageHeight: number
    link: KakaoLink
  }
  buttons: { title: string; link: KakaoLink }[]
}

interface KakaoSdk {
  init: (key: string) => void
  isInitialized: () => boolean
  Share: { sendDefault: (feed: KakaoFeed) => void }
}

declare global {
  interface Window {
    Kakao?: KakaoSdk
  }
}

let loading: Promise<KakaoSdk | null> | null = null

export function isKakaoShareEnabled(): boolean {
  return __YRIS_KAKAO_JS_KEY__ !== ''
}

/**
 * SDK를 한 번만 싣고 초기화한다. 공유 버튼이 뜰 때 미리 불러 둔다 — 누른 뒤에 받기 시작하면 휴대폰에서 카카오톡을
 * 여는 동작이 사용자 클릭과 떨어져 막힐 수 있다. 못 받으면 `null`이고 다음 호출에서 다시 시도한다.
 */
export function loadKakaoSdk(): Promise<KakaoSdk | null> {
  if (!isKakaoShareEnabled()) return Promise.resolve(null)
  loading ??= new Promise((resolve) => {
    const ready = () => {
      const kakao = window.Kakao
      if (kakao === undefined) {
        loading = null
        resolve(null)
        return
      }
      if (!kakao.isInitialized()) kakao.init(__YRIS_KAKAO_JS_KEY__)
      resolve(kakao)
    }
    if (window.Kakao !== undefined) {
      ready()
      return
    }
    const script = document.createElement('script')
    script.src = SDK_SRC
    script.integrity = SDK_INTEGRITY
    script.crossOrigin = 'anonymous'
    script.async = true
    script.onload = ready
    script.onerror = () => {
      loading = null
      resolve(null)
    }
    document.head.appendChild(script)
  })
  return loading
}

/** 카카오 공식 카카오톡 공유 아이콘 — 카카오 디벨로퍼스 「리소스 다운로드 > 카카오톡」의 원본 그대로(변형 금지). */
export const KAKAO_SHARE_ICON_SRC = '/images/share/kakaotalk-sharing.svg'

/** 사이트 기본 미리보기 그림(`public/og-image.jpg`) — `index.html`의 `og:image`와 같은 파일이다. */
const SITE_IMAGE = {
  url: 'https://yris.live/og-image.jpg',
  width: 1200,
  height: 630,
} as const

interface SiteImageFeedInput {
  title: string
  description: string
  /** 그림·제목을 누르면 여는 주소. */
  url: string
  /** 버튼 — 최대 둘. */
  buttons: readonly { title: string; url: string }[]
}

/**
 * 사이트 기본 그림을 쓰는 피드 메시지 — 학생회·쿠루미 이벤트가 쓴다. 그림은 모든 메시지가 같고 어떤 이벤트·결과인지는
 * 제목·설명 글로 드러낸다.
 */
export function siteImageFeed({
  title,
  description,
  url,
  buttons,
}: SiteImageFeedInput): KakaoFeed {
  return {
    objectType: 'feed',
    content: {
      title,
      description,
      imageUrl: SITE_IMAGE.url,
      imageWidth: SITE_IMAGE.width,
      imageHeight: SITE_IMAGE.height,
      link: { webUrl: url, mobileWebUrl: url },
    },
    buttons: buttons.map((button) => ({
      title: button.title,
      link: { webUrl: button.url, mobileWebUrl: button.url },
    })),
  }
}

/** 피드 메시지를 보낸다(휴대폰은 카카오톡 앱, PC는 카카오 웹 공유 창). SDK가 준비되지 않았으면 `false`. */
export async function sendKakaoFeed(feed: KakaoFeed): Promise<boolean> {
  const kakao = await loadKakaoSdk()
  if (kakao === null) return false
  kakao.Share.sendDefault(feed)
  return true
}
