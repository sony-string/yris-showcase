package com.yris.admin.song.service;

import com.yris.admin.crossdb.guidegen.entity.SongLinkView;
import com.yris.admin.crossdb.guidegen.entity.SongReviewQueueView;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository.PendingSongJudgmentRow;
import com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql;
import com.yris.admin.crossdb.guidegen.repository.SongLinkViewRepository;
import com.yris.admin.crossdb.guidegen.repository.SongReviewQueueViewRepository;
import com.yris.admin.song.exception.SongException;
import java.sql.SQLException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * 이 탭이 파이프라인 계약에 닿는 <strong>유일한 창구</strong>(ARCH-FDH-141 §6 LD-1).
 *
 * <p>계약 표면 이름이 이 도메인 밖으로 나가지 않는다 — 뷰 이름은 읽기 전용 엔티티의 {@code @Table}에, 함수 이름은 {@link
 * ContractFunctionSql}의 SQL 상수에 산다. 이 클래스가 아는 것은 그 상수의 이름뿐이라, 파이프라인이 계약을 개명해도 고칠 자리가 {@code
 * crossdb/guidegen/} 안이다.
 *
 * <p><strong>계약 호출 실패를 두 갈래로 가른다.</strong> plpgsql {@code RAISE EXCEPTION}은 SQLState {@code P0001}로
 * 오는데 그것은 「규칙이 갈렸다」라 재시도가 영영 실패한다(회차 범위 형태 거부가 이 갈래다 — 문면에 받는 형태 안내가 실려 그대로 나른다). 연결·타임아웃은 「지금 안
 * 된다」라 재시도가 곧 복구다. 문자열이 아니라 SQLState로 가르는 것은 계약 문면이 바뀌어도 판정이 뒤집히지 않게 하기 위해서다.
 *
 * <p><strong>회수만 문면 대조 폴백이 하나 얹힌다.</strong> 취소와 소화가 경합하는 짧은 창에서 «이미 소화된 명령» 거부가 오면 그것은 규칙 갈림이 아니라
 * 늦음이라 {@code command-consumed}로 옮긴다({@code ContractFunctionSql} 규약 — 문면 대조는 경합 폴백 전용이다).
 *
 * <p>조회마다 트랜잭션 매니저 이름을 적는다. 생략하면 어드민 자기 DB 경계에 붙어 파이프라인 저장소 조회가 엉뚱한 트랜잭션에 묶인 채 <strong>예외
 * 없이</strong> 성공한다.
 */
@Service
public class SongContractGateway {

  /** plpgsql {@code RAISE EXCEPTION}의 SQLState. 계약이 검증 사유로 거부했다는 뜻이다. */
  private static final String RAISE_EXCEPTION_SQL_STATE = "P0001";

  /** 드라이버가 서버 메시지 앞에 붙이는 머리 — 접두 대조 전에 걷어 낸다. */
  private static final String DRIVER_MESSAGE_PREFIX = "ERROR: ";

  /** 후보 승인·반려 명령의 대상 키가 담는 링크 식별자 칸. */
  private static final String TARGET_KEY_LINK_ID = "link_id";

  /** 수기 신규 명령의 대상 키가 담는 작품 칸. */
  private static final String TARGET_KEY_ANIME_ID = "anime_id";

  /** 수기 신규 명령의 대상 키가 담는 곡 키 칸. */
  private static final String TARGET_KEY_SONG_KEY = "song_key";

  /** 수기 신규 명령의 대상 키가 담는 플랫폼 칸. */
  private static final String TARGET_KEY_PLATFORM = "platform";

  /** 수기 신규 명령의 교정값이 담는 주소 칸 — 식별자 추출은 소화기 소유라 URL을 그대로 싣는다. */
  private static final String CORRECTION_URL = "url";

  private final JdbcClient guideGenJdbcClient;
  private final SongReviewQueueViewRepository songReviewQueueViewRepository;
  private final SongLinkViewRepository songLinkViewRepository;
  private final AdminActivityViewRepository adminActivityViewRepository;
  private final ObjectMapper objectMapper;

  public SongContractGateway(
      @Qualifier("guideGenJdbcClient") JdbcClient guideGenJdbcClient,
      SongReviewQueueViewRepository songReviewQueueViewRepository,
      SongLinkViewRepository songLinkViewRepository,
      AdminActivityViewRepository adminActivityViewRepository,
      ObjectMapper objectMapper) {
    this.guideGenJdbcClient = guideGenJdbcClient;
    this.songReviewQueueViewRepository = songReviewQueueViewRepository;
    this.songLinkViewRepository = songLinkViewRepository;
    this.adminActivityViewRepository = adminActivityViewRepository;
    this.objectMapper = objectMapper;
  }

  /** 그 작품의 곡 검수 행 전량 — 곡 목록 조립과 수기 등록의 곡 실존 선판정이 같은 조회를 쓴다. */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public List<SongReviewQueueView> findQueueRows(long animeId) {
    return songReviewQueueViewRepository.findByAnimeId(animeId);
  }

  /** 그 작품의 링크 전량 — 곡 목록 조립이 자리마다 나눠 싣는다. 행마다 조회하지 않는다(ARCH-FDH-141 §3). */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public List<SongLinkView> findLinks(long animeId) {
    return songLinkViewRepository.findByAnimeId(animeId);
  }

  /** 링크 한 건 — 승인·반려·재확인의 부재 판정이자 자리(곡×플랫폼) 판별의 재료다. */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public Optional<SongLinkView> findLink(UUID linkId) {
    return songLinkViewRepository.findById(linkId);
  }

  /**
   * 소화를 기다리는 곡 링크 판정 명령 전량 — 자리당 1건 방어와 회수가 같은 조회를 쓴다.
   *
   * <p>그 작품 것을 <strong>한 번만</strong> 읽는다. 자리마다 조회하면 판정과 회수가 서로 다른 시점을 보게 된다.
   */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public List<PendingJudgment> findOpenJudgments(long animeId) {
    return adminActivityViewRepository.findOpenSongJudgments(animeId).stream()
        .map(SongContractGateway::toPendingJudgment)
        .toList();
  }

  /**
   * 곡을 등재·교정한다 — <strong>즉시 반영</strong>이고 명령 큐를 거치지 않는다.
   *
   * <p>계약이 (작품, 곡명) upsert라 등록 실패 항목 수정·기존 곡 교정·직접 등록이 전부 이 호출이다. 회차 범위의 형태 검증은 계약 SQL이 진다 — 거부 문면에
   * 받는 형태 안내가 실려 그대로 {@code contract-rejected}의 진단 값이 된다.
   *
   * @throws SongException 계약이 거부하면 {@code contract-rejected}, 장애면 {@code upstream-unavailable}
   */
  public void registerSong(
      long animeId,
      String title,
      String artist,
      String kind,
      String episodeRange,
      String actorName) {
    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("animeId", animeId);
    parameters.put("title", title);
    parameters.put("artist", artist);
    parameters.put("kind", kind);
    parameters.put("episodeRange", episodeRange);
    parameters.put("actorName", actorName);
    call(ContractFunctionSql.REGISTER_SONG, parameters);
  }

  /**
   * 후보 승인 명령을 적재한다 — <strong>즉시 반영이 아니다</strong>. 교정값을 싣지 않는다(계약이 후보 승인 형태에 그것을 금지한다).
   *
   * @throws SongException 계약이 거부하면 {@code contract-rejected}, 장애면 {@code upstream-unavailable}
   */
  public void enqueueApprove(UUID linkId, String actorName) {
    enqueueLinkCommand(ContractFunctionSql.SONG_LINK_CONFIRM, linkId, actorName);
  }

  /**
   * 후보 반려 명령을 적재한다 — 사유를 비워 보낸다(SD-5 — 화면에 그 입력이 없다).
   *
   * @throws SongException 계약이 거부하면 {@code contract-rejected}, 장애면 {@code upstream-unavailable}
   */
  public void enqueueReject(UUID linkId, String actorName) {
    enqueueLinkCommand(ContractFunctionSql.SONG_LINK_REJECT, linkId, actorName);
  }

  /**
   * 수기 URL 등록 명령을 적재한다 — 대상 키가 자리({@code {anime_id, song_key, platform}})이고 교정값이 주소다.
   *
   * <p>식별자(videoId·trackId) 추출은 소화기 소유라 URL을 가공 없이 전달한다(ARCH-FDH-141 §6 LD-5).
   *
   * @throws SongException 계약이 거부하면 {@code contract-rejected}, 장애면 {@code upstream-unavailable}
   */
  public void enqueueManualLink(
      long animeId, String songKey, String platform, String url, String actorName) {
    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("commandType", ContractFunctionSql.SONG_LINK_CONFIRM);
    parameters.put(
        "targetKey",
        writeJson(
            Map.of(
                TARGET_KEY_ANIME_ID, animeId,
                TARGET_KEY_SONG_KEY, songKey,
                TARGET_KEY_PLATFORM, platform)));
    parameters.put("correction", writeJson(Map.of(CORRECTION_URL, url)));
    parameters.put("reason", null);
    parameters.put("actorName", actorName);
    parameters.put("instruction", null);
    call(ContractFunctionSql.ENQUEUE_REVIEW_COMMAND, parameters);
  }

  /**
   * 미소화 명령 한 건을 회수한다 — 물리 삭제가 아니라 취소 스탬프다.
   *
   * <p>사유를 싣지 않는다. 회수는 그 자리에서 「소화 대기를 푼다」는 한 가지 뜻뿐이라 화면에 사유 입력이 없다.
   *
   * @throws SongException 취소·소화 경합으로 «이미 소화된 명령» 거부가 오면 {@code command-consumed}, 그 밖의 계약 거부는
   *     {@code contract-rejected}, 장애면 {@code upstream-unavailable}
   */
  public void cancelJudgment(UUID commandId, String actorName) {
    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("commandId", commandId);
    parameters.put("reason", null);
    parameters.put("actorName", actorName);
    try {
      guideGenJdbcClient
          .sql(ContractFunctionSql.CANCEL_REVIEW_COMMAND)
          .params(parameters)
          .query(String.class)
          .single();
    } catch (DataAccessException exception) {
      String rejection = rejectionMessage(exception);
      if (startsWith(rejection, ContractFunctionSql.COMMAND_CONSUMED_MESSAGE)) {
        throw SongException.commandConsumed(
            "command %s was consumed while cancelling".formatted(commandId));
      }
      if (rejection != null) {
        throw SongException.contractRejected(rootMessage(exception));
      }
      throw SongException.upstreamUnavailable(rootMessage(exception));
    }
  }

  /**
   * 수동 재확인을 기록한다 — <strong>즉시 반영</strong>이다(재확인은 소화할 파급이 없다, ARCH-FDH-141 §6 LD-6).
   *
   * <p>재설정 일수는 부르는 쪽이 링크의 플랫폼으로 정해 넘긴다 — 계약은 약관 상한(1~30일)만 거부한다.
   *
   * @throws SongException 계약이 거부하면 {@code contract-rejected}, 장애면 {@code upstream-unavailable}
   */
  public void recordVerification(UUID linkId, int verifyDays, String actorName) {
    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("linkId", linkId);
    parameters.put("verifyDays", verifyDays);
    parameters.put("actorName", actorName);
    call(ContractFunctionSql.RECORD_SONG_LINK_VERIFICATION, parameters);
  }

  /** 후보 승인·반려의 공통 적재 — 대상 키가 {@code {link_id}} 한 형태다. */
  private void enqueueLinkCommand(String commandType, UUID linkId, String actorName) {
    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("commandType", commandType);
    parameters.put("targetKey", writeJson(Map.of(TARGET_KEY_LINK_ID, linkId.toString())));
    parameters.put("correction", null);
    parameters.put("reason", null);
    parameters.put("actorName", actorName);
    parameters.put("instruction", null);
    call(ContractFunctionSql.ENQUEUE_REVIEW_COMMAND, parameters);
  }

  /** 함수 호출 한 번. 반환값은 성공 표시라 읽고 버린다 — 계약이 실패를 예외로만 말한다. */
  private void call(String sql, Map<String, Object> parameters) {
    try {
      guideGenJdbcClient.sql(sql).params(parameters).query(String.class).single();
    } catch (DataAccessException exception) {
      if (isContractRejection(exception)) {
        throw SongException.contractRejected(rootMessage(exception));
      }
      throw SongException.upstreamUnavailable(rootMessage(exception));
    }
  }

  private static PendingJudgment toPendingJudgment(PendingSongJudgmentRow row) {
    return new PendingJudgment(
        row.getCommandId(),
        row.getCommandType(),
        row.getSongKey(),
        row.getPlatform(),
        row.getManualUrl(),
        row.getCreatedAt());
  }

  /**
   * 드라이버가 실은 SQLState로 가른다.
   *
   * <p>메시지 문자열로 가르지 않는 것은 계약 문면이 바뀌면 판정이 조용히 뒤집히기 때문이다. SQLState는 PostgreSQL이 정한 값이라 그 위험이 없다.
   */
  private static boolean isContractRejection(Throwable throwable) {
    return rejectionMessage(throwable) != null;
  }

  /** 계약이 명시로 던진 거절의 문면. 장애(연결·타임아웃)는 문면이 없어 {@code null}이다. */
  private static String rejectionMessage(Throwable throwable) {
    for (Throwable cause = throwable; cause != null; cause = cause.getCause()) {
      if (cause instanceof SQLException sqlException
          && RAISE_EXCEPTION_SQL_STATE.equals(sqlException.getSQLState())) {
        return sqlException.getMessage();
      }
    }
    return null;
  }

  /** 드라이버 머리를 걷고 접두를 본다 — 문면 전체가 아니라 앞부분만 대조해 사유 갈래만 읽는다. */
  private static boolean startsWith(String rejection, String prefix) {
    if (rejection == null) {
      return false;
    }
    String message =
        rejection.startsWith(DRIVER_MESSAGE_PREFIX)
            ? rejection.substring(DRIVER_MESSAGE_PREFIX.length())
            : rejection;
    return message.startsWith(prefix);
  }

  private static String rootMessage(Throwable throwable) {
    Throwable root = throwable;
    while (root.getCause() != null) {
      root = root.getCause();
    }
    return root.getMessage();
  }

  private String writeJson(Object value) {
    return objectMapper.writeValueAsString(value);
  }

  /**
   * 소화를 기다리는 곡 링크 판정 한 건.
   *
   * <p>명령 번호는 회수가, 자리 좌표는 자리당 1건 방어가, 유형·URL은 소화 대기 표시가 쓴다. 자리 좌표가 비면(대상 링크 행이 사라진 명령) 어느 자리에도 걸리지
   * 않는다 — 그 잔재는 다음 잡 소화가 정리한다.
   *
   * @param commandId 명령 번호. 회수가 계약에 넘기는 유일한 지목 값이다
   * @param commandType {@code song_link_confirm} 또는 {@code song_link_reject}
   * @param songKey 자리의 곡 축. 대상 링크 행이 사라졌으면 {@code null}이다
   * @param platform 자리의 플랫폼 축. 대상 링크 행이 사라졌으면 {@code null}이다
   * @param manualUrl 수기 신규가 적재해 둔 주소. 승인·반려는 {@code null}이다
   * @param createdAt 적재 시각 — 같은 자리에 둘 이상이면(경합 창의 잔재) 목록이 최신 1건을 고르는 축이다
   */
  public record PendingJudgment(
      UUID commandId,
      String commandType,
      String songKey,
      String platform,
      String manualUrl,
      Instant createdAt) {

    /** 그 자리를 가리키는 명령인가 — 자리당 1건 방어와 회수가 같은 판정을 쓴다. */
    public boolean targets(String songKey, String platform) {
      return songKey.equals(this.songKey) && platform.equals(this.platform);
    }
  }
}
