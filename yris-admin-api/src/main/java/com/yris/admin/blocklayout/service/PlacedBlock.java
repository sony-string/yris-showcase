package com.yris.admin.blocklayout.service;

import com.yris.admin.crossdb.core.entity.BlockType;

/**
 * 검증을 통과한 반영 항목 하나.
 *
 * <p>블록 종류가 문자열이 아니라 열거인 것이 이 타입의 값이다 — 이 타입을 만들 수 있었다는 사실 자체가 어휘 검증을 통과했다는 뜻이라, 저장 경로가 그 판정을 다시 하지
 * 않는다.
 *
 * @param blockType 표준 블록 10종 중 하나
 * @param displayOrder 1부터 항목 수까지 이어지는 자리 번호
 */
record PlacedBlock(BlockType blockType, int displayOrder) {}
