package com.yris.admin.review.service;

import com.yris.admin.common.contract.ViewKey;
import com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql;
import com.yris.admin.review.dto.interdomain.command.EnqueueReviewCommand;
import com.yris.admin.review.exception.ReviewException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * 명령 적재 요청의 검증 표 — 유형·사유·지침·교정값의 형태를 한 벌로 판정한다.
 *
 * <p><strong>교정값의 값은 대조하지 않는다.</strong> 카드 구조를 서버가 알기 시작하면 블록 계약이 바뀔 때마다 서버를 다시 짜야 한다. 여기서 하는 일은 형태
 * 판정이다 — 교정 방식(이 뷰만·원천 사실·카드 삭제)을 고르고, 방식마다 와이어 키가 형태를 갖췄는지 보고, 근원 사실 축(접기 키·사실 안 경로·회차·삭제)이 화면에서
 * 어느 표기로 와도 거절한다. 근원 축은 서버가 카드 대응에서 채운다({@link CorrectionTargetResolver}). 뷰 직접 교정은 통과한 두 키를 여기서 계약
 * 표기로 접어 싣는다 — 소화기가 계약 표기 밖 키를 명시 거부하므로 표기를 접지 않으면 적재는 되는데 소화가 영영 실패한다.
 *
 * <p>근원 두 방식은 번역 뷰에서도 받는다 — 검수자는 한국어 화면에서 지적하고 영어 원문을 고쳐 넣는다. 대신 원천 사실 고치기의 새 값에 한글이 있으면 거절한다. 사실은
 * 영어로 저장되므로 번역문이 원천에 섞이면 안 된다.
 *
 * <p>모르는 최상위 키도 거절한다. 두 키만 골라 싣고 나머지를 조용히 버리면, 오타 키를 실은 어드민은 교정이 반영된 줄 안다.
 */
@Service
public class CommandRequestValidator {

  /** 이 표면이 여는 명령 유형 3종 — 내림 계열은 다른 탭 소유다. */
  private static final Set<String> COMMAND_TYPES =
      Set.of(
          ContractFunctionSql.BLOCK_REGEN,
          ContractFunctionSql.DELTA_CORRECT,
          ContractFunctionSql.RETRANSLATE);

  /** 수리 지침을 실을 수 있는 유형 — 재생성형 둘. */
  private static final Set<String> INSTRUCTION_TYPES =
      Set.of(ContractFunctionSql.BLOCK_REGEN, ContractFunctionSql.RETRANSLATE);

  /** 사유 상한 — 명령 취소와 같은 규칙이다. */
  private static final int REASON_MAX_LENGTH = 1_000;

  /** 수리 지침 상한 — 저작 텍스트 상한 관례. */
  private static final int INSTRUCTION_MAX_LENGTH = 4_000;

  /**
   * 값 교정을 닫아 두는 블록 — 사실이 자막 추출이 아니라 수집 자산의 거울인 블록.
   *
   * <p>삽입곡 정리의 사실은 곡 자산 표를 잡마다 다시 비추므로, 뷰든 사실이든 여기서 고친 값은 다음 수집이 자산 값으로 조용히 되돌린다. 곡 값의 정본 통로는 곡
   * 저장이다. 서버가 블록 의미를 아는 유일한 자리라 목록은 이 상수 하나로 묶는다.
   */
  private static final Set<String> CORRECTION_BLOCKED_BLOCK_TYPES = Set.of("music-releases");

  /** 와이어 표기 — 게시본 안 카드 경로. */
  static final String VIEW_PATH = "viewPath";

  /** 와이어 표기 — 고칠 필드 매핑. */
  static final String CORRECTED_FIELDS = "correctedFields";

  /** 와이어 표기 — 원천 사실 고치기에서 고른 회차 사실의 순번. 회차·사실 경로는 서버가 이 순번으로 카드 대응에서 다시 읽는다. */
  static final String SOURCE_INDEX = "sourceIndex";

  /** 와이어 표기 — 교정 방식. 생략은 뷰 직접 교정이다(이 키가 생기기 전 화면과 같은 의미). */
  static final String MODE = "mode";

  /** 계약 표기 — 소화기가 받는 키 이름. */
  private static final String CONTRACT_VIEW_PATH = "view_path";

  private static final String CONTRACT_CORRECTED_FIELDS = "corrected_fields";

  /**
   * 근원 사실 교정 축 — 화면에서는 와이어·계약 어느 표기로 와도 거절한다.
   *
   * <p>근원 방식이라도 화면은 이 축을 보내지 않는다. 서버가 카드 경로로 카드 대응을 다시 읽어 채우므로, 화면이 옮겨 적은 키는 쓸 데가 없고 오기만 들인다.
   */
  private static final Set<String> SOURCE_AXIS_KEYS =
      Set.of(
          "foldKey",
          "fold_key",
          "factPath",
          "fact_path",
          "episodeOrdinal",
          "episode_ordinal",
          "remove");

  private final ObjectMapper objectMapper;

  public CommandRequestValidator(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
  }

  /**
   * 검증 표를 통과한 적재 재료.
   *
   * @param commandType 명령 유형
   * @param target 대상 뷰
   * @param reason 트림한 사유
   * @param instruction 트림한 수리 지침. 없으면 {@code null}
   * @param correction 값 교정의 방식·카드·고칠 필드. 값 교정이 아니면 {@code null}
   */
  public record ValidatedCommand(
      String commandType,
      ViewKey target,
      String reason,
      String instruction,
      ValidatedCorrection correction) {

    /** 계약 표기로 접은 뷰 직접 교정값 JSON. 값 교정이 아니거나 근원 방식이면 {@code null}이다(근원 방식은 카드 대응을 읽은 뒤 접는다). */
    public String correctionJson() {
      return correction == null ? null : correction.viewCorrectionJson();
    }
  }

  /**
   * 값 교정 재료.
   *
   * @param mode 교정 방식
   * @param viewPath 화면이 지목한 게시본 안 카드 경로
   * @param correctedFields 고칠 필드 매핑. 카드 삭제면 {@code null}
   * @param viewCorrectionJson 뷰 직접 교정이면 계약 표기로 접은 JSON, 근원 방식이면 {@code null}
   * @param sourceIndex 원천 사실 고치기에서 고른 회차 사실의 순번(카드 대응 {@code sources}의 0부터). 생략이면 {@code null}
   */
  public record ValidatedCorrection(
      CorrectionMode mode,
      String viewPath,
      Map<String, Object> correctedFields,
      String viewCorrectionJson,
      Integer sourceIndex) {}

  /**
   * 검증한다.
   *
   * @throws ReviewException 유형·사유·지침·교정값 위반은 {@code invalid-request}, 대상 뷰 키 형식 위반은 {@code
   *     invalid-query}
   */
  public ValidatedCommand validate(EnqueueReviewCommand command) {
    String commandType = commandType(command.commandType());
    ViewKey target = target(command.viewKey());
    // 재번역은 번역 뷰만 — 원어 판에는 지울 번역이 없어 소화기가 명시 거부한다. 적재 전에 같은 선을 긋는다.
    if (ContractFunctionSql.RETRANSLATE.equals(commandType)
        && ApprovalPolicy.SOURCE_LANG.equals(target.lang())) {
      throw ReviewException.invalidRequest(
          "%s is not accepted for source-language (%s) views: there is no translation to evict"
              .formatted(ContractFunctionSql.RETRANSLATE, ApprovalPolicy.SOURCE_LANG));
    }
    if (ContractFunctionSql.DELTA_CORRECT.equals(commandType)
        && CORRECTION_BLOCKED_BLOCK_TYPES.contains(target.blockType())) {
      throw ReviewException.invalidRequest(
          "%s is not accepted for collected blocks (%s): the song registry is the source of truth"
              .formatted(ContractFunctionSql.DELTA_CORRECT, target.blockType()));
    }
    String reason = reason(command.reason());
    String instruction = instruction(commandType, command.instruction());
    ValidatedCorrection correction = correction(commandType, target, command.correction());
    return new ValidatedCommand(commandType, target, reason, instruction, correction);
  }

  private static String commandType(String raw) {
    if (raw == null || !COMMAND_TYPES.contains(raw)) {
      throw ReviewException.invalidRequest(
          "commandType must be one of %s: %s".formatted(COMMAND_TYPES, raw));
    }
    return raw;
  }

  private static ViewKey target(String raw) {
    try {
      return ViewKey.parse(raw);
    } catch (IllegalArgumentException exception) {
      throw ReviewException.invalidQuery(exception.getMessage());
    }
  }

  /** 필수 사유 — 트림 후 비면 «적지 않은 것»이다. 공백만 넣어 필수를 우회하는 길을 남기지 않는다. */
  private static String reason(String raw) {
    if (raw == null || raw.isBlank()) {
      throw ReviewException.invalidRequest("reason is required");
    }
    String reason = raw.trim();
    if (reason.length() > REASON_MAX_LENGTH) {
      throw ReviewException.invalidRequest(
          "reason must be at most %d characters: %d".formatted(REASON_MAX_LENGTH, reason.length()));
    }
    return reason;
  }

  /**
   * 수리 지침 — 재생성형에는 필수, 값 교정에는 금지.
   *
   * <p>지침 없는 재생성은 개선 신호 없는 재추첨이라 대개 같은 산출을 새 판으로 쌓고 초안으로 내릴 뿐이다. 무엇이 틀렸고 어떻게 바뀌어야 하는지가 실려야 그 재생성
   * 1회가 의미를 갖는다. 계약 함수 인자는 그대로 선택이고, 필수는 이 표면이 긋는다.
   */
  private static String instruction(String commandType, String raw) {
    boolean regenerative = INSTRUCTION_TYPES.contains(commandType);
    if (raw == null || raw.isBlank()) {
      if (regenerative) {
        throw ReviewException.invalidRequest(
            "instruction is required for %s: %s".formatted(INSTRUCTION_TYPES, commandType));
      }
      return null;
    }
    if (!regenerative) {
      throw ReviewException.invalidRequest(
          "instruction is only accepted for %s: %s".formatted(INSTRUCTION_TYPES, commandType));
    }
    String instruction = raw.trim();
    if (instruction.length() > INSTRUCTION_MAX_LENGTH) {
      throw ReviewException.invalidRequest(
          "instruction must be at most %d characters: %d"
              .formatted(INSTRUCTION_MAX_LENGTH, instruction.length()));
    }
    return instruction;
  }

  /** 교정값 — 값 교정에만 필수이고 다른 유형에서는 있으면 거절이다. 방식을 고르고 형태를 본다. */
  private ValidatedCorrection correction(
      String commandType, ViewKey target, Map<String, Object> raw) {
    boolean deltaCorrect = ContractFunctionSql.DELTA_CORRECT.equals(commandType);
    if (!deltaCorrect) {
      if (raw != null) {
        throw ReviewException.invalidRequest(
            "correction is only accepted for %s: %s"
                .formatted(ContractFunctionSql.DELTA_CORRECT, commandType));
      }
      return null;
    }
    if (raw == null) {
      throw ReviewException.invalidRequest(
          "correction is required for %s".formatted(ContractFunctionSql.DELTA_CORRECT));
    }
    CorrectionMode mode = mode(raw.get(MODE));
    boolean takesFields = mode != CorrectionMode.REMOVE;
    for (String key : raw.keySet()) {
      if (SOURCE_AXIS_KEYS.contains(key)) {
        throw ReviewException.invalidRequest(
            "correction must not carry the source-fact axis (%s) — the server resolves it from the card: %s"
                .formatted(SOURCE_AXIS_KEYS, key));
      }
      boolean known =
          MODE.equals(key)
              || VIEW_PATH.equals(key)
              || (takesFields && CORRECTED_FIELDS.equals(key))
              || (mode == CorrectionMode.SOURCE && SOURCE_INDEX.equals(key));
      if (!known) {
        throw ReviewException.invalidRequest(
            "correction has an unknown key for mode %s: %s".formatted(mode.wire(), key));
      }
    }
    if (!(raw.get(VIEW_PATH) instanceof String viewPath)) {
      throw ReviewException.invalidRequest("correction.viewPath must be a string");
    }
    if (!takesFields) {
      return new ValidatedCorrection(mode, viewPath, null, null, null);
    }
    if (!(raw.get(CORRECTED_FIELDS) instanceof Map<?, ?> correctedFields)
        || correctedFields.isEmpty()) {
      throw ReviewException.invalidRequest("correction.correctedFields must be a non-empty object");
    }
    Map<String, Object> fields = new LinkedHashMap<>();
    correctedFields.forEach((name, value) -> fields.put(String.valueOf(name), value));
    if (mode == CorrectionMode.SOURCE) {
      SourceValueRules.requireNoHangul(fields, CORRECTED_FIELDS);
      return new ValidatedCorrection(mode, viewPath, fields, null, sourceIndex(raw));
    }
    Map<String, Object> folded = new LinkedHashMap<>();
    folded.put(CONTRACT_VIEW_PATH, viewPath);
    folded.put(CONTRACT_CORRECTED_FIELDS, correctedFields);
    return new ValidatedCorrection(
        mode, viewPath, fields, objectMapper.writeValueAsString(folded), null);
  }

  /** 회차 사실 순번 — 생략 가능, 있으면 0 이상 정수. */
  private static Integer sourceIndex(Map<String, Object> raw) {
    Object value = raw.get(SOURCE_INDEX);
    if (value == null) {
      return null;
    }
    if (value instanceof Integer index && index >= 0) {
      return index;
    }
    throw ReviewException.invalidRequest(
        "correction.sourceIndex must be a non-negative integer: %s".formatted(value));
  }

  /** 방식 — 생략은 뷰 직접 교정, 문자열이 아니거나 모르는 값은 요청 위반이다. */
  private static CorrectionMode mode(Object raw) {
    if (raw == null) {
      return CorrectionMode.VIEW;
    }
    if (raw instanceof String wire) {
      Optional<CorrectionMode> mode = CorrectionMode.fromWire(wire);
      if (mode.isPresent()) {
        return mode.get();
      }
    }
    throw ReviewException.invalidRequest(
        "correction.mode must be one of [view, source, remove]: %s".formatted(raw));
  }
}
