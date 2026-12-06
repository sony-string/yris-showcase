import { useState } from 'react'
import { useMutation } from '@tanstack/react-query'
import { saveSong } from '@/api/song-links'
import type { SongRow } from '@/schemas/song-links'
import { OUTLINE_BUTTON, SOLID_BUTTON, TEXT_INPUT } from './controls'
import { SONG_KINDS, SONG_MESSAGES, describeWriteFailure } from './messages'
import { useSongLinksRefresh } from './use-song-links-refresh'

interface SongFormProps {
  animeId: string
  /** 초기값의 원천 — 수정(등록 실패 항목 포함)은 그 행, 직접 등록은 `null`이다. 같은 폼을 쓴다(FR-2·3). */
  song: SongRow | null
  onClose: () => void
}

/**
 * 곡 편집 폼 — 수정(등록 실패 항목 포함)·직접 등록 겸용. 서버가 (작품, 곡명) upsert 한 호출로 받는다.
 *
 * **회차 범위의 형태를 저장 전에 검증하지 않는다** — 최종 검증은 계약 SQL이고, 409
 * `contract-rejected`의 계약 예외 메시지(받는 형태 안내 포함)를 입력칸 자리에 보인다. 형태
 * 규칙 사본을 화면까지 세 벌로 만들지 않는다(ARCH §6 LD-4).
 *
 * 저장이 성공하면 **즉시 반영**임을 보이고 목록을 무효화한다(SD-11 곡 층). 맞는 값이 없으면
 * 닫는 것으로 끝낸다 — 항목은 목록에 그대로 남는다(US-1.5).
 */
export function SongForm({ animeId, song, onClose }: SongFormProps) {
  const refresh = useSongLinksRefresh(animeId)
  const [title, setTitle] = useState(song?.title ?? '')
  const [artist, setArtist] = useState(song?.artist ?? '')
  const [kind, setKind] = useState(
    SONG_KINDS.some((option) => option.value === song?.kind)
      ? (song?.kind ?? 'OP')
      : 'OP',
  )
  const [episodeRange, setEpisodeRange] = useState(song?.episodeRange ?? '')
  const [notice, setNotice] = useState<string | null>(null)

  const save = useMutation({
    mutationFn: () => saveSong(animeId, { title, artist, kind, episodeRange }),
    onSuccess: () => {
      // 실패 항목이 곡 행으로 바뀌고 자리 2개가 서는 것이 이 재조회로 나타난다(US-1.2).
      setNotice(SONG_MESSAGES.songSaved)
      refresh()
    },
    onError: (error) => {
      if (describeWriteFailure(error).stale) setNotice(null)
    },
  })

  const failure = save.error ? describeWriteFailure(save.error) : null
  const isBlank = title.trim() === ''

  return (
    <section
      aria-label="곡 편집"
      className="border-border bg-muted flex flex-col gap-3 rounded-lg border p-4"
    >
      <div className="flex flex-wrap items-end gap-3">
        <label className="flex flex-col gap-1 text-[12px]">
          <span className="text-secondary">곡명</span>
          <input
            className={`${TEXT_INPUT} w-[220px]`}
            value={title}
            onChange={(event) => setTitle(event.target.value)}
          />
        </label>
        <label className="flex flex-col gap-1 text-[12px]">
          <span className="text-secondary">가수</span>
          <input
            className={`${TEXT_INPUT} w-[180px]`}
            value={artist}
            onChange={(event) => setArtist(event.target.value)}
          />
        </label>
        <label className="flex flex-col gap-1 text-[12px]">
          <span className="text-secondary">종류</span>
          <select
            className={TEXT_INPUT}
            value={kind}
            onChange={(event) => setKind(event.target.value)}
          >
            {SONG_KINDS.map((option) => (
              <option key={option.value} value={option.value}>
                {option.label}
              </option>
            ))}
          </select>
        </label>
        <label className="flex flex-col gap-1 text-[12px]">
          <span className="text-secondary">회차 범위</span>
          <input
            className={`${TEXT_INPUT} w-[180px]`}
            value={episodeRange}
            onChange={(event) => setEpisodeRange(event.target.value)}
          />
        </label>
        <button
          type="button"
          className={SOLID_BUTTON}
          disabled={isBlank || save.isPending}
          onClick={() => save.mutate()}
        >
          저장 — 즉시 반영
        </button>
        <button type="button" className={OUTLINE_BUTTON} onClick={onClose}>
          닫기
        </button>
      </div>

      {/* 형태 힌트는 상시다 — 거부를 받은 뒤에야 형태를 아는 왕복을 줄인다(US-1.4). */}
      <p className="text-secondary text-[12px]">
        {SONG_MESSAGES.episodeRangeHint}
      </p>

      {notice && (
        <p role="status" className="text-primary text-[12px] font-bold">
          {notice}
        </p>
      )}

      {/* 계약 거부의 문면(받는 형태 안내)이 그대로 입력칸 자리에 선다 — 재시도 수단은 없다. */}
      {failure && (
        <p role="alert" className="text-brand-coral text-[12px]">
          {failure.message}
        </p>
      )}
    </section>
  )
}
