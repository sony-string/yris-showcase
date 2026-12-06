import { createEnabledSwitch } from '@/enabled'
import { EXTENSION_VERSION, iconPath } from '@/manifest'
import { renderPopup } from './view'
import './popup.css'

/** 툴바 팝업 입구 (SPEC-FDH-230-ext §3.5) — 실물 `chrome`을 꽂는다. */
const root = document.getElementById('app')
if (root !== null) {
  void renderPopup(root, {
    enabledSwitch: createEnabledSwitch({
      storage: chrome.storage.local,
      onChanged: chrome.storage.onChanged,
      badge: chrome.action,
    }),
    version: EXTENSION_VERSION,
    isDevelopment: __YRIS_EXTENSION_MODE__ === 'development',
    iconSrc: iconPath(48),
  })
}
