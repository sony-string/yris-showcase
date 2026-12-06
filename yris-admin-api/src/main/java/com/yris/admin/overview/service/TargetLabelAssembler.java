package com.yris.admin.overview.service;

import com.yris.admin.common.contract.SourceFactScope;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 명령이 <strong>무엇에 대한 것인지</strong>를 사람이 읽는 한 줄로 만든다.
 *
 * <p>조립을 서버가 하는 이유는 대상 키가 기계용 값이기 때문이다 — 뷰 4튜플·엔티티 식별자·링크 식별자는 화면이 이름 사전을 따로 들지 않는 한 풀 수 없고, 그 사전을
 * 클라이언트마다 만들면 같은 명령이 화면마다 다른 이름으로 불린다.
 *
 * <p><strong>이 조립기는 절대 실패하지 않는다.</strong> 유형을 모르면 유형 슬러그와 대상 키 요약으로, 블록을 모르면 슬러그 그대로, 이름 조인이 비면 식별자
 * 원형으로 접는다. 라벨은 목록의 장식이지 목록의 조건이 아니다 — 계약이 유형을 하나 늘렸다는 이유로 미소화 명령 카드가 통째로 비면 어드민은 그 작품에서 아무것도 할 수
 * 없게 된다.
 *
 * <p>표시 어휘 두 벌(블록 이름·플랫폼 이름)을 여기 두는 것도 같은 규율 아래 있다: <strong>아는 값만 옮기고 모르는 값은 그대로 통과시킨다.</strong> 닫힌
 * 열거로 받아 «알 수 없는 값»에서 터지는 형태를 만들지 않는다.
 */
@Service
public class TargetLabelAssembler {

  /** 가이드 블록 열 종류의 한국어 표기. 여기 없는 값은 슬러그가 그대로 라벨에 선다. */
  private static final Map<String, String> BLOCK_DISPLAY_NAMES =
      Map.ofEntries(
          Map.entry("episode-summary", "회차별 요약"),
          Map.entry("character-graph", "인물 관계도"),
          Map.entry("season-summary", "시즌별 요약"),
          Map.entry("clue-board", "단서 정리"),
          Map.entry("timeline", "최근 타임라인"),
          Map.entry("music-releases", "삽입곡 정리"),
          Map.entry("world-memo", "세계관 메모"),
          Map.entry("battle-record", "전투 기록"),
          Map.entry("deduction-board", "증거/추론 보드"),
          Map.entry("ability-table", "능력 정리"));

  /** 링크 플랫폼의 표기. 계약 값은 소문자라 사람이 아는 표기로 옮기고, 모르는 값은 그대로 둔다. */
  private static final Map<String, String> PLATFORM_DISPLAY_NAMES =
      Map.of("youtube", "YouTube", "spotify", "Spotify");

  /** 대상이 물질화된 뷰 하나인 유형 무리 — 라벨이 «몇 화 · 어느 언어 · 어느 블록»으로 선다. */
  private static final List<String> VIEW_TARGET_TYPES =
      List.of("block_regen", "delta_correct", "retranslate", "soft_hide", "soft_hide_release");

  /** 대상이 매핑 좌표인 유형 무리. */
  private static final List<String> MAPPING_TYPES =
      List.of("mapping_correct", "source_mapping_correct");

  /** 대상이 보강 후보인 유형 무리. */
  private static final List<String> ENRICHMENT_TYPES = List.of("enrich_promote", "enrich_reject");

  /** 대상이 삽입곡 링크인 유형 무리. */
  private static final List<String> SONG_LINK_TYPES =
      List.of("song_link_confirm", "song_link_reject");

  /** 대상이 인물 엔티티인 등장인물 결정 무리. */
  private static final List<String> CHARACTER_ENTITY_TYPES =
      List.of(
          "entity_merge",
          "entity_unmerge",
          "cast_designate",
          "cast_designate_clear",
          "entity_split",
          "entity_split_clear");

  /** 대상이 출연 목록의 AniList 캐릭터 번호(그 초상)인 등장인물 결정 무리. */
  private static final List<String> PORTRAIT_TYPES =
      List.of("portrait_reveal", "portrait_reveal_clear");

  private static final String SEPARATOR = " · ";

  private static final String DELTA_CORRECT = "delta_correct";

  /** 미지 유형 폴백에서 대상 키 요약이 넘지 않는 길이. 카드 한 줄에 들어가야 하는 값이다. */
  private static final int TARGET_KEY_SUMMARY_LIMIT = 100;

  private final ObjectMapper objectMapper;

  public TargetLabelAssembler(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
  }

  /**
   * 명령 한 건의 대상 라벨.
   *
   * @param source 라벨 재료 — 유형·대상 키 원문과, 식별자만으로는 풀 수 없는 이름 둘
   * @return 사람이 읽는 한 줄. 어떤 입력에도 비어 있지 않다
   */
  public String assemble(LabelSource source) {
    String commandType = source.commandType() == null ? "" : source.commandType();
    JsonNode targetKey = readTargetKey(source.targetKey());

    String label = knownLabel(commandType, targetKey, source);
    if (label == null) {
      return unknownLabel(commandType, targetKey);
    }
    return DELTA_CORRECT.equals(commandType)
        ? label + SEPARATOR + correctionModeLabel(targetKey, readTargetKey(source.correction()))
        : label;
  }

  /** 블록 종류의 한국어 표기 — 모르는 값은 슬러그 그대로다. 사실 목록 명령의 사유 머리말이 같은 어휘를 쓴다. */
  public String blockName(String blockType) {
    return BLOCK_DISPLAY_NAMES.getOrDefault(blockType, blockType);
  }

  /**
   * 라벨 재료.
   *
   * @param commandType 명령 유형 슬러그
   * @param targetKey 대상 키의 JSON 원문
   * @param correction 후 값의 JSON 원문. 값 교정만 라벨에 쓰고, 없으면 {@code null}
   * @param glossaryDisplayKo 표기 교정 대상의 한국어 표기. 등재를 못 찾았으면 {@code null}
   * @param glossarySurfaceEn 표기 교정 대상의 영어 원 표면 — 한국어 표기가 비었을 때의 다음 이름
   * @param songPlatform 링크 명령이 가리키는 링크의 플랫폼. 링크 행을 못 찾았으면 {@code null}
   */
  public record LabelSource(
      String commandType,
      String targetKey,
      String correction,
      String glossaryDisplayKo,
      String glossarySurfaceEn,
      String songPlatform) {}

  /** 표의 무리에 드는 유형이면 그 형식으로, 아니면 {@code null}(폴백으로 넘긴다). */
  private static String knownLabel(String commandType, JsonNode targetKey, LabelSource source) {
    if (VIEW_TARGET_TYPES.contains(commandType)) {
      return viewTargetLabel(targetKey);
    }
    if ("glossary_correct".equals(commandType)) {
      return glossaryLabel(targetKey, source);
    }
    if (SONG_LINK_TYPES.contains(commandType)) {
      return songLinkLabel(targetKey, source);
    }
    if (MAPPING_TYPES.contains(commandType)) {
      return mappingLabel(targetKey);
    }
    if (ENRICHMENT_TYPES.contains(commandType)) {
      return prefixed("보강 후보", text(targetKey, "candidate_id"));
    }
    if ("subtitle_absence_confirm".equals(commandType)) {
      String ordinal = text(targetKey, "episode_ordinal");
      return ordinal == null ? null : "자막 부재" + SEPARATOR + ordinal + "화";
    }
    if (CHARACTER_ENTITY_TYPES.contains(commandType)) {
      return prefixed("인물", entityTail(text(targetKey, "entity_id")));
    }
    if (PORTRAIT_TYPES.contains(commandType)) {
      String castId = text(targetKey, "cast_id");
      return castId == null ? null : "초상" + SEPARATOR + "AniList " + castId;
    }
    return null;
  }

  /**
   * 엔티티 식별자의 끝 이름 — 마지막 콜론 뒤다.
   *
   * <p>작품·종류 머리({@code 18:character:})는 한 작품 화면에서 늘 같은 값이라 읽는 사람에게 정보가 없다. 끝이 비면 원형을 그대로 둔다.
   */
  private static String entityTail(String entityId) {
    if (entityId == null) {
      return null;
    }
    String tail = entityId.substring(entityId.lastIndexOf(':') + 1);
    return tail.isBlank() ? entityId : tail;
  }

  /**
   * 뷰 4튜플 대상 — «몇 화 · 어느 언어 · 어느 블록».
   *
   * <p>언어는 대문자로 세운다(화면 어휘가 그 표기다). 블록은 아는 값만 한국어 표기로 옮기고 모르는 값은 슬러그가 그대로 선다 — 계약이 블록을 늘려도 라벨이 서는
   * 자리다.
   */
  private static String viewTargetLabel(JsonNode targetKey) {
    String boundary = text(targetKey, "boundary_n");
    String lang = text(targetKey, "lang");
    String blockType = text(targetKey, "block_type");
    if (boundary == null || lang == null || blockType == null) {
      return null;
    }
    return boundary
        + "화"
        + SEPARATOR
        + lang.toUpperCase(Locale.ROOT)
        + SEPARATOR
        + BLOCK_DISPLAY_NAMES.getOrDefault(blockType, blockType);
  }

  /**
   * 값 교정의 방식 — 교정값의 키 모양으로 가른다. 원천 사실 교정은 접기 키와 닿는 단위를 함께 세운다.
   *
   * <p>같은 유형이라 유형 이름만으로는 «이 뷰 한 장만 바뀌는가, 그 사실을 실은 경계·두 언어가 다시 만들어지는가, 항목 하나·회차 사실 하나·카드 전체가 사라지는가»를
   * 알 수 없다. 취소를 판단하려면 그 차이와 어느 사실인지(접기 키)가 라벨에 서야 한다. 단위 판정은 사실 목록의 대기 표시·교체와 같은 공용 판정이다. 교정값을 읽지
   * 못하거나 접기 키가 없으면 이 뷰만 고치기로 접는다 — 원천 사실 교정은 접기 키가 반드시 실린다.
   */
  private static String correctionModeLabel(JsonNode targetKey, JsonNode correction) {
    SourceFactScope scope = SourceFactScope.parse(targetKey, correction).orElse(null);
    if (scope != null) {
      String unit =
          scope.action() == SourceFactScope.Action.CORRECT
              ? "원천 사실 고치기"
              : switch (scope.scope()) {
                case SUBJECT -> "카드 삭제";
                case FACT -> "회차 사실 삭제";
                case ITEM -> "항목 삭제";
              };
      return scope.foldKey() + SEPARATOR + unit;
    }
    return "이 뷰만 고치기";
  }

  /** 표기 교정 — 한국어 표기 → 영어 원 표면 → 식별자 원형 순으로 처음 확보된 이름을 쓴다. */
  private static String glossaryLabel(JsonNode targetKey, LabelSource source) {
    String display = firstPresent(source.glossaryDisplayKo(), source.glossarySurfaceEn());
    return prefixed("표기 교정", display == null ? text(targetKey, "entity_id") : display);
  }

  /**
   * 삽입곡 링크 — 플랫폼이 라벨의 본체다.
   *
   * <p>대상 키의 형태가 둘이다. 수기 신규는 키 자체에 플랫폼과 곡이 들어 있어 곡 키를 병기하고, 후보 승인·반려는 링크 식별자뿐이라 링크 행에서 플랫폼을 얻는다. 그
   * 행이 사라졌으면 식별자 원형으로 접는다.
   */
  private static String songLinkLabel(JsonNode targetKey, LabelSource source) {
    String platform = text(targetKey, "platform");
    if (platform != null) {
      String songKey = text(targetKey, "song_key");
      String label = prefixed("곡 링크", platformDisplay(platform));
      return songKey == null ? label : label + SEPARATOR + songKey;
    }
    if (source.songPlatform() != null && !source.songPlatform().isBlank()) {
      return prefixed("곡 링크", platformDisplay(source.songPlatform()));
    }
    return prefixed("곡 링크", text(targetKey, "link_id"));
  }

  /** 매핑 좌표 — 소스와 그 안의 대상(자막 엔트리 또는 소스 키)을 잇는다. */
  private static String mappingLabel(JsonNode targetKey) {
    String sourceName = text(targetKey, "source");
    String entry = firstPresent(text(targetKey, "entry"), text(targetKey, "source_key"));
    if (sourceName == null || entry == null) {
      return null;
    }
    return "자막 매핑" + SEPARATOR + sourceName + "/" + entry;
  }

  /**
   * 표에 없는 유형 — 유형 슬러그와 대상 키 요약으로 세운다.
   *
   * <p>«무엇에 대한 명령인지»를 사람이 어렴풋이라도 읽을 수 있어야 취소 판단이 선다. 키를 이름 순으로 세우는 것은 같은 명령이 폴링마다 다른 순서로 그려지지 않게 하기
   * 위해서다.
   */
  private static String unknownLabel(String commandType, JsonNode targetKey) {
    String slug = commandType.isBlank() ? "명령" : commandType;
    String summary = targetKeySummary(targetKey);
    return summary == null ? slug : slug + SEPARATOR + summary;
  }

  private static String targetKeySummary(JsonNode targetKey) {
    if (targetKey == null || !targetKey.isObject()) {
      return null;
    }
    List<String> entries = new ArrayList<>();
    // 값이 문자열로 접히지 않는 자리(중첩 객체·배열)는 빈 값으로 둔다 — 요약이 실패해 라벨이 통째로
    // 사라지는 것보다 그 자리만 비는 편이 낫다.
    targetKey
        .propertyNames()
        .forEach(name -> entries.add(name + "=" + targetKey.get(name).asString("")));
    if (entries.isEmpty()) {
      return null;
    }
    entries.sort(String::compareTo);
    String summary = String.join(", ", entries);
    return summary.length() <= TARGET_KEY_SUMMARY_LIMIT
        ? summary
        : summary.substring(0, TARGET_KEY_SUMMARY_LIMIT) + "…";
  }

  /** 대상 키를 읽지 못해도 라벨은 서야 한다 — 못 읽으면 «키를 말하지 않는 명령»으로 다룬다. */
  private JsonNode readTargetKey(String json) {
    if (json == null || json.isBlank()) {
      return null;
    }
    try {
      return objectMapper.readTree(json);
    } catch (JacksonException exception) {
      return null;
    }
  }

  private static String platformDisplay(String platform) {
    return PLATFORM_DISPLAY_NAMES.getOrDefault(platform.toLowerCase(Locale.ROOT), platform);
  }

  private static String prefixed(String prefix, String value) {
    return value == null ? null : prefix + SEPARATOR + value;
  }

  private static String firstPresent(String first, String second) {
    if (first != null && !first.isBlank()) {
      return first;
    }
    return second == null || second.isBlank() ? null : second;
  }

  /** 대상 키의 한 자리를 문자열로 꺼낸다 — 없거나 비었으면 {@code null}이다. */
  private static String text(JsonNode targetKey, String field) {
    if (targetKey == null || !targetKey.isObject()) {
      return null;
    }
    JsonNode value = targetKey.get(field);
    if (value == null || value.isNull()) {
      return null;
    }
    String text = value.asString("");
    return text.isBlank() ? null : text;
  }
}
