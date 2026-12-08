package com.cosmos.cosmos_backend.dailyBattle.service;

import com.cosmos.cosmos_backend.auth.repository.UserRepository;
import com.cosmos.cosmos_backend.dailyBattle.domain.ParticipationStatus;
import com.cosmos.cosmos_backend.dailyBattle.domain.entity.BattleParticipation;
import com.cosmos.cosmos_backend.dailyBattle.repository.BattleParticipationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class BattleParticipationStore {

    private final BattleParticipationRepository participationRepository;
    private final UserRepository userRepository;

    @Transactional
    public ParticipationStatus findOrCreate(Long battleId, Long userId) {
        return participationRepository.findByDailyBattleIdAndUser_Id(battleId, userId)
                .orElseGet(() -> participationRepository.save(
                        new BattleParticipation(battleId, userRepository.getReferenceById(userId))))
                .getParticipationStatus();
    }
}
