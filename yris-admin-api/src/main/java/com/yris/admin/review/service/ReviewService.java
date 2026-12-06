package com.yris.admin.review.service;

import com.yris.admin.common.contract.ViewKey;
import com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql;
import com.yris.admin.review.dto.interdomain.command.ConfirmQuarantineHoldCommand;
import com.yris.admin.review.dto.interdomain.command.EnqueueReviewCommand;
import com.yris.admin.review.dto.interdomain.command.PromoteViewsCommand;
import com.yris.admin.review.dto.interdomain.command.SelectActiveVersionCommand;
import com.yris.admin.review.dto.interdomain.query.ReviewQueueQuery;
import com.yris.admin.review.dto.interdomain.query.ViewVersionQuery;
import com.yris.admin.review.dto.interdomain.result.CommandEnqueueResult;
import com.yris.admin.review.dto.interdomain.result.ReviewQueueResult;
import com.yris.admin.review.dto.interdomain.result.ReviewViewDetailResult;
import com.yris.admin.review.dto.interdomain.result.ViewVersionPayloadResult;
import com.yris.admin.review.dto.interdomain.result.ViewVersionsResult;
import com.yris.admin.review.exception.ReviewException;
import com.yris.admin.review.service.CommandRequestValidator.ValidatedCommand;
import com.yris.admin.review.service.CorrectionTargetResolver.ResolvedCorrection;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * 검수 작업대 조회 4종·조작 4종의 진입점 — <strong>검증하고, 읽거나 부른다</strong>.
 *
 * <p>검증을 여기서 하는 것은 슬러그를 지키기 위해서다. 형식 위반을 프레임워크에 맡기면 응답의 오류 종류가 카탈로그 밖 값으로 덮여, 화면이 «언어를 안 보냈다»(조회
 * 파라미터 위반)와 «본문이 깨졌다»(요청 위반)를 가를 수 없다.
 *
 * <p>뷰 키는 공용 파서 하나를 탄다 — 개요 탭의 미소화 명령 좁히기와 같은 판정이라, 한 곳에서 통과한 키가 다른 곳에서 거절되는 어긋남이 없다. 파서는 어휘(언어
 * 2종·블록 10종)를 검사하지 않는다: 조회는 0행이 부재로, 조작은 계약 함수의 거절이 요청 위반으로 접힌다.
 *
 * <p>트랜잭션 경계를 직접 열지 않는다. 읽기와 쓰기는 파이프라인 저장소 경계를 아는 아래 둘이 연다.
 */
@Service
public class ReviewService {

  /** 이 표면이 여는 전이 목표 — 게시 마킹·내림은 작품 게시 탭 소유다. */
  private static final Set<String> TARGET_STATUSES =
      Set.of(
          ContractFunctionSql.STATUS_VALIDATED,
          ContractFunctionSql.STATUS_APPROVED,
          ContractFunctionSql.STATUS_DRAFT);

  /** 한 건만 받는 전이 — 계약이 검역 해제와 승인 취소를 원자로 묶지 않는다. */
  private static final Set<String> SINGLE_KEY_TARGETS =
      Set.of(ContractFunctionSql.STATUS_VALIDATED, ContractFunctionSql.STATUS_DRAFT);

  /** 사유의 상한 — 감사 기록에 남는 자유 서식 값이고, 화면 입력란이 감당할 길이를 서버가 못 박는다. */
  private static final int REASON_MAX_LENGTH = 1_000;

  private final ReviewQueueReader reviewQueueReader;
  private final ReviewContractGateway reviewContractGateway;
  private final CommandRequestValidator commandRequestValidator;
  private final CharacterImageUrlResolver characterImageUrlResolver;
  private final CorrectionTargetResolver correctionTargetResolver;

  public ReviewService(
      ReviewQueueReader reviewQueueReader,
      ReviewContractGateway reviewContractGateway,
      CommandRequestValidator commandRequestValidator,
      CharacterImageUrlResolver characterImageUrlResolver,
      CorrectionTargetResolver correctionTargetResolver) {
    this.reviewQueueReader = reviewQueueReader;
    this.reviewContractGateway = reviewContractGateway;
    this.commandRequestValidator = commandRequestValidator;
    this.characterImageUrlResolver = characterImageUrlResolver;
    this.correctionTargetResolver = correctionTargetResolver;
  }

  /** 목록 — 언어는 필수, 경계와 미검수 필터는 선택이다. */
  public ReviewQueueResult queue(ReviewQueueQuery query) {
    long animeId = requireAnimeId(query.animeId());
    String lang = requiredLang(query.lang());
    Integer boundary = optionalPositive(query.boundary(), "boundary");
    boolean unreviewedOnly = optionalFlag(query.unreviewedOnly(), "unreviewedOnly");
    return reviewQueueReader.queue(animeId, boundary, lang, unreviewedOnly);
  }

  /** 상세 — 판정 재료 전부. 인물 이미지는 화면이 바로 그릴 완성 주소로 바꿔 싣는다. */
  public ReviewViewDetailResult detail(String viewKey) {
    ViewKey key = parseKey(viewKey);
    ReviewViewDetailResult result = reviewQueueReader.detail(key);
    characterImageUrlResolver.resolve(key.blockType(), result.payload());
    return result;
  }

  /** 판 이력 — 본문 없이. */
  public ViewVersionsResult versions(String viewKey) {
    return reviewQueueReader.versions(parseKey(viewKey));
  }

  /** 고른 판의 본문. 인물 이미지는 상세와 같이 완성 주소로 바꾼다. */
  public ViewVersionPayloadResult version(ViewVersionQuery query) {
    ViewKey viewKey = parseKey(query.viewKey());
    Integer version = optionalPositive(query.version(), "version");
    if (version == null) {
      throw ReviewException.invalidQuery("version is required");
    }
    ViewVersionPayloadResult result = reviewQueueReader.version(viewKey, version);
    characterImageUrlResolver.resolve(viewKey.blockType(), result.payload());
    return result;
  }

  /**
   * 상태 전이 — 승인은 여럿, 검역 해제·승인 취소는 하나만.
   *
   * <p>중복 키는 접는다. 계약이 같은 4튜플의 중복 요청을 «요청 수와 전이 수가 다르다»로 전량 거절하는데, 화면이 같은 뷰를 두 번 고른 것이 그 거절을 받을 이유는
   * 없다.
   */
  public void promote(PromoteViewsCommand command) {
    String targetStatus = command.targetStatus();
    if (targetStatus == null || !TARGET_STATUSES.contains(targetStatus)) {
      throw ReviewException.invalidRequest(
          "targetStatus must be one of %s: %s".formatted(TARGET_STATUSES, targetStatus));
    }
    List<ViewKey> viewKeys = parseKeys(command.viewKeys());
    if (SINGLE_KEY_TARGETS.contains(targetStatus) && viewKeys.size() != 1) {
      throw ReviewException.invalidRequest(
          "transition to %s accepts exactly one viewKey: %d"
              .formatted(targetStatus, viewKeys.size()));
    }
    reviewContractGateway.promote(
        viewKeys, targetStatus, optionalReason(command.reason()), command.actorName());
  }

  /** 검역 유지 확인 — 사유를 받지 않는다. */
  public void confirmQuarantineHold(ConfirmQuarantineHoldCommand command) {
    reviewContractGateway.confirmQuarantineHold(parseKey(command.viewKey()), command.actorName());
  }

  /** 대표 판 지정 — 판 번호는 양의 정수여야 한다. */
  public void selectActiveVersion(SelectActiveVersionCommand command) {
    ViewKey viewKey = parseKey(command.viewKey());
    Integer version = command.version();
    if (version == null || version < 1) {
      throw ReviewException.invalidRequest(
          "version must be a positive integer: %s".formatted(version));
    }
    reviewContractGateway.selectActiveVersion(viewKey, version, command.actorName());
  }

  /**
   * 명령 적재 — 검증 표를 통과한 재료만 계약에 넘긴다.
   *
   * <p>값 교정은 카드 대응을 읽어 계약 교정값으로 접고 사유 앞에 요약을 붙인 뒤 넘긴다. 카드 삭제는 계약 대상 경계가 화면의 뷰와 다르다(진행 회차) — 실존 판정은
   * 그래도 화면의 뷰로 한다.
   */
  public CommandEnqueueResult enqueue(EnqueueReviewCommand command) {
    ValidatedCommand validated = commandRequestValidator.validate(command);
    if (validated.correction() == null) {
      return new CommandEnqueueResult(
          reviewContractGateway.enqueue(
              validated.commandType(),
              validated.target(),
              validated.target(),
              validated.reason(),
              validated.instruction(),
              null,
              command.actorName()));
    }
    ResolvedCorrection resolved =
        correctionTargetResolver.resolve(
            validated.target(), validated.correction(), validated.reason());
    return new CommandEnqueueResult(
        reviewContractGateway.enqueue(
            validated.commandType(),
            validated.target(),
            resolved.targetKey(),
            resolved.reason(),
            validated.instruction(),
            resolved.correctionJson(),
            command.actorName()));
  }

  /**
   * 경로 식별자가 양수인가.
   *
   * <p>«없는 작품»으로 접지 않는다. 실제 원인이 호출 조립이면 화면이 목록을 다시 받아도 아무것도 고쳐지지 않는다.
   */
  private static long requireAnimeId(long animeId) {
    if (animeId <= 0) {
      throw ReviewException.invalidRequest(
          "animeId must be a positive integer: %d".formatted(animeId));
    }
    return animeId;
  }

  /** 언어는 필수다 — 기본 착지 언어는 화면 몫이라 서버가 지어내지 않는다. */
  private static String requiredLang(String raw) {
    if (raw == null || raw.isBlank()) {
      throw ReviewException.invalidQuery("lang is required");
    }
    return raw.trim();
  }

  /** 선택 양의 정수 — 생략은 «지정하지 않음»이고, 형식 위반은 조회 파라미터 위반이다. */
  private static Integer optionalPositive(String raw, String field) {
    if (raw == null || raw.isBlank()) {
      return null;
    }
    int value;
    try {
      value = Integer.parseInt(raw.trim());
    } catch (NumberFormatException exception) {
      throw ReviewException.invalidQuery("%s must be a positive integer: %s".formatted(field, raw));
    }
    if (value < 1) {
      throw ReviewException.invalidQuery("%s must be a positive integer: %s".formatted(field, raw));
    }
    return value;
  }

  /** 선택 참/거짓 — 생략은 거짓이고, 소문자 두 낱말 밖은 조회 파라미터 위반이다(계약 문면 그대로 — 대소문자 관용을 두지 않는다). */
  private static boolean optionalFlag(String raw, String field) {
    if (raw == null || raw.isBlank()) {
      return false;
    }
    String value = raw.trim();
    if (value.equals("true")) {
      return true;
    }
    if (value.equals("false")) {
      return false;
    }
    throw ReviewException.invalidQuery("%s must be true or false: %s".formatted(field, raw));
  }

  private static ViewKey parseKey(String raw) {
    try {
      return ViewKey.parse(raw);
    } catch (IllegalArgumentException exception) {
      throw ReviewException.invalidQuery(exception.getMessage());
    }
  }

  /** 대상 목록 — 비면 요청 위반, 원소 형식 위반은 공용 파서와 같은 조회 파라미터 위반, 중복은 순서를 지키며 접는다. */
  private static List<ViewKey> parseKeys(List<String> raw) {
    if (raw == null || raw.isEmpty()) {
      throw ReviewException.invalidRequest("viewKeys must contain at least one viewKey");
    }
    Set<ViewKey> unique = new LinkedHashSet<>();
    for (String key : raw) {
      unique.add(parseKey(key));
    }
    return new ArrayList<>(unique);
  }

  /** 선택 사유 — 없으면 없는 대로 통과시키고, 있으면 상한만 본다. */
  private static String optionalReason(String raw) {
    if (raw == null || raw.isBlank()) {
      return null;
    }
    String reason = raw.trim();
    if (reason.length() > REASON_MAX_LENGTH) {
      throw ReviewException.invalidRequest(
          "reason must be at most %d characters: %d".formatted(REASON_MAX_LENGTH, reason.length()));
    }
    return reason;
  }
}
