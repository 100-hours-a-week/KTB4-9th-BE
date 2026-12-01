package com.cosmos.cosmos_backend.dailyBattle.service;

import com.cosmos.cosmos_backend.dailyBattle.domain.entity.BattleCase;
import com.cosmos.cosmos_backend.dailyBattle.repository.BattleCaseRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class BattleGradingAnswerCacheService {

    private final BattleCaseRepository battleCaseRepository;

    // 배틀 id에 해당하는 채점 정답 조회
    @Cacheable(
            cacheManager = "battleGradingCacheManager",
            cacheNames = "battleGradingAnswers",
            key = "#battleId",
            sync = true
    )
    public Map<Long, String> getExpectedOutputByCaseId(Long battleId) {

        List<BattleCase> battleCases =
                battleCaseRepository.findByDailyBattle_BattleIdOrderByDisplayOrderAsc(battleId);

        Map<Long, String> expectedOutputByCaseId = new HashMap<>();

        for (BattleCase battleCase : battleCases) {
            expectedOutputByCaseId.put(
                    battleCase.getCaseId(),
                    battleCase.getExpectedOutput()
            );
        }

        return Map.copyOf(expectedOutputByCaseId);
    }
}
