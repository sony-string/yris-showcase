package com.yris.admin.review.controller.external;

import com.yris.admin.review.dto.api.external.response.FactFieldRulesResponse;
import com.yris.admin.review.dto.interdomain.result.FactFieldRulesResult;
import com.yris.admin.review.service.FactFieldRuleReader;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** 사실 필드 규칙의 HTTP 경계 — 작품과 무관한 규칙 전량 하나다. */
@RestController
public class FactFieldRuleController {

  private final FactFieldRuleReader factFieldRuleReader;

  public FactFieldRuleController(FactFieldRuleReader factFieldRuleReader) {
    this.factFieldRuleReader = factFieldRuleReader;
  }

  /** 규칙 전량. */
  @GetMapping("/v1/fact-field-rules")
  public FactFieldRulesResponse rules() {
    FactFieldRulesResult result = factFieldRuleReader.rules();
    return new FactFieldRulesResponse(
        result.blocks().stream()
            .map(
                block ->
                    new FactFieldRulesResponse.Block(
                        block.blockType(),
                        block.fields().stream()
                            .map(
                                field ->
                                    new FactFieldRulesResponse.Field(
                                        field.itemPath(),
                                        field.field(),
                                        field.valueKind(),
                                        field.editable(),
                                        field.allowedValues().stream()
                                            .map(
                                                value ->
                                                    new FactFieldRulesResponse.AllowedValue(
                                                        value.value(), value.labelKo()))
                                            .toList(),
                                        field.allowEmpty(),
                                        field.minItems(),
                                        field.maxItems(),
                                        field.topic(),
                                        field.labelKo()))
                            .toList()))
            .toList());
  }
}
