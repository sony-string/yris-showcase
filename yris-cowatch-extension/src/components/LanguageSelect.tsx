import { useTranslation } from 'react-i18next'
import checkIcon from '@/components/chat/check.svg'
import globeIcon from '@/components/chat/globe.svg'
import { ChevronDownIcon } from '@/components/chatbot/ChatIcons'
import { useLanguage } from '@/hooks/use-language'
import { useListbox } from '@/hooks/use-listbox'
import { SUPPORTED_LANGUAGES, type Language } from '@/lib/i18n'

/** 항목 이름은 번역하지 않는다(SPEC §3.5). */
const LANGUAGE_NAMES: Record<Language, string> = {
  ko: '한국어',
  en: 'English',
}

/**
 * 패널 언어 선택란(SD-16 · Figma `FDH240/LanguageRow` · `FDH240/LanguageMenu` · `FDH240/LanguageOption`) —
 * 채팅 설정 패널의 「다크 모드」 아래 줄이다. 줄을 누르면 설정 패널 아래에 언어 목록이 뜬다. 네이티브
 * `<select>`를 쓰지 않는 까닭과 열고 닫는 규칙은 `useListbox`에 있다.
 */
export function LanguageSelect() {
  const { t } = useTranslation()
  const { language, setLanguage } = useLanguage()
  const listbox = useListbox()

  function handleSelect(next: Language) {
    listbox.close()
    if (next !== language) void setLanguage(next)
  }

  return (
    // 뿌리에 `relative`를 두지 않는다 — 목록이 설정 패널(가장 가까운 위치 지정 조상)에 붙어, 아래에 줄이
    // 더 있어도(약관 링크 줄) 패널 아래에 뜬다.
    <div {...listbox.rootProps}>
      <button
        {...listbox.triggerProps}
        aria-label={`${t('panel.header.language')}: ${LANGUAGE_NAMES[language]}`}
        className={`text-primary hover:bg-hover flex w-full items-center gap-2.5 rounded-[8px] px-2.5 py-2 text-left text-[13.5px] leading-[1.3] font-medium ${listbox.open ? 'bg-hover' : ''}`}
      >
        <span
          aria-hidden="true"
          className="bg-secondary size-3.5 shrink-0 [mask-size:100%_100%]"
          style={{ maskImage: `url("${globeIcon}")` }}
        />
        <span className="min-w-0 flex-1 truncate">
          {LANGUAGE_NAMES[language]}
        </span>
        <ChevronDownIcon
          className={`text-secondary size-3 shrink-0 ${listbox.open ? 'rotate-180' : ''}`}
        />
      </button>
      {listbox.open && (
        <div
          {...listbox.listProps}
          aria-label={t('panel.header.language')}
          // 설정 패널의 테두리 1px만큼 넓혀 패널과 같은 폭으로 두고, 패널 아래 4px 띄운다(5px = 테두리 1px + 4px).
          // 안쪽 치수도 패널과 같아 체크가 지구본 아래, 이름이 줄의 글자 아래에 선다.
          className="bg-elevated border-border-elevated absolute -inset-x-px top-[calc(100%+5px)] z-10 flex flex-col rounded-[12px] border p-1.5 shadow-[0_1px_0_rgba(0,0,0,0.04),0_10px_15px_rgba(0,0,0,0.13)]"
        >
          {SUPPORTED_LANGUAGES.map((supported) => {
            const selected = supported === language
            return (
              <button
                key={supported}
                type="button"
                role="option"
                aria-selected={selected}
                onClick={() => handleSelect(supported)}
                className="text-primary hover:bg-hover focus-visible:bg-hover flex w-full items-center gap-2.5 rounded-[8px] px-2.5 py-2 text-left text-[13.5px] leading-[1.3] font-medium focus-visible:outline-none"
              >
                {/* 체크 자리는 고르지 않은 항목에도 남긴다 — 이름들이 한 줄로 선다. */}
                <span
                  aria-hidden="true"
                  className={`bg-primary size-3.5 shrink-0 [mask-size:100%_100%] ${selected ? '' : 'invisible'}`}
                  style={{ maskImage: `url("${checkIcon}")` }}
                />
                {LANGUAGE_NAMES[supported]}
              </button>
            )
          })}
        </div>
      )}
    </div>
  )
}
