import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { EmptyState } from '@astryxdesign/core/EmptyState'
import { josa } from 'es-hangul'
import { FrownIcon } from '@/components/CowatchIcons'
import { CowatchLobbyNone } from './-CowatchLobbyNone'

interface CowatchLobbyEmptyProps {
  hasConditions: boolean
  urlTitle: string | undefined
  onConditionsReset: () => void
  onSearchClear: () => void
}

/** 결과 없음의 보조 버튼 — 시안 1d처럼 회색 바탕 위 흰 바탕, 높이 40. 「첫 방 만들기」는 주 버튼이라 따로다. */
const SECONDARY_BUTTON =
  'bg-surface text-primary h-10 rounded-md border-0 px-4 text-[17px] font-medium'

/**
 * 검색·조건 결과 없음(시안 1d) — 제목·설명 모두 14px Medium 보조 글자색, 줄 높이 20. 제목과 설명 사이는 시안 글자 간격(약 20)에 맞춰
 * 안쪽 글 묶음의 기본 간격(8) 위에 설명 위 여백 12를 더한다. 설명은 Astryx가 제목 뒤 `div`로 그린다.
 */
const RESULT_TEXT =
  'gap-3 py-0 [&_div]:max-w-none [&_h2]:text-secondary [&_h2]:text-base [&_h2]:leading-5 [&_h2]:font-medium [&_h2+div]:mt-3 [&_h2+div]:text-base [&_h2+div]:leading-5 [&_h2+div]:font-medium'

/**
 * 로비 빈 상태 — 셋 중 하나다. 조건이 없으면 열린 방이 없다는 안내와 「첫 방 만들기」, 그 아래 방을 열
 * 수 있는 작품 칸({@link CowatchLobbyNone}), 검색어가 있으면 그 검색어로 열린 방이 없다는 안내와 「검색 지우기」(탭·작품이 함께 걸려 있어도),
 * 검색어 없이 탭·작품만 걸려 있으면 조건 결과가 없다는 안내와 「조건 초기화」.
 */
export function CowatchLobbyEmpty({
  hasConditions,
  urlTitle,
  onConditionsReset,
  onSearchClear,
}: CowatchLobbyEmptyProps) {
  const { t } = useTranslation()

  if (!hasConditions) return <CowatchLobbyNone />

  const icon = <FrownIcon className="text-secondary size-8" />
  if (urlTitle !== undefined) {
    return (
      <div data-clarity-mask="true" className="py-8">
        <EmptyState
          className={RESULT_TEXT}
          icon={icon}
          title={t('cowatch.lobby.empty.filteredWithQuery', {
            q: urlTitle,
            ro: josa.pick(urlTitle, '으로/로'),
          })}
          description={t('cowatch.lobby.empty.queryDescription')}
          headingLevel={2}
          actions={
            <Button
              label={t('cowatch.lobby.empty.clearSearch')}
              variant="secondary"
              className={SECONDARY_BUTTON}
              onClick={onSearchClear}
            />
          }
        />
      </div>
    )
  }

  return (
    <div className="py-8">
      <EmptyState
        className={RESULT_TEXT}
        icon={icon}
        title={t('cowatch.lobby.empty.filtered')}
        headingLevel={2}
        actions={
          <Button
            label={t('cowatch.lobby.empty.reset')}
            variant="secondary"
            className={SECONDARY_BUTTON}
            onClick={onConditionsReset}
          />
        }
      />
    </div>
  )
}
