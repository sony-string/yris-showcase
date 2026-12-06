/**
 * PC 채팅 화면의 채팅 띄우기(SPEC-FDH-344-popout §3.1) — PiP 창(Document Picture-in-Picture)·새 창을 열고, 원래
 * 탭의 스타일시트와 `<html>` 속성을 그 문서에 옮긴다. 원래 탭이 연결과 화면 상태를 갖고, 띄운 창에는 React
 * 포털로 같은 화면만 그린다(ARCH-FDH-344 LD-4).
 */

export type PopoutKind = 'pip' | 'window'

/** Document Picture-in-Picture API — 파이어폭스 151 이상에 있고 사파리에는 없다(TypeScript DOM 타입에 아직 없다). */
interface DocumentPictureInPicture {
  requestWindow(options: { width: number; height: number }): Promise<Window>
}

declare global {
  interface Window {
    documentPictureInPicture?: DocumentPictureInPicture
  }
}

/** 시안 PcPip 창의 내용 크기. */
export const PIP_WINDOW_SIZE = { width: 360, height: 568 } as const

/** 시안 PcWindow 창의 내용 크기. */
export const POPUP_WINDOW_FEATURES = 'popup,width=368,height=820'

export function canOpenPip(): boolean {
  return window.documentPictureInPicture !== undefined
}

/**
 * 띄운 창을 연다 — 브라우저는 사용자 클릭 안에서만 열어 주므로 클릭 처리기에서 다른 `await`보다 먼저 부른다.
 * 열지 못하면(PiP 거절·팝업 차단) `null`.
 *
 * 새 창의 빈 문서는 doctype이 없어 쿼크 모드다. 사파리는 쿼크 모드에서 높이가 auto인 블록 안의 `height: 100%`를
 * 바깥 flex 열에 맞춰, 채팅 화면이 머리줄 높이만큼 길어지고 입력 영역이 창 밖으로 밀린다. 그래서 원래 탭과 같은
 * 표준 모드 문서로 다시 쓴다(SPEC-FDH-344-popout §3.1). 다시 쓰면 그 창에 건 처리기가 지워지므로 연 직후에 한다.
 */
export async function openPopout(kind: PopoutKind): Promise<Window | null> {
  if (kind === 'window') {
    const popup = window.open('', '_blank', POPUP_WINDOW_FEATURES)
    if (popup !== null) {
      popup.document.open()
      popup.document.write(
        '<!doctype html><html><head></head><body></body></html>',
      )
      popup.document.close()
    }
    return popup
  }
  try {
    return (
      (await window.documentPictureInPicture?.requestWindow(PIP_WINDOW_SIZE)) ??
      null
    )
  } catch {
    return null
  }
}

/**
 * 원래 탭의 스타일시트를 차례로 띄운 창 문서에 옮긴다 — 규칙을 읽을 수 있으면 `<style>`로, 읽을 수 없으면(다른
 * 오리진이라 예외) 같은 주소의 `<link>`로. 웹 스타일은 `src/styles.css` 한 벌이라 열 때 한 번이면 된다.
 * `<html>`의 `lang`·`data-theme`도 옮긴다(테마가 바뀌면 화면이 다시 건다). `title`이 있으면 창 제목으로 둔다.
 */
export function preparePopoutDocument(
  popup: Window,
  title: string | null,
): void {
  const target = popup.document
  for (const sheet of Array.from(document.styleSheets)) {
    try {
      const style = target.createElement('style')
      style.textContent = Array.from(
        sheet.cssRules,
        (rule) => rule.cssText,
      ).join('\n')
      target.head.append(style)
    } catch {
      if (!sheet.href) continue
      const link = target.createElement('link')
      link.rel = 'stylesheet'
      link.href = sheet.href
      target.head.append(link)
    }
  }
  const { lang, dataset } = document.documentElement
  target.documentElement.lang = lang
  if (dataset.theme !== undefined) {
    target.documentElement.dataset.theme = dataset.theme
  }
  if (title !== null) target.title = title
}

/** 띄운 창 문서의 `data-theme`을 원래 탭 테마에 맞춘다. */
export function applyPopoutTheme(popup: Window, theme: string): void {
  popup.document.documentElement.dataset.theme = theme
}

/** 띄운 창을 닫는다 — 이미 닫혔으면 아무것도 하지 않는다. */
export function closePopout(popup: Window): void {
  if (!popup.closed) popup.close()
}
