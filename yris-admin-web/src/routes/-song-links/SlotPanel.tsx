import { useState } from 'react'
import { useMutation } from '@tanstack/react-query'
import {
  approveSongLink,
  cancelSlotJudgments,
  recordSongLinkVerification,
  registerManualSongLink,
  rejectSongLink,
} from '@/api/song-links'
import { useConfirm } from '@/components/confirm/use-confirm'
import type { SongRow, SongSlot } from '@/schemas/song-links'
import {
  ALERT_BADGE,
  BADGE,
  OUTLINE_BUTTON,
  SOLID_BUTTON,
  TEXT_INPUT,
} from './controls'
import {
  candidateLinks,
  isAwaitingRecollection,
  isSlotInUse,
  isSlotPending,
  isSlotRemoved,
  isSlotVerifyDue,
  visibleLinks,
} from './filters'
import {
  SONG_MESSAGES,
  describePendingJudgment,
  describePlatform,
  describeWriteFailure,
} from './messages'
import { useSongLinksRefresh } from './use-song-links-refresh'

interface SlotPanelProps {
  animeId: string
  song: SongRow
  platform: 'youtube' | 'spotify'
  slot: SongSlot
  /** 작품 단위 강등 신호 — Spotify 자리에만 수기 모드 안내를 띄운다(ARCH §4). */
  degraded: boolean
}

/** 서버 호스트 화이트리스트의 사전 미러(ARCH §6 LD-5) — 규칙의 정본은 서버다. */
const ALLOWED_HOSTS: Record<string, string[]> = {
  youtube: ['youtube.com', 'www.youtube.com', 'youtu.be', 'www.youtu.be'],
  spotify: ['open.spotify.com', 'www.open.spotify.com'],
}

function isAllowedUrl(url: string, platform: string) {
  try {
    return (ALLOWED_HOSTS[platform] ?? []).includes(
      new URL(url).host.toLowerCase(),
    )
  } catch {
    return false
  }
}

/** 주소는 눌러서 원본을 확인하는 값이다 — 재확인·승인 판단의 전제라 새 탭 링크로 연다. */
function LinkUrl({ url }: { url: string | null }) {
  if (url === null) {
    return <span className="text-secondary">주소 없음</span>
  }
  return (
    <a
      href={url}
      target="_blank"
      rel="noreferrer"
      className="text-primary break-all underline underline-offset-2"
    >
      {url}
    </a>
  )
}

/**
 * 자리 하나 — 후보 승인/반려·수기 입력·소화 대기 잠금·회수·재확인 기록.
 *
 * **소화 대기면 승인·반려·수기를 잠근다** — 자리당 판정 1건이다(ARCH §6 LD-3). 열리는 조작은
 * 회수뿐이고, 잠금은 조회 시점 스냅샷이라 경쟁에서 오는 409는 안내로 옮기고 목록을 다시 읽는다.
 *
 * **재확인 기록(FR-12)은 확인을 한 번 거친다** — 기록 즉시 기한이 재설정되는 즉시 쓰기라
 * 오조작의 복구 수단이 없다(SPEC §2). 원본이 사라진 것을 발견한 경우의 별도 조작은 없다 —
 * 대체는 주소 직접 입력 그대로다(US-4.2).
 */
export function SlotPanel({
  animeId,
  song,
  platform,
  slot,
  degraded,
}: SlotPanelProps) {
  const refresh = useSongLinksRefresh(animeId)
  const confirm = useConfirm()
  const [manualUrl, setManualUrl] = useState('')
  const [mirrorRejected, setMirrorRejected] = useState(false)
  const [notice, setNotice] = useState<string | null>(null)

  const pending = isSlotPending(slot)
  const awaiting = isAwaitingRecollection(song)
  const candidates = candidateLinks(slot)
  const used = visibleLinks(slot).filter(
    (link) => link.status === 'approved' || link.status === 'manual',
  )

  function judged(message: string) {
    setNotice(message)
    setMirrorRejected(false)
    refresh()
  }

  function failed(error: unknown) {
    if (describeWriteFailure(error).stale) refresh()
  }

  const approve = useMutation({
    mutationFn: (linkId: string) => approveSongLink(animeId, linkId),
    onSuccess: () => judged(SONG_MESSAGES.judgmentQueued),
    onError: failed,
  })
  const reject = useMutation({
    mutationFn: (linkId: string) => rejectSongLink(animeId, linkId),
    onSuccess: () => judged(SONG_MESSAGES.judgmentQueued),
    onError: failed,
  })
  const manual = useMutation({
    mutationFn: (url: string) =>
      registerManualSongLink(animeId, song.songKey ?? '', platform, url),
    onSuccess: () => {
      setManualUrl('')
      judged(SONG_MESSAGES.judgmentQueued)
    },
    onError: failed,
  })
  const cancel = useMutation({
    mutationFn: () =>
      cancelSlotJudgments(animeId, song.songKey ?? '', platform),
    onSuccess: () => judged(SONG_MESSAGES.judgmentCanceled),
    onError: failed,
  })
  const verify = useMutation({
    mutationFn: (linkId: string) => recordSongLinkVerification(animeId, linkId),
    onSuccess: () => judged(SONG_MESSAGES.verifyRecorded),
    onError: failed,
  })

  /** 즉시 쓰기라 확인을 한 번 거친다(FR-12) — 기록 즉시 기한이 재설정되고 되돌릴 수 없다. */
  async function handleVerify(linkId: string) {
    const confirmed = await confirm({
      title: SONG_MESSAGES.verifyRecordConfirmTitle,
      confirmLabel: '기록',
    })
    if (confirmed) verify.mutate(linkId)
  }

  /** 서버와 같은 규칙으로 저장 전에 막는다 — 요청이 나가지 않는다(FR-7). */
  function handleManualSubmit() {
    if (!isAllowedUrl(manualUrl.trim(), platform)) {
      setMirrorRejected(true)
      return
    }
    setMirrorRejected(false)
    manual.mutate(manualUrl.trim())
  }

  const failure =
    approve.error ??
    reject.error ??
    manual.error ??
    cancel.error ??
    verify.error ??
    null
  const writeFailure = failure ? describeWriteFailure(failure) : null

  const panelLabel = `${song.title} ${describePlatform(platform)} 자리`

  return (
    <section
      aria-label={panelLabel}
      className="border-border bg-muted flex flex-col gap-3 rounded-lg border p-4"
    >
      <div className="flex flex-wrap items-center gap-2">
        <h4 className="text-primary text-[13px] font-bold">
          {describePlatform(platform)}
        </h4>
        {pending && <span className={BADGE}>{SONG_MESSAGES.pendingBadge}</span>}
        {!pending && isSlotInUse(slot) && (
          <span className={BADGE}>{SONG_MESSAGES.inUseBadge}</span>
        )}
        {!pending && !isSlotInUse(slot) && isSlotRemoved(slot) && (
          <span className={ALERT_BADGE}>{SONG_MESSAGES.removedBadge}</span>
        )}
        {!pending && !isSlotInUse(slot) && !isSlotRemoved(slot) && (
          <span className={BADGE}>링크 없음 · 후보 {candidates.length}</span>
        )}
        {isSlotVerifyDue(slot) && (
          <span className={ALERT_BADGE}>{SONG_MESSAGES.verifyDueBadge}</span>
        )}
      </div>

      {degraded && platform === 'spotify' && (
        <p className="text-brand-coral text-[12px]">
          {SONG_MESSAGES.platformDegraded}
        </p>
      )}

      {/* 곡명 교정 직후 링크 키가 옛 값으로 남는 창(ARCH §7) — 재승인·재입력 유도를 걷는다. */}
      {awaiting ? (
        <p className="text-secondary text-[12.5px]">
          {SONG_MESSAGES.awaitingRecollection}
        </p>
      ) : (
        <>
          {used.map((link) => (
            <p
              key={link.linkId}
              className="text-primary flex flex-wrap items-center gap-2 text-[12.5px]"
            >
              <LinkUrl url={link.url} />
              {link.verifyState === 'failed' && (
                <span className={ALERT_BADGE}>
                  {SONG_MESSAGES.verifyFailedBadge}
                </span>
              )}
              {link.verifyState === 'due' && (
                <span className={ALERT_BADGE}>
                  {SONG_MESSAGES.verifyDueBadge}
                </span>
              )}
              {(link.verifyState === 'due' ||
                link.verifyState === 'failed') && (
                <button
                  type="button"
                  className={OUTLINE_BUTTON}
                  disabled={verify.isPending}
                  onClick={() => void handleVerify(link.linkId)}
                >
                  재확인 기록
                </button>
              )}
            </p>
          ))}

          {/* 후보만 서버 순서(점수 내림차순) 그대로 — 반려됨·수기 대기 행은 그리지 않는다(SD-4). */}
          {candidates.length > 0 && (
            <ul className="flex flex-col gap-2">
              {candidates.map((link) => (
                <li
                  key={link.linkId}
                  className="flex flex-wrap items-center gap-3 text-[12.5px]"
                >
                  <LinkUrl url={link.url} />
                  {link.matchScore !== null && (
                    <span className="text-secondary">
                      점수 {link.matchScore}
                    </span>
                  )}
                  {link.verifyState === 'due' && (
                    <span className={ALERT_BADGE}>
                      {SONG_MESSAGES.verifyDueBadge}
                    </span>
                  )}
                  {link.verifyState === 'failed' && (
                    <span className={ALERT_BADGE}>
                      {SONG_MESSAGES.verifyFailedBadge}
                    </span>
                  )}
                  {(link.verifyState === 'due' ||
                    link.verifyState === 'failed') && (
                    <button
                      type="button"
                      className={OUTLINE_BUTTON}
                      disabled={verify.isPending}
                      onClick={() => void handleVerify(link.linkId)}
                    >
                      재확인 기록
                    </button>
                  )}
                  {/* 주소 없는 행에는 승인 조작을 주지 않는다(FR-8). */}
                  {link.url !== null && (
                    <button
                      type="button"
                      className={SOLID_BUTTON}
                      disabled={pending || approve.isPending}
                      onClick={() => approve.mutate(link.linkId)}
                    >
                      승인
                    </button>
                  )}
                  <button
                    type="button"
                    className={OUTLINE_BUTTON}
                    disabled={pending || reject.isPending}
                    onClick={() => reject.mutate(link.linkId)}
                  >
                    반려
                  </button>
                </li>
              ))}
            </ul>
          )}

          {pending && slot.pending ? (
            <div className="flex flex-wrap items-center gap-3">
              <p className="text-primary text-[12.5px] font-bold">
                {describePendingJudgment(slot.pending)}
              </p>
              <p className="text-secondary text-[12px]">
                {SONG_MESSAGES.slotLocked}
              </p>
              <button
                type="button"
                className={OUTLINE_BUTTON}
                disabled={cancel.isPending || song.songKey === null}
                onClick={() => cancel.mutate()}
              >
                판정 회수
              </button>
            </div>
          ) : (
            <div className="flex flex-wrap items-end gap-2">
              <label className="flex flex-col gap-1 text-[12px]">
                <span className="text-secondary">주소 직접 입력</span>
                <input
                  className={`${TEXT_INPUT} w-[320px]`}
                  value={manualUrl}
                  onChange={(event) => setManualUrl(event.target.value)}
                />
              </label>
              <button
                type="button"
                className={SOLID_BUTTON}
                disabled={
                  manualUrl.trim() === '' ||
                  manual.isPending ||
                  song.songKey === null
                }
                onClick={handleManualSubmit}
              >
                수기 등록
              </button>
              {mirrorRejected && (
                <p role="alert" className="text-brand-coral text-[12px]">
                  {SONG_MESSAGES.urlMirrorRejected}
                </p>
              )}
            </div>
          )}
        </>
      )}

      {notice && (
        <p role="status" className="text-primary text-[12px] font-bold">
          {notice}
        </p>
      )}

      {writeFailure && (
        <p
          role="alert"
          className="text-brand-coral flex items-center gap-3 text-[12px]"
        >
          {writeFailure.message}
          {writeFailure.retryable && (
            <button
              type="button"
              className={OUTLINE_BUTTON}
              onClick={() => {
                if (manual.error) handleManualSubmit()
                else if (cancel.error) cancel.mutate()
              }}
            >
              {SONG_MESSAGES.retry}
            </button>
          )}
        </p>
      )}
    </section>
  )
}
