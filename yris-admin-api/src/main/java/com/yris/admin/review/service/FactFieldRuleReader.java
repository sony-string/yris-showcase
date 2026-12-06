package com.yris.admin.review.service;

import com.yris.admin.crossdb.guidegen.entity.DeltaFieldRuleView;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository;
import com.yris.admin.review.dto.interdomain.result.FactFieldRulesResult;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사실 필드 규칙 전량 — 고치기 폼이 칸·닫힌 값·이름표를 그리는 재료다.
 *
 * <p>약 백 행이고 작품과 무관하다. 블록은 계약 순서(목록 탭과 같은 순서), 블록 안은 규칙의 정렬 순서다.
 */
@Service
@Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
public class FactFieldRuleReader {

  private final DeltaFactViewRepository deltaFactViewRepository;

  public FactFieldRuleReader(DeltaFactViewRepository deltaFactViewRepository) {
    this.deltaFactViewRepository = deltaFactViewRepository;
  }

  /** 전량. */
  public FactFieldRulesResult rules() {
    Map<String, List<FactFieldRulesResult.Field>> byBlock = new LinkedHashMap<>();
    for (DeltaFieldRuleView rule :
        deltaFactViewRepository.findAll().stream()
            .sorted(
                Comparator.comparing(DeltaFieldRuleView::getBlockType, BlockTypeOrder.COMPARATOR)
                    .thenComparingInt(DeltaFieldRuleView::getSortOrder))
            .toList()) {
      byBlock.computeIfAbsent(rule.getBlockType(), block -> new ArrayList<>()).add(toField(rule));
    }
    List<FactFieldRulesResult.Block> blocks = new ArrayList<>();
    byBlock.forEach(
        (block, fields) -> blocks.add(new FactFieldRulesResult.Block(block, List.copyOf(fields))));
    return new FactFieldRulesResult(blocks);
  }

  private static FactFieldRulesResult.Field toField(DeltaFieldRuleView rule) {
    List<String> values = rule.getAllowedValues();
    List<String> labels = rule.getAllowedLabelsKo();
    List<FactFieldRulesResult.AllowedValue> allowed = new ArrayList<>(values.size());
    for (int index = 0; index < values.size(); index++) {
      allowed.add(
          new FactFieldRulesResult.AllowedValue(
              values.get(index), index < labels.size() ? labels.get(index) : null));
    }
    return new FactFieldRulesResult.Field(
        rule.getItemPath(),
        rule.getField(),
        rule.getValueKind(),
        rule.isEditable(),
        List.copyOf(allowed),
        rule.isAllowEmpty(),
        rule.getMinItems(),
        rule.getMaxItems(),
        rule.isTopic(),
        rule.getLabelKo());
  }
}
