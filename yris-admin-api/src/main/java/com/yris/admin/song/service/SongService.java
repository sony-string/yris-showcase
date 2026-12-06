package com.yris.admin.song.service;

import com.yris.admin.crossdb.guidegen.entity.SongLinkView;
import com.yris.admin.crossdb.guidegen.entity.SongReviewQueueView;
import com.yris.admin.song.dto.interdomain.command.ApproveSongLinkCommand;
import com.yris.admin.song.dto.interdomain.command.CancelSlotJudgmentsCommand;
import com.yris.admin.song.dto.interdomain.command.RecordSongLinkVerificationCommand;
import com.yris.admin.song.dto.interdomain.command.RegisterManualSongLinkCommand;
import com.yris.admin.song.dto.interdomain.command.RegisterSongCommand;
import com.yris.admin.song.dto.interdomain.command.RejectSongLinkCommand;
import com.yris.admin.song.dto.interdomain.result.SongListResult;
import com.yris.admin.song.exception.SongException;
import com.yris.admin.song.service.SongContractGateway.PendingJudgment;
import java.net.URI;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;

/**
 * 곡(즉시)과 링크(명령 적재)로 갈리는 쓰기 5종의 선판정을 진다.
 *
 * <p><strong>부재는 계약을 부르기 전에 404로 갈라 낸다.</strong> 계약도 없는 대상을 거부하지만 그것은 검증 사유의 거절이라 화면에는 「규칙이 갈렸다」로
 * 오고, 그때 화면이 안내할 다음 행동(목록 다시 읽기)을 만들 수 없다.
 *
 * <p><strong>자리(곡×플랫폼)당 미소화 판정 1건을 거부로 지킨다</strong>(ARCH-FDH-141 §6 LD-3). 승인과 반려가 한 자리에 겹쳐 쌓이면 소화
 * 순서에 따라 결과가 갈리고, 앞서 적재한 판정이 조용히 덮인다. 검사와 적재 사이의 짧은 창은 잠그지 않는다 — 회수가 자리 전량 취소라 다음 회수 한 번으로 풀린다.
 *
 * <p>회차 범위의 <strong>형태는 검증하지 않는다</strong> — 최종 검증은 계약 SQL이고(파이썬 파서와 동일 결과 강제), 그 거부 문면(받는 형태 안내
 * 포함)이 {@code contract-rejected}로 그대로 나른다. 형태 규칙 사본을 서버에 두면 두 벌이 되어 조용히 갈린다(ARCH-FDH-141 §6 LD-4).
 */
@Service
public class SongService {

  /** 곡 저장이 받는 종류 어휘 — 계약 어휘 셋 그대로다. 목록 응답이 미지 종류값을 통과시키는 것과는 별개 축이다. */
  private static final Set<String> SONG_KINDS = Set.of("OP", "ED", "insert");

  /**
   * 수기 URL의 플랫폼별 허용 호스트(ARCH-FDH-141 §6 LD-5).
   *
   * <p>계약은 url 존재만 검사하므로 신뢰 경계 검증이 이 목록이다. 플랫폼 일치 검사가 따로 없다 — 호스트가 그 플랫폼의 목록에 없으면 「허용 밖」과 「플랫폼
   * 어긋남」이 같은 판정으로 걸린다.
   */
  private static final Map<String, Set<String>> ALLOWED_HOSTS_BY_PLATFORM =
      Map.of(
          "youtube", Set.of("youtube.com", "www.youtube.com", "youtu.be", "www.youtu.be"),
          "spotify", Set.of("open.spotify.com", "www.open.spotify.com"));

  /**
   * 재확인 기록의 플랫폼별 재설정 일수(SPEC-FDH-141-api §2) — 정본은 파이프라인 잡 설정이고 이 상수는 그 사본이다. 어긋나도 계약 CHECK(1~30일,
   * SD-6 약관 상한)가 최후 방어다.
   */
  private static final Map<String, Integer> VERIFY_DAYS_BY_PLATFORM =
      Map.of("youtube", 21, "spotify", 30);

  /** 어휘 밖 플랫폼의 재설정 일수 — 짧은 쪽이 보수 방향이다(기한이 이르면 다음 확인이 당겨질 뿐이다). */
  private static final int VERIFY_DAYS_FALLBACK = 21;

  /** 자리 두 개의 플랫폼 축 — 응답 형태가 이 두 키의 고정 객체다(SD-3). */
  private static final String PLATFORM_YOUTUBE = "youtube";

  private static final String PLATFORM_SPOTIFY = "spotify";

  private final SongContractGateway contractGateway;

  public SongService(SongContractGateway contractGateway) {
    this.contractGateway = contractGateway;
  }

  /**
   * 곡 목록 — 곡·링크·명령 세 표면을 <strong>각각 한 번씩</strong> 읽어 곡 단위 한 목록으로 결합한다(ARCH-FDH-141 §3).
   *
   * <p>결합 키는 {@code songKey}(계약 개정 0162 — 링크 행과 같은 원천의 fold 키)라 곡명 재파생이 없다. 곡 행에 붙지 못한 링크(곡명 교정 직후
   * 옛 키로 남은 행)는 응답에서 떨어뜨린다 — 그 창의 표기(「재수집 대기」)는 화면 몫이다(ARCH §7).
   */
  public SongListResult listSongs(long animeId) {
    List<SongReviewQueueView> rows = contractGateway.findQueueRows(animeId);
    List<SongLinkView> links = contractGateway.findLinks(animeId);
    List<PendingJudgment> pendings = contractGateway.findOpenJudgments(animeId);

    List<SongListResult.SongRow> issues =
        rows.stream()
            .filter(row -> row.getIssue() != null)
            .sorted(Comparator.comparing(SongReviewQueueView::getTitle))
            .map(row -> toSongRow(row, links, pendings))
            .toList();
    List<SongListResult.SongRow> songs =
        rows.stream()
            .filter(row -> row.getIssue() == null)
            .sorted(
                Comparator.comparing(
                        SongReviewQueueView::getStartOrdinal,
                        Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(SongReviewQueueView::getTitle))
            .map(row -> toSongRow(row, links, pendings))
            .toList();

    // 등록 실패 항목이 목록 머리다 — 처리 대상이 먼저 보인다(ARCH §5 정렬 확정).
    return new SongListResult(Stream.concat(issues.stream(), songs.stream()).toList());
  }

  /** 곡 행 하나 — 실패 항목은 자리 없이 사유만, 곡은 두 자리를 세운다. */
  private static SongListResult.SongRow toSongRow(
      SongReviewQueueView row, List<SongLinkView> links, List<PendingJudgment> pendings) {
    SongListResult.Slots slots =
        row.getIssue() != null
            ? null
            : new SongListResult.Slots(
                toSlot(row.getSongKey(), PLATFORM_YOUTUBE, links, pendings),
                toSlot(row.getSongKey(), PLATFORM_SPOTIFY, links, pendings));
    return new SongListResult.SongRow(
        row.getAnimeId(),
        row.getTitle(),
        row.getKind(),
        row.getArtist(),
        row.getStartOrdinal(),
        row.getEndOrdinal(),
        row.getEpisodeRange(),
        row.getProvenance(),
        row.getIssue(),
        row.getActorName(),
        row.getSongKey(),
        slots);
  }

  /** 자리 하나 — 물질화 전 곡({@code songKey} 없음)은 링크도 판정도 있을 수 없어 빈 자리로 선다. */
  private static SongListResult.Slot toSlot(
      String songKey, String platform, List<SongLinkView> links, List<PendingJudgment> pendings) {
    if (songKey == null) {
      return new SongListResult.Slot(List.of(), null);
    }
    List<SongListResult.Link> slotLinks =
        links.stream()
            .filter(
                link -> songKey.equals(link.getSongKey()) && platform.equals(link.getPlatform()))
            .sorted(
                Comparator.comparing(
                        SongLinkView::getMatchScore,
                        Comparator.nullsLast(Comparator.reverseOrder()))
                    .thenComparing(link -> link.getLinkId().toString()))
            .map(SongService::toLink)
            .toList();
    // 같은 자리에 둘 이상이면(경합 창의 잔재) 최신 1건이다(SPEC §3 명령 축).
    SongListResult.Pending pending =
        pendings.stream()
            .filter(judgment -> judgment.targets(songKey, platform))
            .max(Comparator.comparing(PendingJudgment::createdAt))
            .map(
                judgment ->
                    new SongListResult.Pending(judgment.commandType(), judgment.manualUrl()))
            .orElse(null);
    return new SongListResult.Slot(slotLinks, pending);
  }

  private static SongListResult.Link toLink(SongLinkView link) {
    return new SongListResult.Link(
        link.getLinkId(),
        link.getPlatform(),
        link.getUrl(),
        link.getMatchScore(),
        link.getStatus(),
        link.getLastVerifiedAt(),
        link.getVerifyDueAt(),
        link.getVerifyState(),
        link.isPlatformDegraded());
  }

  /**
   * 곡 등재·교정·직접 등록 — <strong>즉시 반영</strong>이다(SD-11 곡 층).
   *
   * <p>대상 존재를 판정하지 않는다. 계약이 (작품, 곡명) upsert라 등록 실패 항목 수정·기존 곡 교정·직접 등록이 전부 같은 호출이고, 부재 판정을 두면 「고칠
   * 대상이 없다」가 등록을 막는다.
   *
   * @throws SongException 곡명·종류·회차 범위가 사전 검증 3종에 걸리면 {@code invalid-request}
   */
  public void registerSong(RegisterSongCommand command) {
    String title = requireText(command.title(), "title");
    String kind = requireKind(command.kind());
    String episodeRange = requireText(command.episodeRange(), "episodeRange");
    String artist = command.artist() == null ? "" : command.artist().strip();

    contractGateway.registerSong(
        command.animeId(), title, artist, kind, episodeRange, command.actorName());
  }

  /**
   * 후보 승인 명령을 적재한다.
   *
   * @throws SongException 그 링크가 없으면 {@code not-found}, 그 자리에 미소화 판정이 있으면 {@code judgment-pending}
   */
  public void approve(ApproveSongLinkCommand command) {
    SongLinkView link = requireLink(command.animeId(), command.linkId());
    requireSlotFree(command.animeId(), link.getSongKey(), link.getPlatform());
    contractGateway.enqueueApprove(command.linkId(), command.actorName());
  }

  /**
   * 후보 반려 명령을 적재한다 — 사유 없이 간다(SD-5).
   *
   * @throws SongException 그 링크가 없으면 {@code not-found}, 그 자리에 미소화 판정이 있으면 {@code judgment-pending}
   */
  public void reject(RejectSongLinkCommand command) {
    SongLinkView link = requireLink(command.animeId(), command.linkId());
    requireSlotFree(command.animeId(), link.getSongKey(), link.getPlatform());
    contractGateway.enqueueReject(command.linkId(), command.actorName());
  }

  /**
   * 수기 URL 등록 명령을 적재한다 — 호스트 화이트리스트가 계약 앞의 신뢰 경계 검증이다.
   *
   * @throws SongException 곡 키·플랫폼·URL이 검증에 걸리면 {@code invalid-request}, 그 자리에 미소화 판정이 있으면 {@code
   *     judgment-pending}
   */
  public void registerManualLink(RegisterManualSongLinkCommand command) {
    String songKey = requireText(command.songKey(), "songKey");
    String platform = requirePlatform(command.platform());
    String url = requireAllowedUrl(command.url(), platform);
    requireSongExists(command.animeId(), songKey);
    requireSlotFree(command.animeId(), songKey, platform);

    contractGateway.enqueueManualLink(
        command.animeId(), songKey, platform, url, command.actorName());
  }

  /**
   * 수동 재확인을 기록한다 — <strong>즉시 반영</strong>이다(FR-12, ARCH-FDH-141 §6 LD-6).
   *
   * <p>재설정 일수는 링크의 플랫폼으로 정한다 — 화면이 보낼 필드가 없는 이유다.
   *
   * @throws SongException 그 링크가 없으면 {@code not-found}
   */
  public void recordVerification(RecordSongLinkVerificationCommand command) {
    SongLinkView link = requireLink(command.animeId(), command.linkId());
    int verifyDays = VERIFY_DAYS_BY_PLATFORM.getOrDefault(link.getPlatform(), VERIFY_DAYS_FALLBACK);
    contractGateway.recordVerification(command.linkId(), verifyDays, command.actorName());
  }

  /** 수기 등록의 곡 실존 선판정(SPEC §3) — 경로의 곡 키가 그 작품의 곡 행과 일치해야 한다. 물질화 전 곡({@code songKey} 없음)도 부재다. */
  private void requireSongExists(long animeId, String songKey) {
    boolean exists =
        contractGateway.findQueueRows(animeId).stream()
            .anyMatch(row -> songKey.equals(row.getSongKey()));
    if (!exists) {
      throw SongException.notFound(
          "song %s does not exist for anime %d".formatted(songKey, animeId));
    }
  }

  /**
   * 그 자리의 미소화 판정 명령 <strong>전량</strong>을 회수한다.
   *
   * <p>여러 건을 한 트랜잭션으로 묶지 않는다. 계약 취소가 멱등이라 중간에 실패해도 같은 회수를 다시 부르면 남은 것이 마저 취소된다.
   *
   * @throws SongException 미소화 명령이 하나도 없으면 {@code command-consumed}
   */
  public void cancelSlotJudgments(CancelSlotJudgmentsCommand command) {
    String songKey = requireText(command.songKey(), "songKey");
    String platform = requirePlatform(command.platform());

    List<PendingJudgment> pendings = slotJudgments(command.animeId(), songKey, platform);
    if (pendings.isEmpty()) {
      throw SongException.commandConsumed(
          "slot %s/%s has no open judgment command".formatted(songKey, platform));
    }
    for (PendingJudgment pending : pendings) {
      contractGateway.cancelJudgment(pending.commandId(), command.actorName());
    }
  }

  /** 링크 행의 실존 판정 — 경로의 작품과 어긋나는 링크도 부재다(남의 작품 링크가 실존 신호를 나르지 않게). */
  private SongLinkView requireLink(long animeId, UUID linkId) {
    return contractGateway
        .findLink(linkId)
        .filter(link -> link.getAnimeId() == animeId)
        .orElseThrow(
            () ->
                SongException.notFound(
                    "song link %s does not exist for anime %d".formatted(linkId, animeId)));
  }

  /** 자리당 미소화 판정 ≤ 1 — 목록 조립이 읽는 것과 같은 명령 표면을 한 번 읽어 판정한다. */
  private void requireSlotFree(long animeId, String songKey, String platform) {
    if (!slotJudgments(animeId, songKey, platform).isEmpty()) {
      throw SongException.judgmentPending(
          "slot %s/%s already has an open judgment command".formatted(songKey, platform));
    }
  }

  /** 그 자리에 걸린 미소화 판정 전량 — 자리당 1건 방어와 회수가 같은 조회를 쓴다. */
  private List<PendingJudgment> slotJudgments(long animeId, String songKey, String platform) {
    return contractGateway.findOpenJudgments(animeId).stream()
        .filter(pending -> pending.targets(songKey, platform))
        .toList();
  }

  /**
   * 수기 URL의 호스트 판정.
   *
   * <p>스킴·경로는 보지 않는다 — 형식의 정본은 소화기(식별자 추출)이고, 여기서 막는 것은 허용 밖 호스트와 플랫폼 어긋남 하나다. 해석이 안 되는 문자열과 호스트가
   * 없는 값도 같은 거절이다.
   */
  private static String requireAllowedUrl(String url, String platform) {
    String trimmed = requireText(url, "url");
    String host = hostOf(trimmed);
    if (host == null || !ALLOWED_HOSTS_BY_PLATFORM.get(platform).contains(host)) {
      throw SongException.invalidRequest("url host is not an allowed %s host".formatted(platform));
    }
    return trimmed;
  }

  private static String hostOf(String url) {
    try {
      String host = URI.create(url).getHost();
      return host == null ? null : host.toLowerCase();
    } catch (IllegalArgumentException exception) {
      return null;
    }
  }

  private static String requireKind(String kind) {
    if (kind == null || !SONG_KINDS.contains(kind)) {
      throw SongException.invalidRequest("kind must be one of OP, ED, insert");
    }
    return kind;
  }

  private static String requirePlatform(String platform) {
    if (platform == null || !ALLOWED_HOSTS_BY_PLATFORM.containsKey(platform)) {
      throw SongException.invalidRequest("platform must be youtube or spotify");
    }
    return platform;
  }

  private static String requireText(String value, String field) {
    if (value == null) {
      throw SongException.invalidRequest("%s must not be blank".formatted(field));
    }
    String trimmed = value.strip();
    if (trimmed.isEmpty()) {
      throw SongException.invalidRequest("%s must not be blank".formatted(field));
    }
    return trimmed;
  }
}
