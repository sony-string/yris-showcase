package com.yris.core.inquiry.dto.api.external.response;

import java.util.List;

/**
 * 폼 정의의 필드 하나.
 *
 * <p>다섯 키를 <b>항상</b> 싣고 값이 없으면 {@code null}이다 — 키의 유무로 갈리면 FE 가 속성 존재를 먼저 확인해야 하고, 그 분기가 빠진 자리마다
 * 조용한 undefined 가 생긴다.
 */
public record InquiryFormFieldResponse(
    String name, String kind, boolean required, Integer maxLength, List<String> options) {}
