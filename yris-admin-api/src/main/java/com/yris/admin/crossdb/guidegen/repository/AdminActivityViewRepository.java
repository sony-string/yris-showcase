package com.yris.admin.crossdb.guidegen.repository;

import com.yris.admin.crossdb.guidegen.entity.AdminActivityView;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 어드민 명령 조회. 배선은 {@code GuideGenJpaConfig}가 준다.
 *
 * <p>미소화 목록만 네이티브 쿼리 + 인터페이스 프로젝션이다. 행마다 대상 라벨을 조립하려면 <strong>대상 키가 가리키는 이름</strong>이 필요한데(표기 교정의
 * 엔티티 표기, 삽입곡 링크의 플랫폼), 그 값은 다른 계약 표면에 있어 조인이 SQL의 자연 표현이다. 엔티티 그래프로 표현하면 뷰 사이에 존재하지 않는 연관을 지어내야
 * 한다.
 *
 * <p>취소 판정은 반대로 엔티티 조회다 — 명령 취소는 응답에 실을 값이 없어 함수 호출 뒤 다시 읽지 않으므로, 영속성 컨텍스트에 남은 값이 낡을 자리가 없다.
 *
 * <p>{@code JpaRepository}가 아니라 {@code Repository} 마커를 상속한다 — 근거는 {@link
 * RegisteredAnimeViewRepository} 참조.
 */
public interface AdminActivityViewRepository extends Repository<AdminActivityView, UUID> {

  /**
   * 명령 한 건 — 취소 판정의 재료다.
   *
   * @return 행이 없으면 비어 있다. 그 «비어 있음»이 곧 부재 판정이다
   */
  Optional<AdminActivityView> findById(UUID commandId);

  /** 미소화 명령 전량 — 시간 역순. */
  @Query(
      value = ContractViewSql.PENDING_COMMAND_SELECT + ContractViewSql.PENDING_COMMAND_ORDER,
      nativeQuery = true)
  List<PendingCommandRow> findOpenCommands(@Param("animeId") long animeId);

  /**
   * 대상 뷰가 지정된 미소화 명령.
   *
   * <p>뷰 4튜플을 대상으로 갖지 않는 유형(표기 교정·링크·매핑 등)은 비교값이 아예 없어 자연히 빠진다 — «그 뷰의 명령»을 묻는 좁히기이므로 그것이 정답이다.
   *
   * @param viewAnimeId 대상 뷰의 작품 — 경로의 작품과 다르면 결과가 빈 목록이다
   * @param viewBoundary 대상 뷰의 경계 회차
   * @param viewLang 대상 뷰의 언어
   * @param viewBlockType 대상 뷰의 블록 종류
   */
  @Query(
      value =
          ContractViewSql.PENDING_COMMAND_SELECT
              + ContractViewSql.PENDING_COMMAND_VIEW_KEY_FILTER
              + ContractViewSql.PENDING_COMMAND_ORDER,
      nativeQuery = true)
  List<PendingCommandRow> findOpenCommandsByViewKey(
      @Param("animeId") long animeId,
      @Param("viewAnimeId") String viewAnimeId,
      @Param("viewBoundary") String viewBoundary,
      @Param("viewLang") String viewLang,
      @Param("viewBlockType") String viewBlockType);

  /**
   * 아직 소화되지 않은 소스 매핑 확정 명령 전량 — 소스 매핑 목록의 대기 표시 재료다.
   *
   * <p>목록을 만들 때 <strong>함께</strong> 읽는다. 대기 여부를 묻는 조회를 따로 두면 두 응답의 시점이 어긋나 «목록엔 대기인데 카드엔 없음»이 생기고,
   * 화면은 같은 행을 두 번 확정하게 된다.
   *
   * <p>정렬을 걸지 않는다 — 소비하는 쪽이 소스와 소스측 키로 짝지어 쓰므로 순서에 뜻이 없다.
   */
  @Query(value = ContractViewSql.PENDING_SOURCE_MAPPING_SELECT, nativeQuery = true)
  List<PendingSourceMappingRow> findOpenSourceMappingCommands(@Param("animeId") long animeId);

  /**
   * 한 작품의 <strong>유형별</strong> 미소화 명령 전량 — 최근 적재순.
   *
   * <p>표기 등재 목록이 행마다 소화 대기를 접어 넣을 때 쓴다. 행마다 조회하지 않고 그 작품 것을 <strong>한 번</strong> 읽어 메모리에서 맞추는 것이 이
   * 메서드의 존재 이유다 — 행마다 부르면 전량 응답의 전제가 조용히 깨진다.
   *
   * <p>네이티브 조회가 아니라 엔티티 조회인 것은 대상 키와 후 값을 <strong>둘 다</strong> 쓰기 때문이다. 소스 매핑 축({@link
   * #findOpenSourceMappingCommands})은 짝짓기 키만 필요해 SQL이 값을 꺼내지만, 이쪽은 회수가 명령 번호까지 쓰므로 행 전체가 필요하다.
   *
   * <p>정렬이 있어야 같은 등재에 명령이 둘 이상 쌓였을 때 «최신 1건»이 실행마다 흔들리지 않는다.
   */
  List<AdminActivityView> findByAnimeIdAndCommandTypeAndActivityStateOrderByCreatedAtDesc(
      long animeId, String commandType, String activityState);

  /**
   * 한 작품의 <strong>유형 무리</strong> 미소화 명령 전량 — 최근 적재순, 동시각은 명령 번호로 끊는다.
   *
   * <p>등장인물 탭이 결정 8종을 한 번에 읽어 인물 행·출연 목록 행에 나눠 붙인다. 그 붙이기가 대상 키를 보고 갈리므로 행 전체가 필요해 엔티티 조회다({@link
   * #findByAnimeIdAndCommandTypeAndActivityStateOrderByCreatedAtDesc}와 같은 이유).
   */
  List<AdminActivityView>
      findByAnimeIdAndCommandTypeInAndActivityStateOrderByCreatedAtDescCommandIdAsc(
          long animeId, Collection<String> commandTypes, String activityState);

  /**
   * 아직 소화되지 않은 <strong>곡 링크 판정</strong> 명령 전량 — 자리당 1건 방어·회수·소화 대기 표시의 재료다.
   *
   * <p>그 작품 것을 <strong>한 번</strong> 읽어 메모리에서 자리별로 맞춘다({@link #findOpenSourceMappingCommands}와 같은
   * 규율). 자리 해소(두 갈래 대상 키 → 곡×플랫폼 한 좌표)는 SQL이 하므로 부르는 쪽은 좌표만 비교한다.
   *
   * <p>정렬을 두는 것은 같은 자리에 명령이 둘 이상 쌓였을 때(경합 창의 잔재) «최신 1건»이 실행마다 흔들리지 않게 하기 위해서다.
   */
  @Query(
      value = ContractViewSql.PENDING_SONG_JUDGMENT_SELECT + ContractViewSql.PENDING_COMMAND_ORDER,
      nativeQuery = true)
  List<PendingSongJudgmentRow> findOpenSongJudgments(@Param("animeId") long animeId);

  /**
   * 한 경계의 <strong>뷰별</strong> 미소화 명령 수 — 검수 목록의 자격 판정과 승인 사전 판정이 함께 쓴다.
   *
   * <p>행마다 묻지 않고 경계 단위로 한 번 집계한다({@link ContractViewSql#OPEN_COMMAND_COUNT_BY_VIEW}). 명령이 하나도 없는 뷰는
   * 결과에 행이 없고, 부르는 쪽이 그것을 0으로 읽는다.
   *
   * @param viewAnimeId 대상 뷰의 작품 — 경로의 작품과 같은 값을 문자열로 넘긴다(대상 키 대조가 문자열이다)
   * @param viewBoundary 대상 뷰의 경계 회차 문자열
   */
  @Query(value = ContractViewSql.OPEN_COMMAND_COUNT_BY_VIEW, nativeQuery = true)
  List<OpenCommandCountRow> countOpenCommandsByView(
      @Param("animeId") long animeId,
      @Param("viewAnimeId") String viewAnimeId,
      @Param("viewBoundary") String viewBoundary);

  /** 뷰 하나의 미소화 명령 수 — 언어·블록 종류가 그 뷰를 가리킨다(작품·경계는 질의 조건이라 여기 없다). */
  interface OpenCommandCountRow {

    String getLang();

    String getBlockType();

    long getOpenCount();
  }

  /**
   * 활동 기록 한 페이지 — 필터 3축을 걸고 창 자르기와 필터 결과 건수를 <strong>Spring Data가 함께</strong> 낸다.
   *
   * <p>{@code LIMIT}·{@code OFFSET}을 손으로 붙이지 않는 이유는 대시보드 목록과 같다 — 페이지 번호를 오프셋으로 옮기는 셈과 건수를 세는 호출이
   * 각자 살면 «건수는 47인데 3페이지가 비었다» 같은 형태로만 드러난다. 정렬은 SQL이 고정하므로 정렬 없는 페이지 요청만 넘긴다.
   *
   * <p>선택 축의 «안 건다» 값은 {@code NULL}이 아니다 — 근거와 형태는 {@link ContractViewSql#ACTIVITY_COMMAND_FILTER}
   * 참조.
   *
   * @param commandTypes 쉼표로 이은 명령 유형 목록. 빈 문자열이면 갈래를 걸지 않는다
   * @param actorPattern 적재자 이름에 걸 소문자 {@code LIKE} 패턴. 와일드카드는 이미 이스케이프돼 있다
   * @param createdFrom 적재 시각 하한(포함)
   * @param createdBefore 적재 시각 상한(미포함)
   * @param pageable 0부터 세는 페이지 요청. 범위를 넘어서면 내용이 빈 페이지가 오고 그것도 정상 응답이다
   */
  @Query(
      value =
          ContractViewSql.ACTIVITY_COMMAND_SELECT
              + ContractViewSql.ACTIVITY_COMMAND_FILTER
              + ContractViewSql.ACTIVITY_COMMAND_ORDER,
      countQuery = ContractViewSql.ACTIVITY_COMMAND_COUNT + ContractViewSql.ACTIVITY_COMMAND_FILTER,
      nativeQuery = true)
  Page<CommandActivityRow> findCommandPage(
      @Param("animeId") long animeId,
      @Param("commandTypes") String commandTypes,
      @Param("actorPattern") String actorPattern,
      @Param("createdFrom") Instant createdFrom,
      @Param("createdBefore") Instant createdBefore,
      Pageable pageable);

  /** 활동 기록 요약 셋 — 작품 전체 기준. 집계 쿼리라 명령이 0건이어도 행 하나가 온다(값이 전부 0인 행이다). */
  @Query(value = ContractViewSql.ACTIVITY_COMMAND_SUMMARY, nativeQuery = true)
  CommandSummaryRow findCommandSummary(@Param("animeId") long animeId);

  /**
   * 한 작품의 <strong>보강 판정</strong> 명령 — 승격·반려 두 유형을 한 번에 읽는다. 최근 적재순.
   *
   * <p>세 자리가 이 한 메서드를 인자만 바꿔 쓴다: 목록의 판정 축({@code (작품, —, open)}) · 적재의 재판정 방어({@code (작품, 후보,
   * open)}) · 회수의 세 갈래 판정({@code (작품, 후보, —)}). 행마다 조회하지 않고 그 작품 것을 <strong>한 번</strong> 읽는 규율은 표기
   * 등재 목록({@link #findByAnimeIdAndCommandTypeAndActivityStateOrderByCreatedAtDesc})과 같다.
   *
   * <p>네이티브 조회인 것은 후보 식별자를 대상 키에서 꺼내야 하고 유형 둘을 한 번에 걸어야 하기 때문이다 — 둘 다 파생 조회로는 표현되지 않는다.
   *
   * @param candidateId 지목할 후보. {@code null}이면 그 작품의 판정 명령 전량이다
   * @param activityState 좁힐 산출 상태. {@code null}이면 상태를 가리지 않는다
   */
  @Query(
      value =
          ContractViewSql.ENRICHMENT_DECISION_SELECT + ContractViewSql.ENRICHMENT_DECISION_ORDER,
      nativeQuery = true)
  List<EnrichmentDecisionRow> findEnrichmentDecisions(
      @Param("animeId") long animeId,
      @Param("candidateId") String candidateId,
      @Param("activityState") String activityState);

  /**
   * 보강 판정 명령 한 줄 — 판정 축을 만들고 회수 대상을 고르는 데 필요한 다섯 칸.
   *
   * <p>명령 번호는 회수가 계약에 넘기는 유일한 지목 값이고, 후보 식별자는 후보 행과 짝짓는 축이며, 유형은 판정 축의 값을, 상태는 회수의 갈래를 정한다. 적재 시각은
   * 「최신 1건」을 고르는 축이다. 그 밖의 칸은 이 탭이 쓰지 않는다 — <strong>명령 번호를 응답에 싣지 않으므로</strong> 나머지를 들 이유가 없다.
   */
  interface EnrichmentDecisionRow {

    UUID getCommandId();

    /** 명령 유형 — 판정 축의 값이 여기서 나온다. */
    String getCommandType();

    /** 대상 키에서 꺼낸 후보 식별자 문자열. 계약이 이 두 유형의 대상 키 형태를 강제하므로 늘 실린다. */
    String getCandidateId();

    /** 산출 상태. 계약 값 그대로 나른다 — 회수의 세 갈래가 이 값으로 갈린다. */
    String getActivityState();

    Instant getCreatedAt();
  }

  /**
   * 활동 기록 한 줄 — 뷰 컬럼 16종 그대로에 라벨 재료 둘. 별칭이 곧 계약이다.
   *
   * <p>값의 뜻은 계약 뷰의 컬럼 설명({@code admin-contract-reference.md} §3.3)이 정본이고 여기서 재서술하지 않는다. {@code
   * jsonb} 세 칸은 원문 문자열이다 — 응답이 그대로 JSON 값으로 싣는다.
   */
  interface CommandActivityRow {

    UUID getCommandId();

    long getAnimeId();

    /** 명령 유형. 닫힌 열거로 받지 않는다 — 계약이 값을 늘려도 목록이 서야 한다. */
    String getCommandType();

    String getTargetKey();

    String getCorrection();

    String getPrior();

    String getInstruction();

    String getReason();

    String getActorName();

    Instant getCreatedAt();

    boolean getFulfilled();

    Instant getFulfilledAt();

    Instant getCanceledAt();

    String getCanceledBy();

    String getCancelReason();

    /** 산출 상태. 계약 값 그대로 나른다 — 유형과 같은 이유로 문자열이다. */
    String getActivityState();

    /** 표기 교정 대상의 영어 원 표면. 등재가 없으면 {@code null}이다. */
    String getGlossarySurfaceEn();

    /** 삽입곡 링크 명령이 가리키는 링크의 플랫폼. 링크 행을 못 찾으면 {@code null}이다. */
    String getSongPlatform();
  }

  /** 활동 기록 요약 한 행 — 작품 전체 건수·소화 대기·취소. */
  interface CommandSummaryRow {

    long getTotalCount();

    long getOpenCount();

    long getCanceledCount();
  }

  /**
   * 미소화 명령 한 줄 — 별칭이 곧 계약이다.
   *
   * <p>{@code snake_case} 별칭 규칙과 값의 정본은 {@link RegisteredAnimeViewRepository.RegisteredAnimeRow}
   * 참조.
   */
  interface PendingCommandRow {

    UUID getCommandId();

    /** 명령 유형. 닫힌 열거로 받지 않는다 — 계약이 값을 늘려도 목록이 서야 한다. */
    String getCommandType();

    /** 대상 키의 JSON 원문. 라벨 조립기가 유형에 맞춰 읽는다. */
    String getTargetKey();

    /**
     * 후 값의 JSON 원문 — 값 교정의 방식(이 뷰만 고치기·원천 사실 고치기·항목 삭제·회차 사실 삭제·카드 삭제)과 원천 사실 좌표를 가르는 재료다. 없으면
     * {@code null}이다.
     */
    String getCorrection();

    Instant getCreatedAt();

    /** 적재자 — 화면이 «내 명령»을 가른다. */
    String getActorName();

    /** 마지막 소화 실패 종류 — 실패한 적 없거나 실패 뒤 성공했으면 {@code null}이다. */
    String getLastDigestFailure();

    /** 그 실패 시각. */
    Instant getLastDigestFailedAt();

    /** 표기 교정 대상의 한국어 표기. 등재가 없거나 표기를 확보하지 못했으면 {@code null}이다. */
    String getGlossaryDisplayKo();

    /** 표기 교정 대상의 영어 원 표면 — 한국어 표기가 비었을 때 사람이 읽을 수 있는 마지막 이름이다. */
    String getGlossarySurfaceEn();

    /** 삽입곡 링크 명령이 가리키는 링크의 플랫폼. 링크 행을 못 찾으면 {@code null}이다. */
    String getSongPlatform();
  }

  /**
   * 소화를 기다리는 곡 링크 판정 한 줄.
   *
   * <p>자리 좌표(곡 키·플랫폼)는 SQL이 두 갈래 대상 키를 접은 값이다 — 링크 행이 사라진 명령은 좌표가 비는 채로 실리고, 그 한 건 때문에 조회가 죽지 않는다.
   */
  interface PendingSongJudgmentRow {

    /** 명령 번호 — 회수가 계약에 넘기는 유일한 지목 값이다. */
    UUID getCommandId();

    /** 명령 유형({@code song_link_confirm}·{@code song_link_reject}) — 소화 대기 표시가 갈래를 읽는다. */
    String getCommandType();

    /** 자리의 곡 축. 대상 링크 행이 사라졌으면 {@code null}이다. */
    String getSongKey();

    /** 자리의 플랫폼 축. 대상 링크 행이 사라졌으면 {@code null}이다. */
    String getPlatform();

    /** 수기 신규가 적재해 둔 교정값 URL. 승인·반려 명령은 {@code null}이다. */
    String getManualUrl();

    Instant getCreatedAt();
  }

  /**
   * 소화를 기다리는 소스 매핑 확정 한 줄.
   *
   * <p>대상 키에서 꺼낸 두 값이 목록 행과 이 명령을 잇는 축이다 — 계약이 그 유형의 대상 키 형태를 강제하므로 두 값은 늘 실린다.
   */
  interface PendingSourceMappingRow {

    /** 확정 대상의 소스 어댑터 이름. */
    String getSource();

    /** 확정 대상의 소스측 키. */
    String getSourceKey();

    /** 어드민이 지정해 둔 통산 회차 — 대기 표시가 «몇 화로 확정했는가»까지 말하게 하는 값이다. */
    Integer getPendingOrdinal();
  }
}
