package com.cosmos.cosmos_backend.dailyBattle.service;

import com.cosmos.cosmos_backend.common.exception.BusinessException;
import com.cosmos.cosmos_backend.dailyBattle.dto.response.BattleCaseResponseDto;
import com.cosmos.cosmos_backend.dailyBattle.repository.BattleCaseRepository;
import com.cosmos.cosmos_backend.dailyBattle.repository.DailyBattleRepository;
import com.cosmos.cosmos_backend.dailyBattle.service.BattleProblemReadService.BattleProblem;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class BattleProblemLoader {

    private final DailyBattleRepository dailyBattleRepository;
    private final BattleCaseRepository battleCaseRepository;

    @Transactional(readOnly = true)
    public BattleProblem load(Long battleId) {
        var battle = dailyBattleRepository.findById(battleId)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "Battle_not_found"));
        var examples = battleCaseRepository.findByDailyBattle_BattleIdOrderByDisplayOrderAsc(battleId).stream()
                .map(battleCase -> new BattleCaseResponseDto(battleCase.getInput(), battleCase.getDisplayOrder()))
                .toList();
        return new BattleProblem(battle.getBattleDate(), battle.getCategory(), battle.getTitle(), battle.getContent(), examples);
    }
}
