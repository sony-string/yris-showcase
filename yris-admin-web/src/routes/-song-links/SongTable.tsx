import { Fragment, useState } from 'react'
import type { SongRow } from '@/schemas/song-links'
import { SlotPanel } from './SlotPanel'
import { ALERT_BADGE, BADGE, OUTLINE_BUTTON } from './controls'
import {
  candidateLinks,
  isAwaitingRecollection,
  isSlotInUse,
  isSlotPending,
  isSlotRemoved,
  isSlotVerifyDue,
} from './filters'
import type { SongSlot } from '@/schemas/song-links'
import {
  SONG_MESSAGES,
  describeIssue,
  describeKind,
  describeOrdinalSpan,
} from './messages'

interface SongTableProps {
  animeId: string
  /** 이미 좁혀진 행. 서버가 확정한 순서 그대로이며 화면이 다시 정렬하지 않는다. */
  rows: SongRow[]
  /** 좁히기 전 전량 건수 — 빈 화면의 문면을 가르는 값이다. */
  totalCount: number
  /** 작품 단위 플랫폼 강등 신호 — Spotify 자리 수기 모드 안내의 재료다. */
  degraded: boolean
  onEdit: (song: SongRow) => void
}

/** 마지막 열은 조작 자리라 머리글이 없다. */
const COLUMNS = [
  { label: '곡명', width: 'w-[200px]' },
  { label: '가수', width: 'w-[150px]' },
  { label: '종류', width: 'w-[90px]' },
  { label: '회차 범위', width: 'w-[190px]' },
  { label: '등록 방식', width: 'w-[90px]' },
  { label: '자리', width: '' },
  { label: '', width: 'w-[170px]' },
]

/** 자리 배지 요약 — 판정 규칙 한 벌(§3 표)에서 나온 상태를 접은 표기다. */
function slotBadge(slot: SongSlot) {
  if (isSlotPending(slot)) return SONG_MESSAGES.pendingBadge
  if (isSlotInUse(slot)) return SONG_MESSAGES.inUseBadge
  if (isSlotRemoved(slot)) return SONG_MESSAGES.removedBadge
  return `링크 없음 · 후보 ${candidateLinks(slot).length}`
}

/**
 * 곡 표 — 행 하나 = 곡 하나이고 자리 2개(YouTube·Spotify)가 그 안에 선다(SD-3).
 *
 * 등록 실패 항목은 자리 없이 사유만 싣고 같은 수정 폼으로 잇는다. 펼침 상태는 화면 상태라 이
 * 표가 든다 — 서버 상태가 아니다.
 */
export function SongTable({
  animeId,
  rows,
  totalCount,
  degraded,
  onEdit,
}: SongTableProps) {
  const [openTitle, setOpenTitle] = useState<string | null>(null)

  if (totalCount === 0) {
    return <EmptyState message={SONG_MESSAGES.emptySongs} />
  }
  if (rows.length === 0) {
    return <EmptyState message={SONG_MESSAGES.emptyFiltered} />
  }

  return (
    // 고정폭 열 합이 890px라 좁은 창에서는 남는 「자리」 열이 짜부된다 — 표를 줄이지 않고
    // 가로 스크롤로 지킨다(전역 규칙 — 표는 자기 컨테이너 안에서 스크롤).
    <div className="overflow-x-auto">
      <table
        aria-label="삽입곡 목록"
        className="w-full min-w-[1200px] table-fixed border-collapse"
      >
        <thead>
          <tr className="bg-muted border-border text-secondary border-t text-left text-[11px]">
            {COLUMNS.map((column, index) => (
              <th
                key={column.label === '' ? `actions-${index}` : column.label}
                scope="col"
                className={`${column.width} px-[14px] py-[9px] font-medium ${index === 0 ? 'pl-[22px]' : ''}`}
              >
                {column.label}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {rows.map((song) => (
            <Fragment key={`${song.title}:${song.kind}:${song.episodeRange}`}>
              <tr className="border-border border-t text-[12.5px]">
                <td className="text-primary px-[14px] py-[10px] pl-[22px] font-bold break-all">
                  {song.title}
                </td>
                <td className="text-secondary px-[14px] py-[10px]">
                  {song.artist}
                </td>
                {/* 모르는 종류값은 원값 그대로 — 계약에 값이 늘어도 목록이 무너지지 않는다. */}
                <td className="text-secondary px-[14px] py-[10px]">
                  {describeKind(song.kind)}
                </td>
                {/* 수집 원 표기와 저장값 나란히 — 파싱 결과를 눈으로 대조하는 두 축이다. */}
                <td className="text-secondary px-[14px] py-[10px]">
                  {song.episodeRange}
                  {describeOrdinalSpan(song) && (
                    <span className="text-primary ml-2">
                      {describeOrdinalSpan(song)}
                    </span>
                  )}
                </td>
                <td className="px-[14px] py-[10px]">
                  {song.provenance === 'manual' ? (
                    <span className={BADGE}>
                      {SONG_MESSAGES.manualProvenance}
                    </span>
                  ) : (
                    <span className="text-secondary">{song.provenance}</span>
                  )}
                </td>
                <td className="px-[14px] py-[10px]">
                  {song.issue !== null ? (
                    <span className={ALERT_BADGE}>
                      등록 실패 — {describeIssue(song.issue)}
                    </span>
                  ) : song.slots ? (
                    <span className="flex flex-wrap gap-2">
                      <span className={BADGE}>
                        YouTube · {slotBadge(song.slots.youtube)}
                      </span>
                      <span className={BADGE}>
                        Spotify · {slotBadge(song.slots.spotify)}
                      </span>
                      {isAwaitingRecollection(song) && (
                        <span className={BADGE}>재수집 대기</span>
                      )}
                      {(isSlotVerifyDue(song.slots.youtube) ||
                        isSlotVerifyDue(song.slots.spotify)) && (
                        <span className={ALERT_BADGE}>
                          {SONG_MESSAGES.verifyDueBadge}
                        </span>
                      )}
                    </span>
                  ) : null}
                </td>
                <td className="px-[14px] py-[10px]">
                  <span className="flex justify-end gap-2">
                    {song.issue !== null ? (
                      <button
                        type="button"
                        className={OUTLINE_BUTTON}
                        onClick={() => onEdit(song)}
                      >
                        수정
                      </button>
                    ) : (
                      <>
                        <button
                          type="button"
                          className={OUTLINE_BUTTON}
                          onClick={() => onEdit(song)}
                        >
                          수정
                        </button>
                        <button
                          type="button"
                          className={OUTLINE_BUTTON}
                          aria-expanded={openTitle === song.title}
                          onClick={() =>
                            setOpenTitle(
                              openTitle === song.title ? null : song.title,
                            )
                          }
                        >
                          {openTitle === song.title ? '접기' : '펼치기'}
                        </button>
                      </>
                    )}
                  </span>
                </td>
              </tr>
              {openTitle === song.title && song.slots && (
                <tr className="border-border border-t">
                  <td colSpan={COLUMNS.length} className="px-[22px] py-4">
                    <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
                      <SlotPanel
                        animeId={animeId}
                        song={song}
                        platform="youtube"
                        slot={song.slots.youtube}
                        degraded={degraded}
                      />
                      <SlotPanel
                        animeId={animeId}
                        song={song}
                        platform="spotify"
                        slot={song.slots.spotify}
                        degraded={degraded}
                      />
                    </div>
                  </td>
                </tr>
              )}
            </Fragment>
          ))}
        </tbody>
      </table>
    </div>
  )
}

function EmptyState({ message }: { message: string }) {
  return (
    <p
      role="status"
      className="border-border text-secondary border-t py-10 text-center text-[13px]"
    >
      {message}
    </p>
  )
}
