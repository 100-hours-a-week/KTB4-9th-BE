package com.cosmos.cosmos_backend.dailyBattle.service;

import com.cosmos.cosmos_backend.common.Category;
import com.cosmos.cosmos_backend.common.exception.BusinessException;
import com.cosmos.cosmos_backend.dailyBattle.domain.entity.DailyBattle;
import com.cosmos.cosmos_backend.dailyBattle.dto.response.BattleCaseResponseDto;
import com.cosmos.cosmos_backend.dailyBattle.repository.BattleCaseRepository;
import com.cosmos.cosmos_backend.dailyBattle.repository.DailyBattleRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;

@Service
@RequiredArgsConstructor
public class BattleProblemReadService {

    private final DailyBattleRepository dailyBattleRepository;
    private final BattleCaseRepository battleCaseRepository;

    @Cacheable(cacheManager = "problemReadCacheManager", cacheNames = "currentBattleIds", key = "#p0")
    public BattleIds getCurrentBattleIds(LocalDate today) {
        Long yesterdayId = dailyBattleRepository.findByBattleDate(today.minusDays(1))
                .map(DailyBattle::getBattleId).orElse(null);
        Long todayId = dailyBattleRepository.findByBattleDate(today)
                .map(DailyBattle::getBattleId).orElse(null);
        return new BattleIds(todayId, yesterdayId);
    }

    @Cacheable(cacheManager = "problemReadCacheManager", cacheNames = "battleProblem", key = "#p0")
    public BattleProblem getBattleProblem(Long battleId) {
        DailyBattle battle = dailyBattleRepository.findById(battleId)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "Battle_not_found"));
        var examples = battleCaseRepository.findByDailyBattle_BattleIdOrderByDisplayOrderAsc(battleId).stream()
                .map(battleCase -> new BattleCaseResponseDto(battleCase.getInput(), battleCase.getDisplayOrder()))
                .toList();
        return new BattleProblem(battle.getBattleDate(), battle.getCategory(), battle.getTitle(), battle.getContent(), examples);
    }

    public record BattleIds(Long todayId, Long yesterdayId) {}

    public record BattleProblem(LocalDate date, Category category, String title, String content,
                                List<BattleCaseResponseDto> examples) {}
}
