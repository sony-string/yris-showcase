package com.yris.admin.review.service;

import com.yris.admin.common.contract.ViewKey;
import com.yris.admin.crossdb.guidegen.entity.AnimeJobProgressView;
import com.yris.admin.crossdb.guidegen.entity.ReviewCardTargetView;
import com.yris.admin.crossdb.guidegen.repository.AnimeJobProgressViewRepository;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository.FactTargetRow;
import com.yris.admin.crossdb.guidegen.repository.ReviewCardTargetViewRepository;
import com.yris.admin.crossdb.guidegen.repository.ReviewQueueViewRepository;
import com.yris.admin.crossdb.guidegen.repository.ReviewQueueViewRepository.ReviewDetailRow;
import com.yris.admin.review.exception.ReviewException;
import com.yris.admin.review.service.CommandRequestValidator.ValidatedCorrection;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.MissingNode;

/**
 * 값 교정을 계약 교정값으로 접는다 — 근원 방식의 접기 키를 카드 대응에서 채우고, 명령 사유 앞에 서버 요약을 붙인다.
 *
 * <p><strong>근원 축은 화면이 아니라 카드 대응이 준다.</strong> 화면이 지목한 카드 경로로 활성 판의 카드 대응을 다시 읽어 접기 키·사실 안 경로·회차를
 * 싣는다. 화면과 같은 판을 읽으므로 지목한 카드와 고치는 사실이 반드시 짝이다. 사실 안 경로가 있으면 그 원소의 항목 지문을 사실 목록에서 읽어 함께 싣는다 — 소화기가
 * 번호가 밀린 원소를 지문으로 다시 찾고, 그사이 원소가 바뀌었으면 낡은 지문으로 거절한다. 카드 출처 값이 지금 사실 값과 다르면 출처가 낡은 것이라 적재하지 않는다.
 *
 * <p><strong>근원 방식의 계약 대상은 원어 뷰다.</strong> 번역 뷰에서 지적해도 카드 대응은 같은 사실을 가리키고, 사실은 원어로 저장된다.
 *
 * <p><strong>카드 삭제의 대상 경계는 그 작품의 진행 회차다.</strong> 삭제는 경계 이하 회차 체인에만 적용되므로, 보고 있는 뷰의 경계로 넣으면 그보다 뒤
 * 회차에서 같은 키로 다시 쓰인 사실이 남아 카드가 되살아난다.
 *
 * <p><strong>사유 앞 요약.</strong> 계약 교정값에는 화면의 뷰·카드가 남지 않고(근원 방식은 접기 키만 싣는다) 적재 시점의 현재 값도 남지 않는다. 명령
 * 이력을 나중에 사람이든 도구든 읽을 때 무엇을 했는지 바로 알도록 방식·뷰·카드·바뀌는 값을 사유 앞에 적는다.
 */
@Service
@Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
public class CorrectionTargetResolver {

  /** 요약에 싣는 값 하나의 상한 — 긴 서술 필드가 사유를 덮지 않게 자른다. */
  private static final int SUMMARY_VALUE_MAX_LENGTH = 80;

  private static final String CONTRACT_FOLD_KEY = "fold_key";
  private static final String CONTRACT_CORRECTED_FIELDS = "corrected_fields";
  private static final String CONTRACT_FACT_PATH = "fact_path";
  private static final String CONTRACT_EPISODE_ORDINAL = "episode_ordinal";
  private static final String CONTRACT_ITEM_DIGEST = "item_digest";
  private static final String CONTRACT_REMOVE = "remove";

  private final ReviewCardTargetViewRepository reviewCardTargetViewRepository;
  private final ReviewQueueViewRepository reviewQueueViewRepository;
  private final AnimeJobProgressViewRepository animeJobProgressViewRepository;
  private final DeltaFactViewRepository deltaFactViewRepository;
  private final ObjectMapper objectMapper;

  public CorrectionTargetResolver(
      ReviewCardTargetViewRepository reviewCardTargetViewRepository,
      ReviewQueueViewRepository reviewQueueViewRepository,
      AnimeJobProgressViewRepository animeJobProgressViewRepository,
      DeltaFactViewRepository deltaFactViewRepository,
      ObjectMapper objectMapper) {
    this.reviewCardTargetViewRepository = reviewCardTargetViewRepository;
    this.reviewQueueViewRepository = reviewQueueViewRepository;
    this.animeJobProgressViewRepository = animeJobProgressViewRepository;
    this.deltaFactViewRepository = deltaFactViewRepository;
    this.objectMapper = objectMapper;
  }

  /**
   * 계약에 넘길 값 교정 한 벌.
   *
   * @param targetKey 계약 대상 뷰 — 카드 삭제만 진행 회차 경계로 옮겨지고 나머지는 화면의 뷰 그대로다
   * @param correctionJson 계약 표기 교정값
   * @param reason 서버 요약을 앞에 붙인 사유
   */
  public record ResolvedCorrection(ViewKey targetKey, String correctionJson, String reason) {}

  /**
   * 접는다.
   *
   * @param viewKey 화면이 보고 있는 뷰
   * @param correction 검증 표를 통과한 값 교정
   * @param reason 사람이 쓴 사유(트림됨)
   * @throws ReviewException 근원 방식에서 뷰가 없으면 404, 카드가 없거나 근원 방식을 받을 수 없는 카드·필드면 400, 고른 사실이 지금 그 자리에
   *     없거나 출처 값과 다르면 404 {@code fact-not-found}, 같은 키 사실이 그 회차에 둘이면 409 {@code fact-ambiguous}
   */
  public ResolvedCorrection resolve(
      ViewKey viewKey, ValidatedCorrection correction, String reason) {
    JsonNode card = cardNode(viewKey, correction.viewPath());
    return switch (correction.mode()) {
      case VIEW ->
          new ResolvedCorrection(
              viewKey,
              correction.viewCorrectionJson(),
              summary(correction.mode(), viewKey, correction.viewPath(), null, card, correction)
                  + reason);
      case SOURCE -> source(viewKey, correction, reason);
      case REMOVE -> remove(viewKey, correction, reason);
    };
  }

  private ResolvedCorrection source(
      ViewKey viewKey, ValidatedCorrection correction, String reason) {
    ReviewCardTargetView target = target(viewKey, correction.viewPath());
    List<CardSources.Source> sources = CardSources.parse(objectMapper, target.getSources());
    if (!SourceCorrectionPolicy.sourceEditable(
        target.getFoldKey(), target.getEditableFields(), sources != null)) {
      throw ReviewException.invalidRequest(
          "card %s of view %s has no per-episode sources yet — it opens after the next job"
              .formatted(correction.viewPath(), viewKey.serialize()));
    }
    CardSources.Source chosen = chosenSource(sources, correction.sourceIndex());
    List<String> outside = new ArrayList<>(correction.correctedFields().keySet());
    outside.removeAll(chosen.fields().keySet());
    if (!outside.isEmpty()) {
      throw ReviewException.invalidRequest(
          "correction.correctedFields must be within the chosen fact's fields %s: %s"
              .formatted(chosen.fields().keySet(), outside));
    }
    // 접기 키도 고른 사실의 것이다 — 같은 카드로 접힌 사실이 다른 저장 키일 수 있어, 카드의 키로는 그 체인을 찾지 못한다.
    Map<String, Object> folded = new LinkedHashMap<>();
    folded.put(CONTRACT_FOLD_KEY, chosen.foldKey());
    folded.put(CONTRACT_CORRECTED_FIELDS, correction.correctedFields());
    if (!chosen.factPath().isEmpty()) {
      folded.put(CONTRACT_FACT_PATH, chosen.factPath());
      folded.put(CONTRACT_ITEM_DIGEST, currentItemDigest(viewKey, chosen));
    }
    folded.put(CONTRACT_EPISODE_ORDINAL, chosen.episodeOrdinal());
    // 고른 회차 사실의 값이 현재 값이다 — 합쳐진 카드 문장을 현재 값으로 적으면 무엇이 바뀌는지 읽을 수 없다.
    return new ResolvedCorrection(
        sourceKey(viewKey),
        objectMapper.writeValueAsString(folded),
        summary(
                correction.mode(),
                viewKey,
                correction.viewPath(),
                "%s · %d화 사실".formatted(chosen.foldKey(), chosen.episodeOrdinal()),
                objectMapper.valueToTree(chosen.fields()),
                correction)
            + reason);
  }

  /**
   * 고른 회차 사실의 그 원소 지문 — 사실 목록이 내주는 전체 지문과 같은 값이다.
   *
   * <p>카드 출처가 실은 필드 값이 지금 원소의 같은 필드와 다르면 출처가 낡은 것이다(사이에 다른 교정이 소화됐다) — 그 지문을 실으면 화면이 본 적 없는 값을 고친
   * 명령이 된다. 출처에 없는 원소의 다른 필드(참조·배열·참거짓)는 보지 않는다. 저장 키는 재개전 접미를 뗀 원 키다(소화기와 같은 규칙).
   */
  private String currentItemDigest(ViewKey viewKey, CardSources.Source chosen) {
    String foldKey = chosen.foldKey();
    int suffix = foldKey.indexOf(SourceCorrectionPolicy.REOPENED_KEY_SEPARATOR);
    String storageKey = suffix < 0 ? foldKey : foldKey.substring(0, suffix);
    List<FactTargetRow> rows =
        deltaFactViewRepository.findFactTargets(
            viewKey.animeId(), chosen.episodeOrdinal(), viewKey.blockType(), storageKey);
    if (rows.isEmpty()) {
      throw ReviewException.factNotFound(
          "fact %s of episode %d is no longer active — reload the view"
              .formatted(storageKey, chosen.episodeOrdinal()));
    }
    FactTargetRow fact = rows.getFirst();
    if (fact.getSameKeyCount() > 1) {
      throw ReviewException.factAmbiguous(
          "episode %d holds %d facts with key %s — correct it from the fact list"
              .formatted(chosen.episodeOrdinal(), fact.getSameKeyCount(), storageKey));
    }
    String digest =
        FactListReader.fullDigests(objectMapper, fact.getItemDigests()).get(chosen.factPath());
    JsonNode element = elementAt(objectMapper.readTree(fact.getPayload()), chosen.factPath());
    boolean sourceMatches =
        element != null
            && chosen.fields().entrySet().stream()
                .allMatch(
                    field ->
                        objectMapper
                            .valueToTree(field.getValue())
                            .equals(element.get(field.getKey())));
    if (digest == null || !sourceMatches) {
      throw ReviewException.factNotFound(
          "item %s of fact %s no longer matches the card source — reload the view"
              .formatted(chosen.factPath(), storageKey));
    }
    return digest;
  }

  private static JsonNode elementAt(JsonNode payload, String path) {
    JsonNode node = payload;
    for (String segment : path.split("\\.")) {
      if (node == null) {
        return null;
      }
      node =
          node.isArray() && isIndex(segment)
              ? node.get(Integer.parseInt(segment))
              : node.get(segment);
    }
    return node;
  }

  /**
   * 화면이 고른 회차 사실 — 접기 키·회차·사실 경로는 화면이 아니라 이 목록이 준다.
   *
   * <p>회차별 사실이 하나면 순번을 생략해도 그것이고, 여럿이면 순번이 필수다 — 어느 회차 문단을 고칠지 서버가 고르면 화면에 보이지 않는 문단이 바뀐다.
   */
  private static CardSources.Source chosenSource(
      List<CardSources.Source> sources, Integer sourceIndex) {
    if (sourceIndex == null) {
      if (sources.size() == 1) {
        return sources.getFirst();
      }
      throw ReviewException.invalidRequest(
          "correction.sourceIndex is required: the card merges %d episode facts"
              .formatted(sources.size()));
    }
    if (sourceIndex >= sources.size()) {
      throw ReviewException.invalidRequest(
          "correction.sourceIndex out of range (0..%d): %d"
              .formatted(sources.size() - 1, sourceIndex));
    }
    return sources.get(sourceIndex);
  }

  private ResolvedCorrection remove(
      ViewKey viewKey, ValidatedCorrection correction, String reason) {
    ReviewCardTargetView target = target(viewKey, correction.viewPath());
    if (!SourceCorrectionPolicy.removable(target.getFoldKey())) {
      throw ReviewException.invalidRequest(
          "card %s of view %s cannot be removed: it has no source fact or is a re-engagement card"
              .formatted(correction.viewPath(), viewKey.serialize()));
    }
    Integer progressedThrough =
        animeJobProgressViewRepository
            .findById(viewKey.animeId())
            .map(AnimeJobProgressView::getProgressedThrough)
            .orElse(null);
    int boundary =
        progressedThrough == null
            ? viewKey.boundaryN()
            : Math.max(viewKey.boundaryN(), progressedThrough);
    ViewKey targetKey =
        new ViewKey(viewKey.animeId(), boundary, ApprovalPolicy.SOURCE_LANG, viewKey.blockType());

    Map<String, Object> folded = new LinkedHashMap<>();
    folded.put(CONTRACT_FOLD_KEY, target.getFoldKey());
    folded.put(CONTRACT_REMOVE, true);
    long cardCount =
        reviewCardTargetViewRepository
            .findByAnimeIdAndBoundaryNAndLangAndBlockTypeOrderByViewPathAsc(
                viewKey.animeId(), viewKey.boundaryN(), viewKey.lang(), viewKey.blockType())
            .stream()
            .filter(card -> target.getFoldKey().equals(card.getFoldKey()))
            .count();
    String summary =
        "[%s] 뷰 %s · 카드 %s · 사실 %s · 대상 경계 %d화까지 · 이 뷰에서 함께 사라지는 카드 %d장 | 사유: "
            .formatted(
                label(correction.mode(), viewKey),
                viewKey.serialize(),
                correction.viewPath(),
                factLabel(target),
                boundary,
                cardCount);
    return new ResolvedCorrection(
        targetKey, objectMapper.writeValueAsString(folded), summary + reason);
  }

  /** 화면이 지목한 카드의 대응 행 — 뷰가 없으면 404, 뷰는 있는데 그 경로의 카드가 없으면 400이다. */
  private ReviewCardTargetView target(ViewKey viewKey, String viewPath) {
    return reviewCardTargetViewRepository
        .findByAnimeIdAndBoundaryNAndLangAndBlockTypeAndViewPath(
            viewKey.animeId(), viewKey.boundaryN(), viewKey.lang(), viewKey.blockType(), viewPath)
        .orElseThrow(
            () -> {
              boolean viewExists =
                  reviewQueueViewRepository
                      .findState(
                          viewKey.animeId(),
                          viewKey.boundaryN(),
                          viewKey.lang(),
                          viewKey.blockType())
                      .isPresent();
              if (!viewExists) {
                return ReviewException.notFound(
                    "view %s does not exist".formatted(viewKey.serialize()));
              }
              return ReviewException.invalidRequest(
                  "view %s has no card at %s".formatted(viewKey.serialize(), viewPath));
            });
  }

  /**
   * 화면이 지목한 카드의 현재 본문 — 요약의 «현재 값» 재료다.
   *
   * <p>못 찾으면 빈 노드다. 요약은 기록 보조라 여기서 거절하지 않는다 — 뷰·카드 실존 판정은 계약 호출과 카드 대응 조회가 한다.
   */
  private JsonNode cardNode(ViewKey viewKey, String viewPath) {
    ReviewDetailRow row =
        reviewQueueViewRepository
            .findDetail(
                viewKey.animeId(),
                viewKey.boundaryN(),
                viewKey.lang(),
                viewKey.blockType(),
                viewKey.animeIdText(),
                viewKey.boundaryText(),
                viewKey.lang(),
                viewKey.blockType())
            .orElse(null);
    if (row == null || row.getPayload() == null) {
      return MissingNode.getInstance();
    }
    JsonNode node = objectMapper.readTree(row.getPayload());
    for (String segment : viewPath.split("\\.")) {
      if (segment.isEmpty()) {
        continue;
      }
      node =
          node.isArray() && isIndex(segment)
              ? node.path(Integer.parseInt(segment))
              : node.path(segment);
    }
    return node;
  }

  private String summary(
      CorrectionMode mode,
      ViewKey viewKey,
      String viewPath,
      String fact,
      JsonNode card,
      ValidatedCorrection correction) {
    StringBuilder summary =
        new StringBuilder(
            "[%s] 뷰 %s · 카드 %s".formatted(label(mode, viewKey), viewKey.serialize(), viewPath));
    if (fact != null) {
      summary.append(" · 사실 ").append(fact);
    }
    correction
        .correctedFields()
        .forEach(
            (field, value) ->
                summary
                    .append(" · ")
                    .append(field)
                    .append(": ")
                    .append(card.has(field) ? clip(card.get(field)) : "(없음)")
                    .append(" → ")
                    .append(clip(objectMapper.valueToTree(value))));
    return summary.append(" | 사유: ").toString();
  }

  private static String factLabel(ReviewCardTargetView target) {
    return target.getEpisodeOrdinal() == null
        ? target.getFoldKey()
        : "%s(%d화)".formatted(target.getFoldKey(), target.getEpisodeOrdinal());
  }

  /** 방식 이름 — 근원 방식을 번역 뷰에서 지적했으면 그 사실을 덧붙인다(명령 대상 키는 원어라 사유가 아니면 남지 않는다). */
  private static String label(CorrectionMode mode, ViewKey viewKey) {
    String name =
        switch (mode) {
          case VIEW -> "이 뷰만 고치기";
          case SOURCE -> "원천 사실 고치기";
          case REMOVE -> "카드 삭제";
        };
    boolean fromTranslation =
        mode.touchesSource() && !ApprovalPolicy.SOURCE_LANG.equals(viewKey.lang());
    return fromTranslation ? name + " · 한국어 뷰에서 지적" : name;
  }

  /** 근원 방식의 계약 대상 키 — 사실은 원어로 저장되므로 원어 뷰를 가리킨다(소화기는 언어를 보지 않고 작품·경계·블록으로 사실을 찾는다). */
  private static ViewKey sourceKey(ViewKey viewKey) {
    return new ViewKey(
        viewKey.animeId(), viewKey.boundaryN(), ApprovalPolicy.SOURCE_LANG, viewKey.blockType());
  }

  private String clip(JsonNode value) {
    String text = objectMapper.writeValueAsString(value);
    return text.length() <= SUMMARY_VALUE_MAX_LENGTH
        ? text
        : text.substring(0, SUMMARY_VALUE_MAX_LENGTH) + "…";
  }

  private static boolean isIndex(String segment) {
    return segment.chars().allMatch(Character::isDigit);
  }
}
