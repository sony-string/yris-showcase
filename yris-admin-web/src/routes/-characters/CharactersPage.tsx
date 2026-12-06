import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { charactersQueryOptions } from '@/api/characters'
import { AreaError } from '@/components/AreaError'
import { workspaceTabLabel } from '@/lib/workspace-tabs'
import { CharacterFilters } from './CharacterFilters'
import { CharacterNotices } from './CharacterNotices'
import { CharacterTable } from './CharacterTable'
import { DialogHost } from './DialogHost'
import type { OpenDialog } from './DialogHost'
import { CHARACTER_MESSAGES } from './messages'
import { countBySignal, countPendingDecisions, narrowCharacters } from './rules'
import type { CharacterFilterState } from './rules'

const SECTION_TITLE = workspaceTabLabel('/anime/$animeId/characters')

interface CharactersPageProps {
  animeId: number
  search: CharacterFilterState
  onSearchChange: (
    next: Partial<CharacterFilterState>,
    replace: boolean,
  ) => void
}

/** 등장인물 탭 — 머리는 늘 서고, 아래 영역만 조회 상태를 따른다(조회가 실패해도 탭바·머리는 그대로다). */
export function CharactersPage(props: CharactersPageProps) {
  return (
    <section aria-label={SECTION_TITLE} className="flex flex-col gap-4">
      <h2 className="text-primary text-[22px] font-bold">{SECTION_TITLE}</h2>
      <CharactersContent {...props} />
    </section>
  )
}

/**
 * 안내 띠 · 좁히기 · 인물 표 · 결정 대화 상자를 배치한다.
 *
 * 좁히기·칩 계수가 전부 이미 받은 목록 위의 계산이라 좁혀도 네트워크가 돌지 않는다. 펼친 행(대표 엔티티 id
 * 하나)과 열린 대화 상자(종류 + 대상)는 화면 상태다. 펼침은 지금 목록에 있는 행에만 서므로, 다시 읽은
 * 목록에서 그 행이 사라지면(다른 어드민의 묶기가 반영됨) 저절로 닫힌다.
 */
function CharactersContent({
  animeId,
  search,
  onSearchChange,
}: CharactersPageProps) {
  const list = useQuery(charactersQueryOptions(animeId))
  const [expandedId, setExpandedId] = useState<string | null>(null)
  const [dialog, setDialog] = useState<OpenDialog | null>(null)

  if (list.isPending) {
    return (
      <p className="text-secondary text-[13px]">{CHARACTER_MESSAGES.loading}</p>
    )
  }
  if (!list.data) {
    return (
      <AreaError
        area={SECTION_TITLE}
        message={CHARACTER_MESSAGES.loadFailed}
        onRetry={() => {
          void list.refetch()
        }}
      />
    )
  }

  const data = list.data

  return (
    <>
      <CharacterNotices
        animeId={animeId}
        observedAt={data.observedAt}
        pendingCount={countPendingDecisions(data)}
      />
      <CharacterFilters
        filter={search}
        counts={countBySignal(data, search)}
        onChange={onSearchChange}
      />
      <CharacterTable
        list={data}
        rows={narrowCharacters(data, search)}
        expandedId={expandedId}
        onToggle={(rootEntityId) =>
          setExpandedId((current) =>
            current === rootEntityId ? null : rootEntityId,
          )
        }
        onOpenDialog={setDialog}
        onResetFilters={() =>
          onSearchChange({ q: '', signal: 'all', pending: false }, false)
        }
      />
      {dialog && (
        <DialogHost
          animeId={animeId}
          list={data}
          dialog={dialog}
          onClose={() => setDialog(null)}
        />
      )}
    </>
  )
}
