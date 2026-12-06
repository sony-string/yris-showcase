package com.yris.cowatch.sync.dto.interdomain.command;

import com.yris.cowatch.common.catalog.OttProvider;
import java.util.UUID;

/**
 * 방장 보고 하나 — 형식 검사를 통과한 값(SPEC §3.1).
 *
 * @param roomId 방
 * @param userId 보고자
 * @param seq 방장 버전마다 늘어나는 순번 — 1 이상
 * @param hostVersion 보고자가 아는 방장 버전 — 0 이상
 * @param cowatchEpisodeId 보고자가 아는 방 회차 — 1 이상
 * @param provider 보고 OTT — 보고에 {@code provider}가 없거나 null이면 {@code NETFLIX}(옛 모양)
 * @param videoId 방장 탭 영상 코드 — 그 OTT 형식(SPEC-FDH-409-cowatch-api §3.6)
 * @param positionMs 방장 탭 위치 — 0 이상 86,400,000 이하
 * @param status {@code PLAYING}·{@code PAUSED}·{@code BUFFERING}·{@code AD}·{@code ENDED}
 * @param cause {@code tick}·{@code play}·{@code pause}·{@code seek}·{@code buffer}·{@code
 *     ad}·{@code episode}·{@code newhost}
 * @param skip 넷플릭스 건너뛰기 버튼으로 생긴 이동 — {@code intro}·{@code recap}, {@code cause}가 {@code seek}일 때만
 *     값이 있고 아니면 null(SPEC-FDH-376 §3)
 */
public record SyncOperationCommand(
    String roomId,
    UUID userId,
    long seq,
    long hostVersion,
    long cowatchEpisodeId,
    OttProvider provider,
    String videoId,
    long positionMs,
    String status,
    String cause,
    String skip) {}
