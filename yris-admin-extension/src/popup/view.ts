import type { EnabledSwitch } from '@/enabled'

/**
 * 툴바 팝업 (SPEC-FDH-230-ext §3.5, SD-29, SPEC-FDH-409-admin §3.10, cowatch-extension#66) — 켜기·끄기
 * 스위치와 확장 버전.
 *
 * 프레임워크 없이 DOM만 쓴다. `chrome` 전역을 쓰지 않는다 — 입구(`popup.ts`)가 실물 저장소를 넘기고
 * 테스트는 가짜를 넘긴다.
 */

export const POPUP_TEXT = {
  title: 'Yris 어드민',
  tag: 'ADMIN',
  subtitle: '넷플릭스·TVING·쿠팡플레이 수집',
  on: '켜짐',
  off: '꺼짐',
  onStatus: '어드민 화면에서 넷플릭스·TVING·쿠팡플레이를 읽을 수 있어요',
  // 확장 하나가 세 OTT를 읽어 꺼짐 글도 셋을 나열한다(SPEC-FDH-409-admin §3.10, SD-29).
  offStatus: '꺼져 있어요. 넷플릭스·TVING·쿠팡플레이를 읽지 않아요',
  saveFailed: '바꾸지 못했어요. 다시 눌러 주세요',
} as const

export interface PopupOptions {
  readonly enabledSwitch: EnabledSwitch
  readonly version: string
  readonly isDevelopment: boolean
  /** 머리 아이콘 주소(빌드 루트 기준). */
  readonly iconSrc: string
}

/** 팝업을 그리고 저장된 켜짐 여부를 읽어 스위치를 맞춘다. 첫 그림이 끝나면 풀린다. */
export async function renderPopup(
  root: HTMLElement,
  options: PopupOptions,
): Promise<void> {
  const { enabledSwitch } = options
  root.replaceChildren()
  root.className = 'popup'

  const head = element('header', 'head')
  const icon = element('img', 'icon')
  icon.src = options.iconSrc
  icon.alt = ''
  icon.width = 40
  icon.height = 40
  const titles = element('div', 'titles')
  const title = element('p', 'title', POPUP_TEXT.title)
  title.append(' ', element('span', 'tag', POPUP_TEXT.tag))
  titles.append(title, element('p', 'subtitle', POPUP_TEXT.subtitle))
  head.append(icon, titles)

  const toggle = element('button', 'switch')
  toggle.type = 'button'
  toggle.setAttribute('role', 'switch')
  const track = element('span', 'track')
  track.append(element('span', 'thumb'))
  const label = element('span', 'label')
  toggle.append(track, label)

  const status = element('p', 'status')
  status.setAttribute('role', 'status')

  const foot = element(
    'footer',
    'foot',
    `버전 ${options.version}${options.isDevelopment ? ' · 개발' : ''}`,
  )

  root.append(head, toggle, status, foot)

  let enabled = await enabledSwitch.isEnabled()
  const paint = () => {
    toggle.setAttribute('aria-checked', String(enabled))
    toggle.dataset.state = enabled ? 'on' : 'off'
    label.textContent = enabled ? POPUP_TEXT.on : POPUP_TEXT.off
    status.textContent = enabled ? POPUP_TEXT.onStatus : POPUP_TEXT.offStatus
  }
  paint()

  // 다른 팝업 창이 바꿔도 따라간다.
  enabledSwitch.onChange((next) => {
    enabled = next
    paint()
  })

  toggle.addEventListener('click', async () => {
    const next = !enabled
    toggle.disabled = true
    try {
      await enabledSwitch.setEnabled(next)
      enabled = next
      paint()
    } catch {
      status.textContent = POPUP_TEXT.saveFailed
    } finally {
      toggle.disabled = false
    }
  })
}

function element<K extends keyof HTMLElementTagNameMap>(
  tag: K,
  className: string,
  text?: string,
): HTMLElementTagNameMap[K] {
  const node = document.createElement(tag)
  node.className = className
  if (text !== undefined) {
    node.textContent = text
  }
  return node
}
